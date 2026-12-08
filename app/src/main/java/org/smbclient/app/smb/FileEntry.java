package org.smbclient.app.smb;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 文件列表中的一行。把原先散在 Map&lt;String, Object&gt; 里的字段收敛为强类型对象。 */
public final class FileEntry {

    public final String filename;
    public final boolean directory;
    public final String sizeText;
    public final String timeText;

    public FileEntry(String filename, boolean directory, String sizeText, String timeText) {
        this.filename = filename == null ? "" : filename;
        this.directory = directory;
        this.sizeText = sizeText == null ? "" : sizeText;
        this.timeText = timeText == null ? "" : timeText;
    }

    public static FileEntry fromJson(JSONObject obj) {
        if (obj == null) {
            return new FileEntry("", false, "", "");
        }
        return new FileEntry(
                obj.optString("filename", ""),
                obj.optBoolean("isDirectory", false),
                obj.optString("file_size_str", ""),
                obj.optString("last_write_time_str", ""));
    }

    public static List<FileEntry> listFromJson(String json) {
        List<FileEntry> entries = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) {
            return entries;
        }
        try {
            JSONArray arr = new JSONArray(json.trim());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj != null) {
                    entries.add(fromJson(obj));
                }
            }
        } catch (Exception ignored) {
            // 响应损坏时返回空列表，不把异常抛给 UI
        }
        return entries;
    }

    @Override
    public String toString() {
        return filename + (directory ? "/" : "") + " (" + sizeText + ", " + timeText + ')';
    }
}
