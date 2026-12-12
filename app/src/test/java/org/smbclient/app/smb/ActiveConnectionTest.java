package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 重连参数快照：一键重连的参数来源。 */
public class ActiveConnectionTest {

    @Test
    public void ofTrimsAndDefaultsProtocol() {
        ActiveConnection c = ActiveConnection.of(" 192.168.110.7 ", "4450", " test ", "123456", " smbtest ", null);
        assertEquals("192.168.110.7", c.ip());
        assertEquals("4450", c.port());
        assertEquals("test", c.user());
        assertEquals("123456", c.password());
        assertEquals("smbtest", c.share());
        assertEquals(SmbProtocol.AUTO, c.protocol());
    }

    @Test
    public void nullFieldsBecomeEmpty() {
        ActiveConnection c = ActiveConnection.of(null, null, null, null, null, null);
        assertEquals("", c.ip());
        assertEquals("", c.share());
        assertEquals(SmbProtocol.AUTO, c.protocol());
    }

    @Test
    public void withShareReturnsNewInstance() {
        ActiveConnection c = ActiveConnection.of("10.0.0.1", "445", "u", "p", "share1", SmbProtocol.SMB2);
        ActiveConnection updated = c.withShare("share2");
        assertEquals("share2", updated.share());
        assertEquals("share1", c.share());
        assertEquals(c.ip(), updated.ip());
        assertEquals(c.user(), updated.user());
        assertEquals(c.password(), updated.password());
        assertEquals(c.protocol(), updated.protocol());
    }

    @Test
    public void withShareTrims() {
        ActiveConnection c = ActiveConnection.of("10.0.0.1", "445", "u", "p", "share1", SmbProtocol.AUTO);
        assertEquals("share2", c.withShare(" share2 ").share());
    }

    @Test
    public void reconnectableRequiresIpAndUser() {
        assertTrue(ActiveConnection.of("10.0.0.1", "445", "u", "p", "", "").reconnectable());
        assertFalse(ActiveConnection.of("", "445", "u", "p", "", "").reconnectable());
        assertFalse(ActiveConnection.of("10.0.0.1", "445", "", "p", "", "").reconnectable());
    }

    @Test
    public void equalityIsValueBased() {
        ActiveConnection a = ActiveConnection.of("h", "445", "u", "p", "s", SmbProtocol.SMB2);
        ActiveConnection b = ActiveConnection.of("h", "445", "u", "p", "s", SmbProtocol.SMB2);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertFalse(a.equals(ActiveConnection.of("h", "445", "u", "p", "other", SmbProtocol.SMB2)));
    }
}
