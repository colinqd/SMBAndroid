package org.smbclient.app.smb;

/**
 * 远端路径的纯函数工具。
 *
 * 应用内部统一使用 UI 路径（以 "/" 开头、以 "/" 分隔、根目录为 "/"），
 * smbj 需要 Windows 风格路径（根目录为空串、以 "\\" 分隔）。
 * 把转换集中在这里，便于单元测试，也避免各调用点各写一遍。
 */
public final class SmbPaths {

    private SmbPaths() {
    }

    /** 规范化 UI 路径：确保以 "/" 开头、无重复分隔符、除根外无结尾 "/"。 */
    public static String normalize(String uiPath) {
        if (uiPath == null) {
            return "/";
        }
        String path = uiPath.trim().replace('\\', '/');
        if (path.isEmpty()) {
            return "/";
        }
        while (path.contains("//")) {
            path = path.replace("//", "/");
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        while (path.length() > 1 && path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path;
    }

    /** UI 路径 -> smbj 路径；根目录返回空串。 */
    public static String toSmb(String uiPath) {
        String normalized = normalize(uiPath);
        if ("/".equals(normalized)) {
            return "";
        }
        return normalized.substring(1).replace('/', '\\');
    }

    /** 在当前目录下拼一个子项名称。 */
    public static String join(String uiDir, String name) {
        String dir = normalize(uiDir);
        String child = name == null ? "" : name.trim().replace('\\', '/');
        while (child.startsWith("/")) {
            child = child.substring(1);
        }
        if (child.isEmpty()) {
            return dir;
        }
        return "/".equals(dir) ? "/" + child : dir + "/" + child;
    }

    /** 上一级 UI 路径；已在根目录时返回 "/"。 */
    public static String parent(String uiPath) {
        String normalized = normalize(uiPath);
        if ("/".equals(normalized)) {
            return "/";
        }
        int index = normalized.lastIndexOf('/');
        return index <= 0 ? "/" : normalized.substring(0, index);
    }

    /** 取路径最后一段；根目录返回空串。 */
    public static String fileName(String uiPath) {
        String normalized = normalize(uiPath);
        if ("/".equals(normalized)) {
            return "";
        }
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }
}
