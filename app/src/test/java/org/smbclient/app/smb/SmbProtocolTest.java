package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 协议选择与回退策略单测。 */
public class SmbProtocolTest {

    @Test
    public void labelsMatchValueAt() {
        assertEquals(SmbProtocol.LABELS.length, 3);
        assertEquals(SmbProtocol.AUTO, SmbProtocol.valueAt(0));
        assertEquals(SmbProtocol.SMB2, SmbProtocol.valueAt(1));
        assertEquals(SmbProtocol.SMB1, SmbProtocol.valueAt(2));
    }

    @Test
    public void outOfRangePositionFallsBackToAuto() {
        assertEquals(SmbProtocol.AUTO, SmbProtocol.valueAt(-1));
        assertEquals(SmbProtocol.AUTO, SmbProtocol.valueAt(99));
    }

    @Test
    public void positionOfMapsBack() {
        assertEquals(0, SmbProtocol.positionOf(SmbProtocol.AUTO));
        assertEquals(1, SmbProtocol.positionOf(SmbProtocol.SMB2));
        assertEquals(2, SmbProtocol.positionOf(SmbProtocol.SMB1));
    }

    @Test
    public void unknownProtocolMapsToAutoPosition() {
        assertEquals(0, SmbProtocol.positionOf(null));
        assertEquals(0, SmbProtocol.positionOf("SMB9"));
    }

    @Test
    public void autoAndSmb2PreferSmb2() {
        assertTrue(SmbProtocol.preferSmb2(SmbProtocol.AUTO));
        assertTrue(SmbProtocol.preferSmb2(SmbProtocol.SMB2));
        assertFalse(SmbProtocol.preferSmb2(SmbProtocol.SMB1));
    }

    @Test
    public void onlyAutoAllowsFallback() {
        assertTrue(SmbProtocol.allowSmb1Fallback(SmbProtocol.AUTO));
        assertFalse(SmbProtocol.allowSmb1Fallback(SmbProtocol.SMB2));
        assertFalse(SmbProtocol.allowSmb1Fallback(SmbProtocol.SMB1));
    }

    @Test
    public void onlyExplicitSmb1ForcesSmb1() {
        assertTrue(SmbProtocol.forceSmb1(SmbProtocol.SMB1));
        assertFalse(SmbProtocol.forceSmb1(SmbProtocol.AUTO));
        assertFalse(SmbProtocol.forceSmb1(SmbProtocol.SMB2));
    }
}
