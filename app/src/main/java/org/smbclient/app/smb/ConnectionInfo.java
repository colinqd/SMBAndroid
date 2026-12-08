package org.smbclient.app.smb;

import org.json.JSONObject;

/** 一条已保存的连接配置。 */
public final class ConnectionInfo {

    public final String name;
    public final String serverIp;
    public final String port;
    public final String username;
    public final String password;
    public final String shareName;

    public ConnectionInfo(String name, String serverIp, String port, String username,
                          String password, String shareName) {
        this.name = nullToEmpty(name);
        this.serverIp = nullToEmpty(serverIp);
        this.port = nullToEmpty(port).isEmpty() ? "445" : port;
        this.username = nullToEmpty(username);
        this.password = nullToEmpty(password);
        this.shareName = nullToEmpty(shareName);
    }

    public static ConnectionInfo fromJson(String name, JSONObject obj) {
        JSONObject o = obj == null ? new JSONObject() : obj;
        return new ConnectionInfo(
                name,
                o.optString("server_ip", ""),
                o.optString("port", "445"),
                o.optString("username", ""),
                o.optString("password", ""),
                o.optString("share_name", ""));
    }

    /** 构造传给 Python 的保存载荷。 */
    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("name", name);
            obj.put("server_ip", serverIp);
            obj.put("port", port);
            obj.put("username", username);
            obj.put("password", password);
            obj.put("share_name", shareName);
        } catch (Exception ignored) {
            // put(String, Object) 不会抛受检异常，这里仅满足异常安全
        }
        return obj;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
