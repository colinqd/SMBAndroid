package org.smbclient.app.smb;

/**
 * 统一返回结果。
 *
 * 现在后端存在两种 JSON 格式（旧 `[bool, msg]` 与新 `{ok, msg, data}`），
 * 两者都由 {@link ResponseParser} 归一成本类，UI 层不再直接接触 JSON。
 */
public final class Result<T> {

    private final boolean ok;
    private final String message;
    private final T data;

    private Result(boolean ok, String message, T data) {
        this.ok = ok;
        this.message = message == null ? "" : message;
        this.data = data;
    }

    public static <T> Result<T> ok(T data) {
        return new Result<>(true, "", data);
    }

    public static <T> Result<T> ok(String message, T data) {
        return new Result<>(true, message, data);
    }

    public static <T> Result<T> err(String message) {
        return new Result<>(false, message == null || message.isEmpty() ? "操作失败" : message, null);
    }

    public boolean isOk() {
        return ok;
    }

    public boolean isError() {
        return !ok;
    }

    public String message() {
        return message;
    }

    public T data() {
        return data;
    }

    @Override
    public String toString() {
        return "Result{ok=" + ok + ", message='" + message + "', data=" + data + '}';
    }
}
