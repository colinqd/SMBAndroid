package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 传输结果解析单测：重点是“取消”与“失败”不能被混为一谈。 */
public class TransferOutcomeTest {

    @Test
    public void parsesSuccess() {
        TransferOutcome out = TransferOutcome.fromJson(
                "{\"success\":true,\"cancelled\":false,\"message\":\"下载成功\","
                        + "\"total_bytes\":100,\"transferred_bytes\":100}");
        assertTrue(out.success);
        assertFalse(out.cancelled);
        assertEquals(100, out.totalBytes);
        assertEquals(100, out.percent());
    }

    @Test
    public void cancelledIsNotSuccess() {
        TransferOutcome out = TransferOutcome.fromJson(
                "{\"success\":false,\"cancelled\":true,\"message\":\"下载已取消\","
                        + "\"total_bytes\":1000,\"transferred_bytes\":250}");
        assertFalse(out.success);
        assertTrue(out.cancelled);
        assertEquals(25, out.percent());
    }

    @Test
    public void percentIsZeroWhenTotalUnknown() {
        TransferOutcome out = TransferOutcome.fromJson("{\"success\":false,\"total_bytes\":0}");
        assertEquals(0, out.percent());
    }

    @Test
    public void percentIsClamped() {
        TransferOutcome over = new TransferOutcome(true, false, "", 100, 200);
        assertEquals(100, over.percent());
        TransferOutcome negative = new TransferOutcome(true, false, "", 100, -5);
        assertEquals(0, negative.percent());
    }

    @Test
    public void malformedPayloadBecomesFailure() {
        TransferOutcome out = TransferOutcome.fromJson("{oops");
        assertFalse(out.success);
        assertFalse(out.cancelled);
        assertFalse(out.message.isEmpty());
    }

    @Test
    public void nullPayloadIsHandled() {
        TransferOutcome out = TransferOutcome.fromJson(null);
        assertFalse(out.success);
        assertFalse(out.message.isEmpty());
    }
}
