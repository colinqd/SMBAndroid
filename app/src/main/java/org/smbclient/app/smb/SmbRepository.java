package org.smbclient.app.smb;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;

import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 业务层：全应用唯一后端入口。
 *
 * 职责：
 * 1. 收口所有 Python 调用与 JSON 解析（UI 层不再出现 PyObject / JSONArray）
 * 2. 按协议分派到 SMB2/3（smbj）或 SMB1（pysmb）后端，并实现自动回退
 * 3. 用固定大小线程池取代散落的 new Thread
 * 4. 用信号量保证连接级操作串行，避免并发调用同一个 SMB 连接
 * 5. 控制通道（取消、进度）单独一条线程，永远不被闸门卡住
 */
public final class SmbRepository {

    private static final int POOL_SIZE = 4;

    /** 抢连接闸门的等待上限。超过则认为有长任务在跑，直接结束本次操作。 */
    private static final int GATE_TIMEOUT_SECONDS = 30;

    private final PyObject connectionManager;
    private final PyObject fileBrowser;
    private final SmbBackend pythonBackend;
    private final SmbBackend smb2Backend = new Smb2Backend();

    /** 当前生效的后端。连接前默认 SMB1 后端（不影响任何操作，因为未连接时会报错）。 */
    private volatile SmbBackend active;

    /** 最近一次成功连接的参数快照，供断线一键重连；断开时清除。 */
    private volatile ActiveConnection activeConnection;

    private final ExecutorService pool = Executors.newFixedThreadPool(POOL_SIZE);

    /**
     * 控制通道：只跑「取消传输」与「查询传输状态」这类短命令。
     *
     * 必须与业务线程池分离，否则传输占满线程池时取消命令会排在后面，
     * 用户点了取消却发不出去，又退化成不可中断。
     */
    private final ExecutorService controlExecutor = Executors.newSingleThreadExecutor();

    /** SMB 连接不是线程安全的，同一时刻只允许一个传输/操作使用它。 */
    private final Semaphore connectionGate = new Semaphore(1, true);

    private SmbRepository(PyObject connectionManager, PyObject fileBrowser) {
        this.connectionManager = connectionManager;
        this.fileBrowser = fileBrowser;
        this.pythonBackend = new PythonSmbBackend(connectionManager, fileBrowser);
        this.active = pythonBackend;
    }

    /** 初始化 Python 模块。失败时抛出异常，由调用方展示具体原因。 */
    public static SmbRepository create(Python python) {
        PyObject connModule = python.getModule("connection");
        PyObject manager = connModule.callAttr("SMBConnectionManager");
        PyObject browserModule = python.getModule("file_browser");
        PyObject browser = browserModule.callAttr("FileBrowser");
        browser.callAttr("set_connection", manager);
        return new SmbRepository(manager, browser);
    }

    // ------------------------------------------------------------------
    // 连接
    // ------------------------------------------------------------------

    /**
     * 按协议连接。
     *
     * - 自动：先试 SMB2/3，失败再试 SMB1，两者都失败时返回合并后的错误
     * - SMB2：只走 SMB2/3
     * - SMB1：只走 pysmb
     */
    public CompletableFuture<Result<String>> connect(final String ip, final String port,
                                                     final String user, final String password,
                                                     final String share, final String protocol) {
        return submitGated(() -> {
            final String mode = protocol == null ? SmbProtocol.AUTO : protocol;
            final int portNumber = parsePort(port);

            Result<String> result;
            if (SmbProtocol.forceSmb1(mode)) {
                disconnectOther(pythonBackend);
                active = pythonBackend;
                result = connectWith(pythonBackend, ip, portNumber, user, password, share);
            } else {
                Result<String> smb2 = connectWith(smb2Backend, ip, portNumber, user, password, share);
                if (smb2.isOk()) {
                    disconnectOther(smb2Backend);
                    active = smb2Backend;
                    result = smb2;
                } else if (!SmbProtocol.allowSmb1Fallback(mode)) {
                    result = smb2;
                } else {
                    Result<String> smb1 = connectWith(pythonBackend, ip, portNumber, user, password, share);
                    if (smb1.isOk()) {
                        active = pythonBackend;
                        result = Result.ok(smb1.message() + "（已回退到 SMB1 兼容模式）");
                    } else {
                        result = Result.err(smb2.message() + "\nSMB1 回退也失败: " + smb1.message());
                    }
                }
            }
            if (result.isOk()) {
                String shareNow = currentShare();
                activeConnection = ActiveConnection.of(ip, port, user, password,
                        shareNow.isEmpty() ? share : shareNow, mode);
            }
            return result;
        });
    }

    /**
     * 用最近一次成功连接的参数一键重连。
     *
     * @return 重连 future；没有可复用的连接参数（从未连接或已断开）时返回 null
     */
    public CompletableFuture<Result<String>> reconnect() {
        ActiveConnection snapshot = activeConnection;
        if (snapshot == null || !snapshot.reconnectable()) {
            return null;
        }
        return connect(snapshot.ip(), snapshot.port(), snapshot.user(),
                snapshot.password(), snapshot.share(), snapshot.protocol());
    }

    /** 是否存在可复用的连接参数（连接过且未主动断开）。 */
    public boolean hasActiveConnection() {
        ActiveConnection snapshot = activeConnection;
        return snapshot != null && snapshot.reconnectable();
    }

    private Result<String> connectWith(SmbBackend backend, String ip, int port, String user,
                                       String password, String share) {
        try {
            return backend.connect(ip, port, user, password, share);
        } catch (Exception e) {
            return Result.err(describe(e));
        }
    }

    private void disconnectOther(SmbBackend keep) {
        if (keep != pythonBackend) {
            safeDisconnect(pythonBackend);
        }
        if (keep != smb2Backend) {
            safeDisconnect(smb2Backend);
        }
    }

    private static void safeDisconnect(SmbBackend backend) {
        try {
            backend.disconnect();
        } catch (Exception ignored) {
            // 清理失败不影响新连接
        }
    }

    /** 当前后端是否支持自动枚举共享（SMB2/3 不支持）。 */
    public boolean supportsShareList() {
        try {
            return active.supportsShareList();
        } catch (Exception e) {
            return false;
        }
    }

    public CompletableFuture<Result<List<String>>> listShares() {
        return submitGated(() -> active.listShares());
    }

    public CompletableFuture<Result<String>> setShare(final String share) {
        return submitGated(() -> {
            Result<String> result = active.setShare(share);
            // 连接时未指定共享、之后手动打开共享的场景，也要把共享名记进重连快照
            if (result.isOk() && activeConnection != null) {
                activeConnection = activeConnection.withShare(share);
            }
            return result;
        });
    }

    /** 网络诊断：不碰 SMB 连接，因此不加闸门，传输期间也能跑。 */
    public CompletableFuture<Result<String>> diagnose(final String ip, final int port) {
        return submitAny(() -> {
            String json = connectionManager
                    .callAttr("run_network_diagnostics", ip, Integer.valueOf(port))
                    .toString();
            return Result.ok(json);
        });
    }

    public CompletableFuture<Result<String>> disconnect() {
        return submitGated(() -> {
            safeDisconnect(pythonBackend);
            safeDisconnect(smb2Backend);
            active = pythonBackend;
            activeConnection = null;
            try {
                fileBrowser.callAttr("clear_clipboard");
            } catch (Exception ignored) {
                // Python 可能未初始化
            }
            return Result.ok("已断开");
        });
    }

    public String currentServerIp() {
        try {
            return active.currentServerIp();
        } catch (Exception e) {
            return "";
        }
    }

    public String currentShare() {
        try {
            return active.currentShare();
        } catch (Exception e) {
            return "";
        }
    }

    /** 当前生效的协议名称，用于界面展示。 */
    public String currentProtocolName() {
        try {
            return active.describe();
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------
    // 浏览
    // ------------------------------------------------------------------

    public CompletableFuture<Result<List<FileEntry>>> listDirectory(final String path) {
        return submitGated(() -> active.listDirectory(path));
    }

    /** @return 上级目录路径 */
    public CompletableFuture<Result<String>> navigateUp() {
        return submitGated(() -> active.navigateUp());
    }

    // ------------------------------------------------------------------
    // 文件操作
    // ------------------------------------------------------------------

    public CompletableFuture<Result<String>> createDirectory(final String name) {
        return submitGated(() -> active.createDirectory(name));
    }

    public CompletableFuture<Result<String>> rename(final String oldName, final String newName) {
        return submitGated(() -> active.rename(oldName, newName));
    }

    public CompletableFuture<Result<String>> remove(final String name, final boolean directory) {
        return submitGated(() -> active.remove(name, directory));
    }

    /** 仅写入本地剪贴板状态，不碰连接。 */
    public CompletableFuture<Result<String>> copyToClipboard(final String name, final boolean directory) {
        return submitAny(() -> active.copyToClipboard(name, directory));
    }

    public CompletableFuture<Result<String>> cutToClipboard(final String name, final boolean directory) {
        return submitAny(() -> active.cutToClipboard(name, directory));
    }

    public CompletableFuture<Result<String>> paste() {
        return submitGated(() -> active.paste());
    }

    /** @return 剪贴板信息，空对象表示剪贴板为空 */
    public CompletableFuture<Result<JSONObject>> clipboard() {
        return submitAny(() -> active.clipboard());
    }

    public CompletableFuture<Result<String>> clearClipboard() {
        return submitAny(() -> active.clearClipboard());
    }

    // ------------------------------------------------------------------
    // 传输
    // ------------------------------------------------------------------

    public CompletableFuture<Result<TransferOutcome>> upload(final String name, final String localPath) {
        return submitGated(() -> active.upload(name, localPath));
    }

    public CompletableFuture<Result<TransferOutcome>> downloadResume(final String name, final String localPath,
                                                                     final long startOffset) {
        return submitGated(() -> active.downloadResume(name, localPath, startOffset));
    }

    /**
     * 下发取消信号；返回是否确实取消了进行中的传输。
     *
     * 走控制通道，不进闸门：传输持锁时也必须能 instantaneous 把取消送进去。
     */
    public CompletableFuture<Result<Boolean>> cancelTransfer() {
        return submitControl(() -> Result.ok(Boolean.valueOf(active.cancelTransfer())));
    }

    /** 查询传输进度。同样走控制通道，不能被传输本身堵住。 */
    public CompletableFuture<Result<JSONObject>> transferState() {
        return submitControl(() -> active.transferState());
    }

    // ------------------------------------------------------------------
    // 已保存连接（始终由 Python 侧持久化）
    // ------------------------------------------------------------------

    public CompletableFuture<Result<JSONObject>> savedConnections() {
        return submitAny(() -> {
            String json = connectionManager.callAttr("get_all_connections_json").toString();
            JSONObject obj = json == null || json.trim().isEmpty() ? new JSONObject() : new JSONObject(json);
            return Result.ok(obj);
        });
    }

    public CompletableFuture<Result<String>> saveConnection(final ConnectionInfo info) {
        return submitAny(() -> ResponseParser.parse(
                connectionManager.callAttr("save_connection_json", info.toJson().toString()).toString()));
    }

    public CompletableFuture<Result<String>> deleteConnection(final String name) {
        return submitAny(() -> ResponseParser.parse(
                connectionManager.callAttr("delete_connection", name).toString()));
    }

    // ------------------------------------------------------------------
    // 基础设施
    // ------------------------------------------------------------------

    /** 需要独占 SMB 连接的操作：先抢闸门，抢不到直接结束。 */
    private <T> CompletableFuture<Result<T>> submitGated(final Callable<Result<T>> task) {
        final CompletableFuture<Result<T>> future = new CompletableFuture<>();
        try {
            pool.execute(() -> {
                boolean acquired = false;
                try {
                    acquired = connectionGate.tryAcquire(GATE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                if (!acquired) {
                    future.complete(Result.err("另一个传输或操作正在进行中，请稍后重试"));
                    return;
                }
                try {
                    future.complete(task.call());
                } catch (Exception e) {
                    future.complete(Result.err(describe(e)));
                } finally {
                    connectionGate.release();
                }
            });
        } catch (Exception e) {
            future.complete(Result.err("任务提交失败: " + describe(e)));
        }
        return future;
    }

    /** 不碰连接、或必须绕过闸门的操作。 */
    private <T> CompletableFuture<Result<T>> submitAny(final Callable<Result<T>> task) {
        return submitTo(pool, task);
    }

    /** 控制命令：单线程串行，永不被闸门影响。 */
    private <T> CompletableFuture<Result<T>> submitControl(final Callable<Result<T>> task) {
        return submitTo(controlExecutor, task);
    }

    private <T> CompletableFuture<Result<T>> submitTo(final ExecutorService executor,
                                                      final Callable<Result<T>> task) {
        final CompletableFuture<Result<T>> future = new CompletableFuture<>();
        try {
            executor.execute(() -> {
                try {
                    future.complete(task.call());
                } catch (Exception e) {
                    future.complete(Result.err(describe(e)));
                }
            });
        } catch (Exception e) {
            future.complete(Result.err("任务提交失败: " + describe(e)));
        }
        return future;
    }

    public void shutdown() {
        safeDisconnect(pythonBackend);
        safeDisconnect(smb2Backend);
        pool.shutdownNow();
        controlExecutor.shutdownNow();
    }

    private static int parsePort(String port) {
        try {
            int value = Integer.parseInt(port == null ? "" : port.trim());
            return value > 0 && value < 65536 ? value : 445;
        } catch (Exception e) {
            return 445;
        }
    }

    private static String describe(Exception e) {
        String msg = e.getMessage();
        Throwable cause = e.getCause();
        if (cause != null && cause.getMessage() != null) {
            msg = (msg == null ? "" : msg + "\n原因: ") + cause.getMessage();
        }
        return msg == null || msg.isEmpty() ? e.getClass().getSimpleName() : msg;
    }
}
