package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

/** 保存的连接配置单测。 */
public class ConnectionInfoTest {

    @Test
    public void defaultsPortTo445() throws Exception {
        ConnectionInfo info = ConnectionInfo.fromJson("nas", new JSONObject("{\"server_ip\":\"1.2.3.4\"}"));
        assertEquals("445", info.port);
        assertEquals("1.2.3.4", info.serverIp);
        assertEquals("nas", info.name);
    }

    @Test
    public void parsesAllFields() throws Exception {
        ConnectionInfo info = ConnectionInfo.fromJson("nas", new JSONObject("{"
                + "\"server_ip\":\"192.168.1.10\",\"port\":\"1445\",\"username\":\"u\","
                + "\"password\":\"p\",\"share_name\":\"pub\"}"));
        assertEquals("192.168.1.10", info.serverIp);
        assertEquals("1445", info.port);
        assertEquals("u", info.username);
        assertEquals("p", info.password);
        assertEquals("pub", info.shareName);
    }

    @Test
    public void nullJsonDegradesGracefully() {
        ConnectionInfo info = ConnectionInfo.fromJson(null, null);
        assertEquals("", info.name);
        assertEquals("445", info.port);
        assertEquals("", info.serverIp);
    }

    @Test
    public void toJsonRoundTrips() {
        ConnectionInfo original = new ConnectionInfo("nas", "1.2.3.4", "445", "u", "p", "pub");
        ConnectionInfo restored = ConnectionInfo.fromJson("nas", original.toJson());
        assertEquals(original.serverIp, restored.serverIp);
        assertEquals(original.port, restored.port);
        assertEquals(original.username, restored.username);
        assertEquals(original.password, restored.password);
        assertEquals(original.shareName, restored.shareName);
    }

    @Test
    public void emptyPortFallsBackTo445() {
        ConnectionInfo info = new ConnectionInfo("n", "ip", "", "u", "p", "s");
        assertEquals("445", info.port);
    }

    @Test
    public void decryptFailureFlagIsReadFromJson() throws Exception {
        ConnectionInfo info = ConnectionInfo.fromJson("nas", new JSONObject("{"
                + "\"server_ip\":\"1.2.3.4\",\"password\":\"enc:v1:AAAA\","
                + "\"password_decrypt_failed\":true}"));
        assertTrue(info.passwordDecryptFailed);
    }

    @Test
    public void decryptFailureYieldsEmptyUsablePassword() throws Exception {
        ConnectionInfo info = ConnectionInfo.fromJson("nas", new JSONObject("{"
                + "\"server_ip\":\"1.2.3.4\",\"password\":\"enc:v1:AAAA\","
                + "\"password_decrypt_failed\":true}"));
        // 绝不能把密文回填到密码框
        assertEquals("", info.usablePassword());
    }

    @Test
    public void normalConnectionKeepsPassword() throws Exception {
        ConnectionInfo info = ConnectionInfo.fromJson("nas", new JSONObject("{"
                + "\"server_ip\":\"1.2.3.4\",\"password\":\"secret\"}"));
        assertFalse(info.passwordDecryptFailed);
        assertEquals("secret", info.usablePassword());
    }

    @Test
    public void legacyJsonWithoutProtocolDefaultsToAuto() throws Exception {
        ConnectionInfo info = ConnectionInfo.fromJson("nas", new JSONObject("{\"server_ip\":\"1.2.3.4\"}"));
        assertEquals(SmbProtocol.AUTO, info.protocol);
    }

    @Test
    public void protocolRoundTripsThroughJson() {
        ConnectionInfo original = new ConnectionInfo("nas", "1.2.3.4", "445", "u", "p", "pub",
                SmbProtocol.SMB2, false);
        ConnectionInfo restored = ConnectionInfo.fromJson("nas", original.toJson());
        assertEquals(SmbProtocol.SMB2, restored.protocol);
    }

    @Test
    public void unknownProtocolFallsBackToAuto() {
        ConnectionInfo info = new ConnectionInfo("nas", "1.2.3.4", "445", "u", "p", "pub",
                "SMB9", false);
        assertEquals(SmbProtocol.AUTO, info.protocol);
    }
}
