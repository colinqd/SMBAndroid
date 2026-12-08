package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

/** 文件条目解析单测。 */
public class FileEntryTest {

    private static final String SAMPLE = "["
            + "{\"filename\":\"docs\",\"isDirectory\":true,\"file_size_str\":\"\","
            + "\"last_write_time_str\":\"2026-01-01 10:00\"},"
            + "{\"filename\":\"a.txt\",\"isDirectory\":false,\"file_size_str\":\"1.0 KB\","
            + "\"last_write_time_str\":\"2026-01-02 11:00\"}"
            + "]";

    @Test
    public void parsesEntryList() {
        List<FileEntry> entries = FileEntry.listFromJson(SAMPLE);
        assertEquals(2, entries.size());
        assertEquals("docs", entries.get(0).filename);
        assertTrue(entries.get(0).directory);
        assertEquals("a.txt", entries.get(1).filename);
        assertFalse(entries.get(1).directory);
        assertEquals("1.0 KB", entries.get(1).sizeText);
        assertEquals("2026-01-02 11:00", entries.get(1).timeText);
    }

    @Test
    public void missingFieldsDefaultToEmpty() {
        List<FileEntry> entries = FileEntry.listFromJson("[{\"filename\":\"x\"}]");
        assertEquals(1, entries.size());
        assertEquals("", entries.get(0).sizeText);
        assertEquals("", entries.get(0).timeText);
        assertFalse(entries.get(0).directory);
    }

    @Test
    public void skipsNonObjectItems() {
        List<FileEntry> entries = FileEntry.listFromJson("[\"str\", 1, {\"filename\":\"ok\"}]");
        assertEquals(1, entries.size());
        assertEquals("ok", entries.get(0).filename);
    }

    @Test
    public void invalidPayloadReturnsEmptyList() {
        assertTrue(FileEntry.listFromJson(null).isEmpty());
        assertTrue(FileEntry.listFromJson("").isEmpty());
        assertTrue(FileEntry.listFromJson("not json").isEmpty());
    }

    @Test
    public void nullInputsAreSafe() {
        FileEntry entry = FileEntry.fromJson(null);
        assertEquals("", entry.filename);
        assertFalse(entry.directory);
    }
}
