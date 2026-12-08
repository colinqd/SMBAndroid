package org.smbclient.app.smb;

import org.json.JSONObject;

/**
 * 一条断点续传记录。
 *
 * 旧实现用 Java 原生序列化写入 `transfer_records.dat`，只要类结构改动一次，
 * 整份记录就会反序列化失败。现在改为 JSON 并带版本号，字段增删互不影响。
 */
public final class TransferRecord {

    public String remotePath = "";
    public String localPath = "";
    public String treeUriString = "";
    public long transferredBytes;
    public long totalBytes;
    public boolean download = true;
    public boolean useSaf;

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("remote_path", remotePath == null ? "" : remotePath);
            obj.put("local_path", localPath == null ? "" : localPath);
            obj.put("tree_uri", treeUriString == null ? "" : treeUriString);
            obj.put("transferred_bytes", transferredBytes);
            obj.put("total_bytes", totalBytes);
            obj.put("download", download);
            obj.put("use_saf", useSaf);
        } catch (Exception ignored) {
            // put(String, Object) 不会失败
        }
        return obj;
    }

    public static TransferRecord fromJson(JSONObject obj) {
        TransferRecord record = new TransferRecord();
        if (obj == null) {
            return record;
        }
        record.remotePath = obj.optString("remote_path", "");
        record.localPath = obj.optString("local_path", "");
        record.treeUriString = obj.optString("tree_uri", "");
        record.transferredBytes = obj.optLong("transferred_bytes", 0);
        record.totalBytes = obj.optLong("total_bytes", 0);
        record.download = obj.optBoolean("download", true);
        record.useSaf = obj.optBoolean("use_saf", false);
        return record;
    }
}
