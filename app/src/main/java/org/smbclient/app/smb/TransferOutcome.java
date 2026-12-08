package org.smbclient.app.smb;

import org.json.JSONObject;

/**
 * 一次下载/上传的结果。
 *
 * 关键点：`cancelled` 与 `success` 是两个独立语义。“用户取消”需要保留已传字节
 * 以便断点续传，而“真正失败”不能当成可续传状态。
 */
public final class TransferOutcome {

    public final boolean success;
    public final boolean cancelled;
    public final String message;
    public final long totalBytes;
    public final long transferredBytes;

    public TransferOutcome(boolean success, boolean cancelled, String message,
                           long totalBytes, long transferredBytes) {
        this.success = success;
        this.cancelled = cancelled;
        this.message = message == null ? "" : message;
        this.totalBytes = totalBytes;
        this.transferredBytes = transferredBytes;
    }

    public static TransferOutcome fromJson(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new TransferOutcome(false, false, "空响应", 0, 0);
        }
        try {
            JSONObject obj = new JSONObject(json.trim());
            return new TransferOutcome(
                    obj.optBoolean("success", false),
                    obj.optBoolean("cancelled", false),
                    obj.optString("message", ""),
                    obj.optLong("total_bytes", 0),
                    obj.optLong("transferred_bytes", 0));
        } catch (Exception e) {
            return new TransferOutcome(false, false, "响应解析失败: " + e.getMessage(), 0, 0);
        }
    }

    public int percent() {
        if (totalBytes <= 0) {
            return 0;
        }
        long p = transferredBytes * 100 / totalBytes;
        return (int) Math.max(0, Math.min(100, p));
    }
}
