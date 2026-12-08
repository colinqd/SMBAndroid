package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/** 断点续传记录存储单测：JSON 化后不得再因字段变动整体失效。 */
public class TransferRecordStoreTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private TransferRecord sample() {
        TransferRecord record = new TransferRecord();
        record.remotePath = "/dir/a.bin";
        record.localPath = "/tmp/a.bin";
        record.treeUriString = "content://tree/1";
        record.transferredBytes = 1024;
        record.totalBytes = 4096;
        record.download = true;
        record.useSaf = true;
        return record;
    }

    @Test
    public void serializeDeserializeRoundTrip() {
        Map<String, TransferRecord> input = new LinkedHashMap<>();
        input.put("1.2.3.4_pub_/dir/a.bin", sample());

        Map<String, TransferRecord> restored =
                TransferRecordStore.deserialize(TransferRecordStore.serialize(input));

        assertEquals(1, restored.size());
        TransferRecord record = restored.get("1.2.3.4_pub_/dir/a.bin");
        assertNotNull(record);
        assertEquals("/dir/a.bin", record.remotePath);
        assertEquals("/tmp/a.bin", record.localPath);
        assertEquals("content://tree/1", record.treeUriString);
        assertEquals(1024, record.transferredBytes);
        assertEquals(4096, record.totalBytes);
        assertTrue(record.download);
        assertTrue(record.useSaf);
    }

    @Test
    public void serializedFormCarriesVersion() {
        String json = TransferRecordStore.serialize(new LinkedHashMap<>());
        assertTrue(json.contains("\"version\":" + TransferRecordStore.VERSION));
        assertTrue(json.contains("\"records\""));
    }

    @Test
    public void missingFieldsFallBackToDefaults() {
        Map<String, TransferRecord> restored = TransferRecordStore.deserialize(
                "{\"version\":2,\"records\":{\"k\":{\"transferred_bytes\":7}}}");
        TransferRecord record = restored.get("k");
        assertNotNull(record);
        assertEquals(7, record.transferredBytes);
        assertEquals(0, record.totalBytes);
        assertEquals("", record.remotePath);
        assertTrue(record.download);
        assertFalse(record.useSaf);
    }

    @Test
    public void toleratesPayloadWithoutWrapper() {
        Map<String, TransferRecord> restored = TransferRecordStore.deserialize(
                "{\"k\":{\"local_path\":\"/tmp/x\"}}");
        assertEquals("/tmp/x", restored.get("k").localPath);
    }

    @Test
    public void corruptedJsonYieldsEmptyMap() {
        assertTrue(TransferRecordStore.deserialize("{not json").isEmpty());
        assertTrue(TransferRecordStore.deserialize("").isEmpty());
        assertTrue(TransferRecordStore.deserialize(null).isEmpty());
    }

    @Test
    public void saveAndLoadOnDisk() throws Exception {
        File file = new File(folder.getRoot(), "transfer_records.json");
        TransferRecordStore store = new TransferRecordStore(file);

        Map<String, TransferRecord> input = new LinkedHashMap<>();
        input.put("key", sample());
        assertTrue(store.save(input));
        assertTrue(file.exists());

        Map<String, TransferRecord> restored = store.load();
        assertEquals(1, restored.size());
        assertEquals(1024, restored.get("key").transferredBytes);
    }

    @Test
    public void loadMissingFileReturnsEmpty() {
        TransferRecordStore store = new TransferRecordStore(
                new File(folder.getRoot(), "absent.json"));
        assertTrue(store.load().isEmpty());
    }

    @Test
    public void loadCorruptedFileDoesNotThrow() throws Exception {
        File file = new File(folder.getRoot(), "broken.json");
        Files.write(file.toPath(), "{{{garbage".getBytes(StandardCharsets.UTF_8));
        assertTrue(new TransferRecordStore(file).load().isEmpty());
    }
}
