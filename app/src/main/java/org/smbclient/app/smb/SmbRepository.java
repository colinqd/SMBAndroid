package org.smbclient.app.smb;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 业务层：全应用唯一跨语言入口。
 *
 * 职责：
 * 1. 收口所有 `callAttr` 与 JSON 解析（UI 层不再出现 PyObject / JSONArray）
 * 2. 用固定大小线程池取代散落的 `new Thread`
 * 3. 用信号量保证连接级操作串行，避免并发调用同一个 SMB 连接
 * 4. 控制通道（取消失、进度）单独一条线程，永远不被闸门卡住
 */
public final class SmbRepository {

    private static final int POOL_SIZE = 4;

    /** 抢连接闸门的等待上限。超过则认为有长任务在跑，直接结束本次操作。 */
    private static final int GATE_TIMEOUT_SECONDS = 30;

    private final PyObject connectionManager;
    private final PyObject fileBrowser;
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

    public CompletableFuture<Result<String>> connect(final String ip, final String port,
                                                     final String user, final String password,
                                                     final String share) {
        return submitGated(() -> ResponseParser.parse(
                connectionManager.callAttr("connect", ip, port, user, password, share).toString()));
    }

    public CompletableFuture<Result<List<String>>> listShares() {
        return submitAny(() -> {
            String json = connectionManager.callAttr("get_available_shares_json").toString();
            List<String> shares = new ArrayList<>();
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                String name = arr.optString(i, "");
                if (!name.isEmpty()) {
                    shares.add(name);
                }
            }
            return Result.ok(shares);
        });
    }

    public CompletableFuture<Result<String>> setShare(final String share) {
        return submitAny(() -> {
            connectionManager.callAttr("set_current_share", share);
            return Result.ok(share);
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
            connectionManager.callAttr("disconnect");
            fileBrowser.callAttr("clear_clipboard");
            return Result.ok("已断开");
        });
    }

    public String currentServerIp() {
        try {
            return connectionManager.callAttr("get_current_server_ip").toString();
        } catch (Exception e) {
            return "";
        }
    }

    public String currentShare() {
        try {
            return connectionManager.callAttr("get_current_share").toString();
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------
    // 浏览
    // ------------------------------------------------------------------

    public CompletableFuture<Result<List<FileEntry>>> listDirectory(final String path) {
        return submitGated(() -> {
            fileBrowser.callAttr("load_path", path);
            String json = fileBrowser.callAttr("get_current_files_json").toString();
            return Result.ok(FileEntry.listFromJson(json));
        });
    }

    /** @return 上级目录路径 */
    public CompletableFuture<Result<String>> navigateUp() {
        return submitGated(() -> {
            fileBrowser.callAttr("navigate_up");
            return Result.ok(fileBrowser.callAttr("get_current_path").toString());
        });
    }

    // ------------------------------------------------------------------
    // 文件操作
    // ------------------------------------------------------------------

    public CompletableFuture<Result<String>> createDirectory(final String name) {
        return submitGated(() -> ResponseParser.parse(
                fileBrowser.callAttr("create_directory", name).toString()));
    }

    public CompletableFuture<Result<String>> rename(final String oldName, final String newName) {
        return submitGated(() -> ResponseParser.parse(
                fileBrowser.callAttr("rename_item", oldName, newName).toString()));
    }

    public CompletableFuture<Result<String>> remove(final String name, final boolean directory) {
        return submitGated(() -> ResponseParser.parse(
                fileBrowser.callAttr("delete_item", name, directory).toString()));
    }

    /** 仅写入本地剪贴板状态，不碰连接。 */
    public CompletableFuture<Result<String>> copyToClipboard(final String name, final boolean directory) {
        return submitAny(() -> ResponseParser.parse(
                fileBrowser.callAttr("copy_to_clipboard", name, directory).toString()));
    }

    public CompletableFuture<Result<String>> cutToClipboard(final String name, final boolean directory) {
        return submitAny(() -> ResponseParser.parse(
                fileBrowser.callAttr("cut_to_clipboard", name, directory).toString()));
    }

    public CompletableFuture<Result<String>> paste() {
        return submitGated(() -> ResponseParser.parse(
                fileBrowser.callAttr("paste_from_clipboard").toString()));
    }

    /** @return 剪贴板信息，空对象表示剪贴板为空 */
    public CompletableFuture<Result<JSONObject>> clipboard() {
        return submitAny(() -> {
            String json = fileBrowser.callAttr("get_clipboard_info").toString();
            JSONObject obj = json == null || json.trim().isEmpty() ? new JSONObject() : new JSONObject(json);
            return Result.ok(obj);
        });
    }

    public CompletableFuture<Result<String>> clearClipboard() {
        return submitAny(() -> {
            fileBrowser.callAttr("clear_clipboard");
            return Result.ok("已清空");
        });
    }

    // ------------------------------------------------------------------
    // 传输
    // ------------------------------------------------------------------

    public CompletableFuture<Result<TransferOutcome>> upload(final String name, final String localPath) {
        return submitGated(() -> Result.ok(TransferOutcome.fromJson(
                fileBrowser.callAttr("upload_file", name, localPath).toString())));
    }

    public CompletableFuture<Result<TransferOutcome>> downloadResume(final String name, final String localPath,
                                                                     final long startOffset) {
        return submitGated(() -> Result.ok(TransferOutcome.fromJson(
                fileBrowser.callAttr("download_file_resume", name, localPath,
                        Integer.valueOf((int) Math.max(0, startOffset))).toString())));
    }

    /**
     * 下发取消信号；返回是否确实取消了进行中的传输。
     *
     * 走控制通道，不进闸门：传输持锁时也必须能 instantaneous 把取消送进去。
     */
    public CompletableFuture<Result<Boolean>> cancelTransfer() {
        return submitControl(() -> Result.ok(Boolean.valueOf(
                connectionManager.callAttr("cancel_transfer").toBoolean())));
    }

    /** 查询传输进度。同样走控制通道，不能被传输本身堵住。 */
    public CompletableFuture<Result<JSONObject>> transferState() {
        return submitControl(() -> {
            String json = connectionManager.callAttr("get_transfer_state_json").toString();
            return Result.ok(new JSONObject(json));
        });
    }

    // ------------------------------------------------------------------
    // 已保存连接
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
        pool.shutdownNow();
        controlExecutor.shutdownNow();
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
