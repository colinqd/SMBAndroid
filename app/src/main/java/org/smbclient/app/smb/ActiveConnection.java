package org.smbclient.app.smb;

import java.util.Objects;

/**
 * 最近一次成功连接的参数快照，仅存活在内存中（进程重启即消失），
 * 供「断线一键重连」复用，避免用户重新填写表单。
 *
 * 不可变对象：共享名变化时用 {@link #withShare(String)} 生成新实例。
 */
public final class ActiveConnection {

    private final String ip;
    private final String port;
    private final String user;
    private final String password;
    private final String share;
    private final String protocol;

    private ActiveConnection(String ip, String port, String user, String password,
                             String share, String protocol) {
        this.ip = ip;
        this.port = port;
        this.user = user;
        this.password = password;
        this.share = share;
        this.protocol = protocol;
    }

    public static ActiveConnection of(String ip, String port, String user, String password,
                                      String share, String protocol) {
        return new ActiveConnection(
                ip == null ? "" : ip.trim(),
                port,
                user == null ? "" : user.trim(),
                password == null ? "" : password,
                share == null ? "" : share.trim(),
                protocol == null ? SmbProtocol.AUTO : protocol);
    }

    /** @return 换了共享名的新快照 */
    public ActiveConnection withShare(String newShare) {
        return new ActiveConnection(ip, port, user, password,
                newShare == null ? "" : newShare.trim(), protocol);
    }

    public String ip() {
        return ip;
    }

    public String port() {
        return port;
    }

    public String user() {
        return user;
    }

    public String password() {
        return password;
    }

    public String share() {
        return share;
    }

    public String protocol() {
        return protocol;
    }

    /** @return true 表示参数足以发起重连 */
    public boolean reconnectable() {
        return !ip.isEmpty() && !user.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ActiveConnection)) {
            return false;
        }
        ActiveConnection that = (ActiveConnection) o;
        return ip.equals(that.ip) && Objects.equals(port, that.port)
                && user.equals(that.user) && Objects.equals(password, that.password)
                && share.equals(that.share) && protocol.equals(that.protocol);
    }

    @Override
    public int hashCode() {
        return Objects.hash(ip, port, user, password, share, protocol);
    }
}
