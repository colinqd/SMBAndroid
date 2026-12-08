package org.smbclient.app.smb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 响应解析器单测：覆盖旧格式、新格式、损坏响应三条路径。 */
public class ResponseParserTest {

    @Test
    public void parsesLegacyArrayOk() {
        Result<String> r = ResponseParser.parseArray("[true,\"连接成功\"]");
        assertTrue(r.isOk());
        assertEquals("连接成功", r.message());
        assertEquals("", r.data());
    }

    @Test
    public void parsesLegacyArrayWithData() {
        Result<String> r = ResponseParser.parseArray("[true,\"下载成功\",\"/tmp/a.txt\"]");
        assertTrue(r.isOk());
        assertEquals("/tmp/a.txt", r.data());
    }

    @Test
    public void parsesLegacyArrayFailure() {
        Result<String> r = ResponseParser.parseArray("[false,\"密码错误\"]");
        assertTrue(r.isError());
        assertEquals("密码错误", r.message());
    }

    @Test
    public void parsesUnifiedObjectOk() throws Exception {
        Result<String> r = ResponseParser.parseObject(
                new org.json.JSONObject("{\"ok\":true,\"msg\":\"完成\",\"data\":{\"k\":1}}"));
        assertTrue(r.isOk());
        assertEquals("完成", r.message());
        assertTrue(r.data().contains("k"));
    }

    @Test
    public void parsesUnifiedObjectFailure() throws Exception {
        Result<String> r = ResponseParser.parseObject(
                new org.json.JSONObject("{\"ok\":false,\"msg\":\"目标已存在\"}"));
        assertTrue(r.isError());
        assertEquals("目标已存在", r.message());
    }

    @Test
    public void supportsSuccessMessageAliases() throws Exception {
        Result<String> r = ResponseParser.parseObject(
                new org.json.JSONObject("{\"success\":true,\"message\":\"ok\"}"));
        assertTrue(r.isOk());
        assertEquals("ok", r.message());
    }

    @Test
    public void dispatchesByFirstCharacter() {
        assertTrue(ResponseParser.parse(" [true,\"x\"] ").isOk());
        assertTrue(ResponseParser.parse("{\"ok\":true}").isOk());
    }

    @Test
    public void handlesNullAndEmptyWithoutThrowing() {
        assertTrue(ResponseParser.parse(null).isError());
        assertTrue(ResponseParser.parse("   ").isError());
        assertTrue(ResponseParser.parseArray(null).isError());
    }

    @Test
    public void handlesMalformedJsonWithoutThrowing() {
        assertTrue(ResponseParser.parse("{not json").isError());
        assertTrue(ResponseParser.parse("[oops").isError());
        assertTrue(ResponseParser.parse("plain text").isError());
    }

    @Test
    public void emptyArrayIsError() {
        assertTrue(ResponseParser.parseArray("[]").isError());
    }

    @Test
    public void errorMessageNeverEmpty() {
        Result<String> r = ResponseParser.parseArray("[false,\"\"]");
        assertTrue(r.isError());
        assertFalse(r.message().isEmpty());
    }
}
