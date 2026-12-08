package org.smbclient.app.smb;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 断点续传记录的持久化（JSON + 版本号）。
 *
 * 序列化与反序列化是不依赖 Android 的纯逻辑，因此可以直接写 JUnit 单测。
 */
public final class TransferRecordStore {

    public static final int VERSION = 2;
    private static final String KEY_VERSION = "version";
    private static final String KEY_RECORDS = "records";

    private final File file;

    public TransferRecordStore(File file) {
        this.file = file;
    }

    public Map<String, TransferRecord> load() {
        if (file == null || !file.exists()) {
            return new LinkedHashMap<>();
        }
        try (Reader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder();
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                sb.append(buffer, 0, read);
            }
            return deserialize(sb.toString());
        } catch (Exception e) {
            // 记录损坏只影响续传，不能影响应用启动
            return new LinkedHashMap<>();
        }
    }

    public boolean save(Map<String, TransferRecord> records) {
        if (file == null) {
            return false;
        }
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            try (Writer writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
                writer.write(serialize(records));
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static String serialize(Map<String, TransferRecord> records) {
        JSONObject root = new JSONObject();
        JSONObject items = new JSONObject();
        try {
            root.put(KEY_VERSION, VERSION);
            if (records != null) {
                for (Map.Entry<String, TransferRecord> entry : records.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        items.put(entry.getKey(), entry.getValue().toJson());
                    }
                }
            }
            root.put(KEY_RECORDS, items);
        } catch (Exception ignored) {
            // 同上，put 不会失败
        }
        return root.toString();
    }

    public static Map<String, TransferRecord> deserialize(String json) {
        Map<String, TransferRecord> records = new LinkedHashMap<>();
        if (json == null || json.trim().isEmpty()) {
            return records;
        }
        try {
            JSONObject root = new JSONObject(json.trim());
            JSONObject items = root.optJSONObject(KEY_RECORDS);
            if (items == null) {
                // 无版本号的旧容错：整个对象就是记录表
                items = root;
            }
            java.util.Iterator<String> keys = items.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject value = items.optJSONObject(key);
                if (value != null) {
                    records.put(key, TransferRecord.fromJson(value));
                }
            }
        } catch (Exception ignored) {
            // 损坏时返回空表
        }
        return records;
    }
}
