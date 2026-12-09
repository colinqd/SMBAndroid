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

    /** 协议选择：自动 / SMB2 / SMB1，取值见 {@link SmbProtocol}。 */
    public final String protocol;

    /**
     * 该连接的密码在读取时解密失败（例如卸载重装导致 Keystore 密钥被销毁）。
     *
     * Python 侧解密失败时不会把密码清空，而是原样保留密文并置上
     * password_decrypt_failed 标记。UI 必须消费该标记：把输入框留空并提示
     * 用户重新输入，否则用户看到的是一串密文（48 个圆点），既无法使用也无法辨认。
     */
    public final boolean passwordDecryptFailed;

    public ConnectionInfo(String name, String serverIp, String port, String username,
                          String password, String shareName) {
        this(name, serverIp, port, username, password, shareName, SmbProtocol.AUTO, false);
    }

    public ConnectionInfo(String name, String serverIp, String port, String username,
                          String password, String shareName, boolean passwordDecryptFailed) {
        this(name, serverIp, port, username, password, shareName, SmbProtocol.AUTO, passwordDecryptFailed);
    }

    public ConnectionInfo(String name, String serverIp, String port, String username,
                          String password, String shareName, String protocol,
                          boolean passwordDecryptFailed) {
        this.name = nullToEmpty(name);
        this.serverIp = nullToEmpty(serverIp);
        this.port = nullToEmpty(port).isEmpty() ? "445" : port;
        this.username = nullToEmpty(username);
        this.password = nullToEmpty(password);
        this.shareName = nullToEmpty(shareName);
        this.protocol = normalizeProtocol(protocol);
        this.passwordDecryptFailed = passwordDecryptFailed;
    }

    public static ConnectionInfo fromJson(String name, JSONObject obj) {
        JSONObject o = obj == null ? new JSONObject() : obj;
        return new ConnectionInfo(
                name,
                o.optString("server_ip", ""),
                o.optString("port", "445"),
                o.optString("username", ""),
                o.optString("password", ""),
                o.optString("share_name", ""),
                o.optString("protocol", SmbProtocol.AUTO),
                o.optBoolean("password_decrypt_failed", false));
    }

    /** 可直接回填到密码框的明文：解密失败时必须为空，绝不回填密文。 */
    public String usablePassword() {
        return passwordDecryptFailed ? "" : password;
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
            obj.put("protocol", protocol);
        } catch (Exception ignored) {
            // put(String, Object) 不会抛受检异常，这里仅满足异常安全
        }
        return obj;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 只接受已知协议取值，其余（含 null、空串、旧数据）一律视为自动。 */
    private static String normalizeProtocol(String value) {
        if (SmbProtocol.SMB2.equals(value) || SmbProtocol.SMB1.equals(value)) {
            return value;
        }
        return SmbProtocol.AUTO;
    }
}
