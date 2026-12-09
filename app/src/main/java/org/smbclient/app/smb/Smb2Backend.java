package org.smbclient.app.smb;

import com.hierynomus.msdtyp.AccessMask;
import com.hierynomus.mserref.NtStatus;
import com.hierynomus.msfscc.FileAttributes;
import com.hierynomus.msfscc.fileinformation.FileIdBothDirectoryInformation;
import com.hierynomus.mssmb2.SMBApiException;
import com.hierynomus.mssmb2.SMB2CreateDisposition;
import com.hierynomus.mssmb2.SMB2ShareAccess;
import com.hierynomus.smbj.SMBClient;
import com.hierynomus.smbj.SmbConfig;
import com.hierynomus.smbj.auth.AuthenticationContext;
import com.hierynomus.smbj.connection.Connection;
import com.hierynomus.smbj.session.Session;
import com.hierynomus.smbj.share.DiskShare;
import com.hierynomus.smbj.share.Directory;
import com.hierynomus.smbj.share.File;

import org.json.JSONObject;

import java.io.FileInputStream;
import java.io.RandomAccessFile;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * SMB2 / SMB2.1 / SMB3.0 / SMB3.1.1 后端，基于 smbj。
 *
 * 约束：
 * - 同一时刻只一个线程使用本对象（由 SmbRepository 的连接闸门保证）
 * - 传输取消与进度由 {@link TransferState} 在块边界响应，控制线程可直接下发
 * - SMB2 协议不提供共享枚举能力，listShares 返回明确提示
 */
public final class Smb2Backend implements SmbBackend {

    private static final int CHUNK = 256 * 1024;
    /** 单次请求的等待上限，保证操作失败时能快速反馈。 */
    private static final int TIMEOUT_SECONDS = 30;
    /**
     * 连接空闲读超时。smbj 的常驻读取线程在 SoTimeout 内收不到任何数据
     * （包括用户浏览目录之间的空闲间隙）就会断开整个连接，导致
     * "DiskShare has already been closed"。该值必须远大于请求超时，
     * 覆盖用户在目录页停留的常见时长。
     */
    private static final int SO_TIMEOUT_SECONDS = 300;

    private final TransferState state = new TransferState();

    private SMBClient client;
    private Connection connection;
    private Session session;
    private DiskShare share;

    private String host = "";
    private String shareName = "";
    private String currentPath = "/";
    private String dialect = "SMB2/3";

    private JSONObject clipboard = new JSONObject();

    // ------------------------------------------------------------------
    // 连接
    // ------------------------------------------------------------------

    @Override
    public Result<String> connect(String host, int port, String user, String password, String share) {
        disconnect();
        this.host = host == null ? "" : host.trim();
        if (this.host.isEmpty()) {
            return Result.err("服务器地址不能为空");
        }
        try {
            SmbConfig config = SmbConfig.builder()
                    .withTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .withSoTimeout(SO_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .withDfsEnabled(false)
                    .build();
            client = new SMBClient(config);
            connection = client.connect(this.host, port);
            session = connection.authenticate(authentication(user, password));
            try {
                dialect = connection.getNegotiatedProtocol() != null
                        && connection.getNegotiatedProtocol().getDialect() != null
                        ? connection.getNegotiatedProtocol().getDialect().toString()
                        : "SMB2/3";
            } catch (Exception ignored) {
                dialect = "SMB2/3";
            }
            shareName = share == null ? "" : share.trim();
            currentPath = "/";
            if (!shareName.isEmpty()) {
                Result<String> opened = openShare(shareName);
                if (opened.isError()) {
                    disconnect();
                    return opened;
                }
            }
            return Result.ok("连接成功（" + dialectText() + "）");
        } catch (Exception e) {
            disconnect();
            return Result.err("SMB2/3 连接失败: " + describe(e));
        }
    }

    private AuthenticationContext authentication(String user, String password) {
        String name = user == null ? "" : user.trim();
        String domain = "";
        int slash = name.indexOf('\\');
        if (slash > 0) {
            domain = name.substring(0, slash);
            name = name.substring(slash + 1);
        } else {
            int at = name.indexOf('@');
            if (at > 0) {
                domain = name.substring(at + 1);
                name = name.substring(0, at);
            }
        }
        if (name.isEmpty()) {
            return AuthenticationContext.anonymous();
        }
        char[] secret = password == null ? new char[0] : password.toCharArray();
        return new AuthenticationContext(name, secret, domain);
    }

    private Result<String> openShare(String share) {
        try {
            // 先连上新共享再替换旧共享：新共享打不开时，原共享仍然可用
            DiskShare opened = (DiskShare) session.connectShare(share);
            DiskShare previous = this.share;
            this.share = opened;
            this.shareName = share;
            this.currentPath = "/";
            closeQuietly(previous);
            return Result.ok(share);
        } catch (Exception e) {
            return Result.err("无法打开共享 \"" + share + "\": " + describe(e));
        }
    }

    @Override
    public Result<List<String>> listShares() {
        return Result.err("SMB2/3 协议不提供共享枚举，请手动输入共享名");
    }

    @Override
    public boolean supportsShareList() {
        return false;
    }

    @Override
    public Result<String> setShare(String share) {
        if (share == null || share.trim().isEmpty()) {
            return Result.err("共享名不能为空");
        }
        if (share.equals(shareName) && this.share != null) {
            return Result.ok(share);
        }
        return openShare(share.trim());
    }

    // ------------------------------------------------------------------
    // 浏览
    // ------------------------------------------------------------------

    @Override
    public Result<List<FileEntry>> listDirectory(String path) {
        if (share == null) {
            return Result.err("未选择共享目录");
        }
        currentPath = SmbPaths.normalize(path);
        try {
            List<FileIdBothDirectoryInformation> items = share.list(SmbPaths.toSmb(currentPath));
            List<FileEntry> entries = new ArrayList<>();
            for (FileIdBothDirectoryInformation info : items) {
                if (info == null) {
                    continue;
                }
                String name = info.getFileName();
                if (name == null || name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                    continue;
                }
                boolean directory = isDirectory(info);
                entries.add(new FileEntry(
                        name,
                        directory,
                        directory ? "" : formatSize(info.getEndOfFile()),
                        formatTime(info)));
            }
            Collections.sort(entries, new Comparator<FileEntry>() {
                @Override
                public int compare(FileEntry a, FileEntry b) {
                    if (a.directory != b.directory) {
                        return a.directory ? -1 : 1;
                    }
                    return a.filename.toLowerCase(Locale.ROOT)
                            .compareTo(b.filename.toLowerCase(Locale.ROOT));
                }
            });
            return Result.ok(entries);
        } catch (Exception e) {
            return Result.err("列出目录失败: " + describe(e));
        }
    }

    @Override
    public Result<String> navigateUp() {
        currentPath = SmbPaths.parent(currentPath);
        return Result.ok(currentPath);
    }

    // ------------------------------------------------------------------
    // 文件操作
    // ------------------------------------------------------------------

    @Override
    public Result<String> createDirectory(String name) {
        if (share == null) {
            return Result.err("未选择共享目录");
        }
        String full = SmbPaths.toSmb(SmbPaths.join(currentPath, name));
        if (full.isEmpty()) {
            return Result.err("目录名不能为空");
        }
        try {
            share.mkdir(full);
            return Result.ok("目录创建成功");
        } catch (Exception e) {
            return Result.err("创建目录失败: " + describe(e));
        }
    }

    @Override
    public Result<String> rename(String oldName, String newName) {
        if (share == null) {
            return Result.err("未选择共享目录");
        }
        if (newName == null || newName.trim().isEmpty()) {
            return Result.err("名称不能为空");
        }
        String oldUi = SmbPaths.join(currentPath, oldName);
        String newUi = SmbPaths.join(currentPath, newName.trim());
        try {
            renameEntry(SmbPaths.toSmb(oldUi), SmbPaths.toSmb(newUi));
            return Result.ok("重命名成功");
        } catch (Exception e) {
            return Result.err("重命名失败: " + describe(e));
        }
    }

    @Override
    public Result<String> remove(String name, boolean directory) {
        if (share == null) {
            return Result.err("未选择共享目录");
        }
        String full = SmbPaths.toSmb(SmbPaths.join(currentPath, name));
        try {
            if (directory) {
                share.rmdir(full, false);
            } else {
                share.rm(full);
            }
            return Result.ok(directory ? "目录删除成功" : "文件删除成功");
        } catch (Exception e) {
            return Result.err((directory ? "删除目录失败: " : "删除文件失败: ") + describe(e));
        }
    }

    // ------------------------------------------------------------------
    // 剪贴板
    // ------------------------------------------------------------------

    @Override
    public Result<String> copyToClipboard(String name, boolean directory) {
        setClipboard("copy", name, directory);
        return Result.ok("已复制 " + name + " 到剪贴板");
    }

    @Override
    public Result<String> cutToClipboard(String name, boolean directory) {
        setClipboard("cut", name, directory);
        return Result.ok("已剪切 " + name + " 到剪贴板");
    }

    private void setClipboard(String operation, String name, boolean directory) {
        try {
            JSONObject item = new JSONObject();
            item.put("filename", name);
            item.put("path", SmbPaths.join(currentPath, name));
            item.put("is_dir", directory);

            // 同操作、同共享时追加（同名去重）；否则重建剪贴板
            if (clipboard.has("items") && clipboard.optString("operation", "").equals(operation)
                    && clipboard.optString("share", "").equals(shareName)) {
                org.json.JSONArray items = clipboard.optJSONArray("items");
                org.json.JSONArray kept = new org.json.JSONArray();
                boolean existed = false;
                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject existing = items.optJSONObject(i);
                        if (existing == null) {
                            continue;
                        }
                        if (name.equals(existing.optString("filename", ""))) {
                            existed = true;
                            kept.put(item);
                        } else {
                            kept.put(existing);
                        }
                    }
                }
                if (!existed) {
                    kept.put(item);
                }
                clipboard.put("items", kept);
            } else {
                org.json.JSONArray items = new org.json.JSONArray();
                items.put(item);
                clipboard = new JSONObject();
                clipboard.put("operation", operation);
                clipboard.put("share", shareName);
                clipboard.put("items", items);
            }
        } catch (Exception ignored) {
            // JSON 操作不会失败
        }
    }

    @Override
    public Result<String> paste() {
        org.json.JSONArray items = clipboard.optJSONArray("items");
        if (clipboard.length() == 0 || items == null || items.length() == 0) {
            return Result.err("剪贴板为空");
        }
        if (share == null) {
            return Result.err("未选择共享目录");
        }
        String operation = clipboard.optString("operation", "");
        String srcShare = clipboard.optString("share", "");
        if (!srcShare.isEmpty() && !srcShare.equals(shareName)) {
            return Result.err("不支持跨共享操作");
        }
        String verb = "copy".equals(operation) ? "复制" : "移动";
        if (!"copy".equals(operation) && !"cut".equals(operation)) {
            return Result.err("未知操作");
        }

        int okCount = 0;
        int skipped = 0;
        List<String> failures = new ArrayList<>();
        try {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String srcPath = item.optString("path", "");
                String filename = item.optString("filename", "");
                String dstPath = SmbPaths.join(currentPath, filename);
                if (SmbPaths.normalize(srcPath).equals(SmbPaths.normalize(dstPath))) {
                    skipped++; // 粘贴到原目录，跳过
                    continue;
                }
                try {
                    if ("copy".equals(operation)) {
                        copyEntry(SmbPaths.toSmb(srcPath), SmbPaths.toSmb(dstPath),
                                item.optBoolean("is_dir", false));
                    } else {
                        renameEntry(SmbPaths.toSmb(srcPath), SmbPaths.toSmb(dstPath));
                    }
                    okCount++;
                } catch (Exception e) {
                    failures.add(filename + ": " + describe(e));
                }
            }
        } catch (Exception e) {
            return Result.err(verb + "失败: " + describe(e));
        }

        if (failures.isEmpty()) {
            if (okCount == 0 && skipped > 0) {
                return Result.err("源和目标相同");
            }
            if ("cut".equals(operation)) {
                clipboard = new JSONObject();
            }
            return Result.ok(verb + "完成 " + okCount + " 项");
        }
        if (okCount == 0) {
            return Result.err(verb + "失败: " + String.join("；", failures));
        }
        // 部分失败时保留剪贴板，便于重试
        return Result.ok(verb + "完成 " + okCount + " 项，失败 " + failures.size() + " 项");
    }

    @Override
    public Result<JSONObject> clipboard() {
        return Result.ok(clipboard);
    }

    @Override
    public Result<String> clearClipboard() {
        clipboard = new JSONObject();
        return Result.ok("已清空");
    }

    // ------------------------------------------------------------------
    // 传输
    // ------------------------------------------------------------------

    @Override
    public Result<TransferOutcome> upload(String name, String localPath) {
        if (share == null) {
            return Result.ok(new TransferOutcome(false, false, "未选择共享目录", 0, 0));
        }
        java.io.File local = new java.io.File(localPath);
        if (!local.exists() || !local.isFile()) {
            return Result.ok(new TransferOutcome(false, false, "本地文件不存在", 0, 0));
        }
        String remote = SmbPaths.toSmb(SmbPaths.join(currentPath, name));
        long total = local.length();
        state.begin("upload", local.getName(), total, 0);
        long written = 0;
        boolean cancelled = false;
        String error = null;
        File target = null;
        try {
            target = share.openFile(remote,
                    EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.FILE_WRITE_DATA),
                    null, SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OVERWRITE_IF, null);
            try (FileInputStream in = new FileInputStream(local)) {
                byte[] buffer = new byte[CHUNK];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    if (state.isCancelled()) {
                        throw new TransferCancelled();
                    }
                    byte[] chunk = read == buffer.length ? buffer : Arrays.copyOf(buffer, read);
                    target.write(chunk, written);
                    written += read;
                    state.progress(read);
                }
            }
        } catch (TransferCancelled e) {
            cancelled = true;
        } catch (Exception e) {
            error = describe(e);
        } finally {
            if (target != null) {
                try {
                    target.close();
                } catch (Exception ignored) {
                    // 忽略关闭异常
                }
            }
            state.finish();
        }

        if (cancelled) {
            try {
                share.rm(remote);
            } catch (Exception ignored) {
                // 清理未完成的上传文件失败不影响取消语义
            }
            return Result.ok(new TransferOutcome(false, true, "上传已取消", total, written));
        }
        if (error != null) {
            return Result.ok(new TransferOutcome(false, false, "上传失败: " + error, total, written));
        }
        return Result.ok(new TransferOutcome(true, false, "上传成功 (" + total + " bytes)", total, written));
    }

    @Override
    public Result<TransferOutcome> downloadResume(String name, String localPath, long startOffset) {
        if (share == null) {
            return Result.ok(new TransferOutcome(false, false, "未选择共享目录", 0, 0));
        }
        String remote = SmbPaths.toSmb(SmbPaths.join(currentPath, name));
        java.io.File local = new java.io.File(localPath);
        java.io.File parent = local.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }

        long offset = Math.max(0, startOffset);
        if (offset > 0 && (!local.exists() || local.length() < offset)) {
            offset = 0;
        }

        File source = null;
        long total = 0;
        long written = offset;
        boolean cancelled = false;
        String error = null;
        try {
            source = share.openFile(remote,
                    EnumSet.of(AccessMask.GENERIC_READ, AccessMask.FILE_READ_DATA),
                    null, SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN, null);
            total = source.getLength();
            state.begin("download", local.getName(), total, offset);
            try (RandomAccessFile out = new RandomAccessFile(local, "rw")) {
                out.seek(offset);
                long position = offset;
                byte[] buffer = new byte[CHUNK];
                int read;
                while ((read = source.read(buffer, position)) > 0) {
                    if (state.isCancelled()) {
                        throw new TransferCancelled();
                    }
                    out.write(buffer, 0, read);
                    position += read;
                    written = position;
                    state.progress(read);
                }
            }
        } catch (TransferCancelled e) {
            cancelled = true;
        } catch (Exception e) {
            error = describe(e);
        } finally {
            if (source != null) {
                try {
                    source.close();
                } catch (Exception ignored) {
                    // 忽略关闭异常
                }
            }
            state.finish();
        }

        if (cancelled) {
            return Result.ok(new TransferOutcome(false, true, "下载已取消", total, written));
        }
        if (error != null) {
            return Result.ok(new TransferOutcome(false, false, "下载中断: " + error, total, written));
        }
        if (total > 0 && written < total) {
            return Result.ok(new TransferOutcome(false, false,
                    "下载不完整: " + written + "/" + total + " bytes", total, written));
        }
        return Result.ok(new TransferOutcome(true, false, "下载成功", total, written));
    }

    @Override
    public boolean cancelTransfer() {
        return state.cancel();
    }

    @Override
    public Result<JSONObject> transferState() {
        return Result.ok(state.snapshot());
    }

    // ------------------------------------------------------------------
    // 会话
    // ------------------------------------------------------------------

    @Override
    public void disconnect() {
        closeQuietly(share);
        share = null;
        if (session != null) {
            try {
                session.close();
            } catch (Exception ignored) {
                // 忽略
            }
            session = null;
        }
        if (connection != null) {
            try {
                connection.close();
            } catch (Exception ignored) {
                // 忽略
            }
            connection = null;
        }
        if (client != null) {
            try {
                client.close();
            } catch (Exception ignored) {
                // 忽略
            }
            client = null;
        }
        shareName = "";
        currentPath = "/";
        clipboard = new JSONObject();
    }

    @Override
    public String currentServerIp() {
        return host;
    }

    @Override
    public String currentShare() {
        return shareName;
    }

    @Override
    public String describe() {
        return dialectText();
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private String dialectText() {
        if (dialect == null) {
            return "SMB2/3";
        }
        switch (dialect) {
            case "SMB_2_0_2":
                return "SMB 2.0.2";
            case "SMB_2_1":
            case "SMB_2XX":
                return "SMB 2.1";
            case "SMB_3_0":
                return "SMB 3.0";
            case "SMB_3_0_2":
                return "SMB 3.0.2";
            case "SMB_3_1_1":
                return "SMB 3.1.1";
            default:
                return "SMB2/3";
        }
    }

    private boolean isDirectory(FileIdBothDirectoryInformation info) {
        return (info.getFileAttributes() & FileAttributes.FILE_ATTRIBUTE_DIRECTORY.getValue()) != 0;
    }

    private boolean isDirectory(String smbPath) {
        try {
            return share.folderExists(smbPath);
        } catch (Exception e) {
            return false;
        }
    }

    private void renameEntry(String oldSmb, String newSmb) {
        if (oldSmb.isEmpty() || newSmb.isEmpty()) {
            throw new IllegalArgumentException("路径不能为空");
        }
        if (isDirectory(oldSmb)) {
            Directory dir = share.openDirectory(oldSmb,
                    EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES),
                    null, SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN, null);
            try {
                dir.rename(newSmb, true);
            } finally {
                closeQuietly(dir);
            }
        } else {
            File file = share.openFile(oldSmb,
                    EnumSet.of(AccessMask.DELETE, AccessMask.FILE_READ_ATTRIBUTES),
                    null, SMB2ShareAccess.ALL,
                    SMB2CreateDisposition.FILE_OPEN, null);
            try {
                file.rename(newSmb, true);
            } finally {
                closeQuietly(file);
            }
        }
    }

    private void copyEntry(String srcSmb, String dstSmb, boolean directory) throws Exception {
        if (directory) {
            copyDirectory(srcSmb, dstSmb);
            return;
        }
        try (File in = share.openFile(srcSmb,
                EnumSet.of(AccessMask.GENERIC_READ, AccessMask.FILE_READ_DATA),
                null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)) {
            try (File out = share.openFile(dstSmb,
                    EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.FILE_WRITE_DATA),
                    null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OVERWRITE_IF, null)) {
                byte[] buffer = new byte[CHUNK];
                long position = 0;
                int read;
                while ((read = in.read(buffer, position)) > 0) {
                    byte[] chunk = read == buffer.length ? buffer : Arrays.copyOf(buffer, read);
                    out.write(chunk, position);
                    position += read;
                }
            }
        }
    }

    private void copyDirectory(String srcSmb, String dstSmb) throws Exception {
        share.mkdir(dstSmb);
        for (FileIdBothDirectoryInformation info : share.list(srcSmb)) {
            String name = info.getFileName();
            if (name == null || name.isEmpty() || ".".equals(name) || "..".equals(name)) {
                continue;
            }
            String childSrc = srcSmb + "\\" + name;
            String childDst = dstSmb + "\\" + name;
            if (isDirectory(info)) {
                copyDirectory(childSrc, childDst);
            } else {
                copyEntry(childSrc, childDst, false);
            }
        }
    }

    private static String formatSize(long size) {
        double value = size;
        String[] units = {"B", "KB", "MB", "GB", "TB"};
        for (String unit : units) {
            if (value < 1024.0) {
                return String.format(Locale.ROOT, "%.1f %s", value, unit);
            }
            value /= 1024.0;
        }
        return String.format(Locale.ROOT, "%.1f PB", value);
    }

    private static String formatTime(FileIdBothDirectoryInformation info) {
        try {
            if (info.getLastWriteTime() == null) {
                return "";
            }
            long millis = windowsTimeToEpochMillis(info.getLastWriteTime().getWindowsTimeStamp());
            if (millis <= 0) {
                return "";
            }
            return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT)
                    .format(new Date(millis));
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Windows FILETIME（自 1601-01-01 起的 100 纳秒数）转 Unix 毫秒。
     *
     * 不调用 smbj 的 toEpochMillis()，因为它内部依赖 java.time.Instant，
     * 在 API 24/25 上存在兼容风险；这里用常量直接换算。
     */
    static long windowsTimeToEpochMillis(long windowsTime) {
        if (windowsTime <= 0) {
            return 0;
        }
        return windowsTime / 10000L - 11644473600000L;
    }

    private static void closeQuietly(java.lang.AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 忽略关闭异常
        }
    }

    private static String describe(Throwable e) {
        if (e == null) {
            return "未知错误";
        }
        String friendly = friendlyStatus(e);
        if (friendly != null) {
            return friendly;
        }
        String message = e.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return e.getClass().getSimpleName();
        }
        Throwable cause = e.getCause();
        if (cause != null && cause != e && cause.getMessage() != null
                && !message.contains(cause.getMessage())) {
            return message + " (" + cause.getMessage() + ")";
        }
        return message;
    }

    /** 把 smbj 抛出的 SMB 状态码翻成中文，未识别的返回 null 交给通用分支。 */
    private static String friendlyStatus(Throwable e) {
        Throwable current = e;
        for (int depth = 0; current != null && depth < 8; depth++) {
            if (current instanceof SMBApiException) {
                NtStatus status = ((SMBApiException) current).getStatus();
                String text = statusText(status);
                if (text != null) {
                    return text + " (" + status + ")";
                }
                return null;
            }
            if (current.getCause() == current) {
                break;
            }
            current = current.getCause();
        }
        return null;
    }

    /** 状态码到中文提示的纯函数映射，便于单测。 */
    static String statusText(NtStatus status) {
        if (status == null) {
            return null;
        }
        switch (status) {
            case STATUS_LOGON_FAILURE:
                return "用户名或密码错误";
            case STATUS_PASSWORD_EXPIRED:
                return "账号密码已过期";
            case STATUS_ACCOUNT_DISABLED:
                return "账号已被禁用";
            case STATUS_ACCESS_DENIED:
                return "访问被拒绝（账号无权限，或共享要求加密）";
            case STATUS_BAD_NETWORK_NAME:
                return "共享不存在或不可访问";
            case STATUS_OBJECT_NAME_NOT_FOUND:
            case STATUS_OBJECT_PATH_NOT_FOUND:
                return "文件或路径不存在";
            case STATUS_SHARING_VIOLATION:
                return "文件正被其他程序占用";
            case STATUS_DISK_FULL:
                return "服务器磁盘空间不足";
            case STATUS_DIRECTORY_NOT_EMPTY:
                return "目录非空，无法删除";
            case STATUS_FILE_IS_A_DIRECTORY:
                return "目标是目录";
            case STATUS_NOT_A_DIRECTORY:
                return "目标不是目录";
            case STATUS_NOT_SUPPORTED:
                return "服务器不支持该操作";
            case STATUS_NETWORK_NAME_DELETED:
            case STATUS_USER_SESSION_DELETED:
            case STATUS_CONNECTION_DISCONNECTED:
            case STATUS_FILE_CLOSED:
                return "连接已断开，请重新连接";
            case STATUS_INVALID_PARAMETER:
                return "参数无效";
            default:
                return null;
        }
    }

    /** 传输取消信号（块边界抛出）。 */
    private static final class TransferCancelled extends RuntimeException {
    }

    /** 传输进度与控制标志，供控制线程访问。 */
    private static final class TransferState {
        private String kind = "";
        private String name = "";
        private long transferred;
        private long total;
        private boolean active;
        private boolean cancelled;

        synchronized void begin(String kind, String name, long total, long already) {
            this.kind = kind;
            this.name = name == null ? "" : name;
            this.total = total;
            this.transferred = already;
            this.active = true;
            this.cancelled = false;
        }

        synchronized boolean isCancelled() {
            return cancelled;
        }

        synchronized boolean cancel() {
            if (!active) {
                return false;
            }
            cancelled = true;
            return true;
        }

        synchronized void progress(long delta) {
            transferred += delta;
        }

        synchronized void finish() {
            active = false;
        }

        synchronized JSONObject snapshot() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("active", active);
                obj.put("kind", kind);
                obj.put("name", name);
                obj.put("transferred", transferred);
                obj.put("total", total);
                obj.put("cancelled", cancelled);
            } catch (Exception ignored) {
                // put 不会失败
            }
            return obj;
        }
    }
}
