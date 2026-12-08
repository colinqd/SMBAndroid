package org.smbclient.app.smb;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 将 Python 侧返回的 JSON 字符串解析为统一 {@link Result}。
 *
 * 兼容两种历史格式：
 * 1. 旧格式：`[true, "消息"]` 或 `[true, "消息", "数据"]`
 * 2. 新格式：`{"ok": true, "msg": "...", "data": ...}`
 * 同时也兼容 `success` / `message` 作为键名的写法。
 */
public final class ResponseParser {

    private ResponseParser() {
    }

    /** 解析任意响应体：先尝试数组，再尝试对象。 */
    public static Result<String> parse(String json) {
        if (json == null) {
            return Result.err("空响应");
        }
        String text = json.trim();
        if (text.isEmpty()) {
            return Result.err("空响应");
        }
        try {
            if (text.startsWith("[")) {
                return parseArray(text);
            }
            if (text.startsWith("{")) {
                return parseObject(new JSONObject(text));
            }
            return Result.err("无法识别的响应格式");
        } catch (Exception e) {
            return Result.err("响应解析失败: " + e.getMessage());
        }
    }

    /** 解析旧格式 `[bool, msg, data?]`。 */
    public static Result<String> parseArray(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Result.err("空响应");
        }
        try {
            JSONArray arr = new JSONArray(json.trim());
            if (arr.length() == 0) {
                return Result.err("空响应数组");
            }
            boolean ok = arr.optBoolean(0, false);
            String msg = arr.length() > 1 ? arr.optString(1, "") : "";
            String data = arr.length() > 2 ? arr.optString(2, "") : "";
            return ok ? Result.ok(msg, data) : Result.err(msg);
        } catch (Exception e) {
            return Result.err("响应解析失败: " + e.getMessage());
        }
    }

    /** 解析新格式 `{ok, msg, data}`，并兼容 `success` / `message`。 */
    public static Result<String> parseObject(JSONObject obj) {
        if (obj == null) {
            return Result.err("空响应");
        }
        boolean ok = obj.has("ok") ? obj.optBoolean("ok", false) : obj.optBoolean("success", false);
        String msg;
        if (obj.has("msg")) {
            msg = obj.optString("msg", "");
        } else {
            msg = obj.optString("message", "");
        }
        String data = "";
        if (!obj.isNull("data")) {
            data = String.valueOf(obj.opt("data"));
        }
        return ok ? Result.ok(msg, data) : Result.err(msg);
    }
}
