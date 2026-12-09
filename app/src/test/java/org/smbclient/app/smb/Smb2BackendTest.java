package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.hierynomus.mserref.NtStatus;

import org.junit.Test;

/** SMB2 后端中不依赖 Android 的纯函数单测。 */
public class Smb2BackendTest {

    @Test
    public void convertsWindowsFileTimeToEpochMillis() {
        // 2020-01-01T00:00:00Z
        assertEquals(1577836800000L, Smb2Backend.windowsTimeToEpochMillis(132223104000000000L));
    }

    @Test
    public void convertsUnixEpoch() {
        assertEquals(0L, Smb2Backend.windowsTimeToEpochMillis(116444736000000000L));
    }

    @Test
    public void nonPositiveInputYieldsZero() {
        assertEquals(0L, Smb2Backend.windowsTimeToEpochMillis(0L));
        assertEquals(0L, Smb2Backend.windowsTimeToEpochMillis(-1L));
    }

    @Test
    public void mapsCommonStatusesToChinese() {
        assertEquals("用户名或密码错误", Smb2Backend.statusText(NtStatus.STATUS_LOGON_FAILURE));
        assertEquals("共享不存在或不可访问", Smb2Backend.statusText(NtStatus.STATUS_BAD_NETWORK_NAME));
        assertEquals("文件或路径不存在", Smb2Backend.statusText(NtStatus.STATUS_OBJECT_NAME_NOT_FOUND));
        assertEquals("服务器磁盘空间不足", Smb2Backend.statusText(NtStatus.STATUS_DISK_FULL));
        assertEquals("连接已断开，请重新连接", Smb2Backend.statusText(NtStatus.STATUS_CONNECTION_DISCONNECTED));
    }

    @Test
    public void unknownOrNullStatusYieldsNull() {
        assertNull(Smb2Backend.statusText(null));
        assertNull(Smb2Backend.statusText(NtStatus.STATUS_SUCCESS));
    }

    // ------------------------------------------------------------------
    // 多项目剪贴板（不依赖网络连接）
    // ------------------------------------------------------------------

    @Test
    public void copyToClipboardAppendsItemsOfSameOperation() {
        Smb2Backend backend = new Smb2Backend();
        backend.copyToClipboard("a.txt", false);
        backend.copyToClipboard("b.txt", true);

        org.json.JSONObject info = backend.clipboard().data();
        assertEquals("copy", info.optString("operation"));
        assertEquals(2, info.optJSONArray("items").length());
        assertEquals("a.txt", info.optJSONArray("items").optJSONObject(0).optString("filename"));
        assertEquals("/b.txt", info.optJSONArray("items").optJSONObject(1).optString("path"));
    }

    @Test
    public void copyToClipboardDeduplicatesSameName() {
        Smb2Backend backend = new Smb2Backend();
        backend.copyToClipboard("a.txt", false);
        backend.copyToClipboard("a.txt", false);
        assertEquals(1, backend.clipboard().data().optJSONArray("items").length());
    }

    @Test
    public void cutToClipboardRebuildsClipboardWithNewOperation() {
        Smb2Backend backend = new Smb2Backend();
        backend.copyToClipboard("a.txt", false);
        backend.cutToClipboard("b.txt", true);

        org.json.JSONObject info = backend.clipboard().data();
        assertEquals("cut", info.optString("operation"));
        assertEquals(1, info.optJSONArray("items").length());
        assertEquals("b.txt", info.optJSONArray("items").optJSONObject(0).optString("filename"));
    }

    @Test
    public void pasteWithoutShareReportsErrorAndKeepsClipboard() {
        Smb2Backend backend = new Smb2Backend();
        backend.copyToClipboard("a.txt", false);
        org.smbclient.app.smb.Result<String> result = backend.paste();
        assertNull(result.data());
        assertEquals(1, backend.clipboard().data().optJSONArray("items").length());
    }

    @Test
    public void pasteEmptyClipboardReportsEmpty() {
        Smb2Backend backend = new Smb2Backend();
        assertNull(backend.paste().data());
    }

    @Test
    public void clearClipboardEmptiesItems() {
        Smb2Backend backend = new Smb2Backend();
        backend.copyToClipboard("a.txt", false);
        backend.clearClipboard();
        assertEquals(0, backend.clipboard().data().length());
    }
}
