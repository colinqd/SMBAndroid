package org.smbclient.app.smb;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 断连错误分类：决定是否向用户弹「重新连接」对话框。 */
public class ConnectionErrorsTest {

    @Test
    public void smbjShareClosedErrorMatches() {
        assertTrue(ConnectionErrors.isLost("列出目录失败: DiskShare has already been closed"));
    }

    @Test
    public void smbjTransportEofErrorMatches() {
        assertTrue(ConnectionErrors.isLost("EOF while reading packet"));
    }

    @Test
    public void connectionResetMatches() {
        assertTrue(ConnectionErrors.isLost("读取失败: Connection reset by peer"));
    }

    @Test
    public void brokenPipeMatches() {
        assertTrue(ConnectionErrors.isLost("Broken pipe"));
    }

    @Test
    public void nullAndEmptyDoNotMatch() {
        assertFalse(ConnectionErrors.isLost(null));
        assertFalse(ConnectionErrors.isLost(""));
    }

    @Test
    public void businessErrorsDoNotMatch() {
        assertFalse(ConnectionErrors.isLost("重命名失败: 文件被占用"));
        assertFalse(ConnectionErrors.isLost("创建目录失败: 已存在同名目录"));
        assertFalse(ConnectionErrors.isLost("删除文件失败: 目录不存在或服务器返回错误"));
        assertFalse(ConnectionErrors.isLost("SMB2/3 连接失败: 账号或密码错误"));
    }

    @Test
    public void matchingIsCaseInsensitive() {
        assertTrue(ConnectionErrors.isLost("DISKSHARE HAS ALREADY BEEN CLOSED"));
        assertTrue(ConnectionErrors.isLost("eof While Reading Packet"));
    }
}
