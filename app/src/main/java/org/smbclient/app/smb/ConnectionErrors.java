package org.smbclient.app.smb;

import java.util.Locale;

/**
 * 识别「连接已失效」类错误信息。
 *
 * 两类后端的断连表现不同：
 * - smbj：连接被关闭后共享对象已失效，报 "DiskShare has already been closed"；
 *   传输层断裂时报 "EOF while reading packet"、"Connection reset" 等。
 * - pysmb：断连后报 "Not connected" 或中文的「未连接」。
 *
 * 判断必须保守：把普通业务失败（文件被占用、目录不存在）误判为断连，
 * 会弹出不必要的重连对话框。
 */
public final class ConnectionErrors {

    /** 统一小写后做包含匹配的关键字。 */
    private static final String[] MARKERS = {
            "already been closed",
            "not connected",
            "connection reset",
            "broken pipe",
            "eof while reading",
            "连接已断",
    };

    private ConnectionErrors() {
    }

    /** @return true 表示该错误信息指向连接失效，值得提示用户重连 */
    public static boolean isLost(String message) {
        if (message == null || message.isEmpty()) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        for (String marker : MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }
}
