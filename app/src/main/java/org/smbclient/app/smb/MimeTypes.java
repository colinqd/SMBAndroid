package org.smbclient.app.smb;

import android.webkit.MimeTypeMap;

import java.util.Locale;

/** 文件名到 MIME 类型的映射（取代原先手工维护的 25 行 switch）。 */
public final class MimeTypes {

    public static final String DEFAULT = "application/octet-stream";

    private MimeTypes() {
    }

    public static String of(String filename) {
        String extension = extensionOf(filename);
        if (extension.isEmpty()) {
            return DEFAULT;
        }
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        return type == null || type.isEmpty() ? DEFAULT : type;
    }

    /** 提取小写扩展名；无扩展名返回空串。 */
    public static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.US);
    }
}