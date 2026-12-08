package org.smbclient.app.smb;

/** 路径与续传键的工具方法（纯函数，便于单测）。 */
public final class TransferKeys {

    private TransferKeys() {
    }

    /**
     * 生成断点续传记录的键：serverIp_share_/dir/file。
     *
     * 旧实现直接字符串相加，根目录时会得到 `ip_share_//file`（双斜杠），
     * 导致同一文件在不同入口下产生两条互不相认的记录。
     */
    public static String build(String serverIp, String share, String currentPath, String filename) {
        return safe(serverIp) + "_" + safe(share) + "_" + joinRemote(currentPath, filename);
    }

    /** 把当前目录与文件名拼成远端绝对路径，根目录不会产生双斜杠。 */
    public static String joinRemote(String currentPath, String filename) {
        String name = filename == null ? "" : filename;
        String base = currentPath == null || currentPath.trim().isEmpty() ? SessionState.ROOT : currentPath.trim();
        if (!base.startsWith(SessionState.ROOT)) {
            base = SessionState.ROOT + base;
        }
        while (base.length() > 1 && base.endsWith(SessionState.ROOT)) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.equals(SessionState.ROOT)) {
            return SessionState.ROOT + name;
        }
        return base + SessionState.ROOT + name;
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }
}
