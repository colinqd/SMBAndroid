package org.smbclient.app.smb;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 诊断结果格式化单测：不再把原始 JSON 直接丢给用户。 */
public class DiagnosticsFormatterTest {

    private static final String SAMPLE = "{\n"
            + "  \"local_info\": {\"hostname\": \"PKT110\", \"local_ip\": \"192.168.110.5\","
            + " \"network_prefix\": \"192.168.110\", \"subnet\": \"192.168.110.0/24\"},\n"
            + "  \"subnet_check\": {\"cross_subnet\": true, \"message\": \"跨网段连接\","
            + " \"local_subnet\": \"192.168.110.0/24\", \"target_subnet\": \"192.168.1.0/24\","
            + " \"suggestion\": \"请确保路由器已配置跨网段路由\"},\n"
            + "  \"host_reachable\": {\"reachable\": false, \"message\": \"主机不可达或端口被阻止\"},\n"
            + "  \"port_check\": {\"open\": false, \"message\": \"端口 445 关闭或被阻止\"},\n"
            + "  \"recommendations\": [\"跨网段连接失败，请检查:\", \"1. 路由器是否配置了跨网段路由\"]\n"
            + "}";

    @Test
    public void rendersReadableLines() {
        String text = DiagnosticsFormatter.format(SAMPLE, "192.168.1.10:445");
        assertTrue(text.contains("目标地址：192.168.1.10:445"));
        assertTrue(text.contains("本机地址：192.168.110.5（PKT110）"));
        assertTrue(text.contains("本机网段：192.168.110.0/24"));
        assertTrue(text.contains("网段判断：跨网段连接"));
        assertTrue(text.contains("本机 192.168.110.0/24 → 目标 192.168.1.0/24"));
        assertTrue(text.contains("主机状态：主机不可达或端口被阻止"));
        assertTrue(text.contains("端口状态：端口 445 关闭或被阻止"));
        assertTrue(text.contains("建议："));
        assertTrue(text.contains("· 1. 路由器是否配置了跨网段路由"));
    }

    @Test
    public void neverLeaksRawJsonBraces() {
        String text = DiagnosticsFormatter.format(SAMPLE, "1.2.3.4:445");
        assertFalse(text.contains("{"));
        assertFalse(text.contains("\"local_info\""));
    }

    @Test
    public void withoutTargetOmitsTargetLine() {
        String text = DiagnosticsFormatter.format(SAMPLE);
        assertFalse(text.contains("目标地址"));
        assertTrue(text.contains("网段判断：跨网段连接"));
    }

    @Test
    public void emptyInputHasFriendlyMessage() {
        assertTrue(DiagnosticsFormatter.format(null).contains("为空"));
        assertTrue(DiagnosticsFormatter.format("   ").contains("为空"));
    }

    @Test
    public void invalidJsonFallsBackToRawText() {
        String text = DiagnosticsFormatter.format("not a json", null);
        assertTrue(text.contains("not a json"));
    }

    @Test
    public void localInfoErrorIsReported() {
        String json = "{\"local_info\": {\"error\": \"no ip\"},"
                + " \"port_check\": {\"open\": true, \"message\": \"端口 445 开放\"}}";
        String text = DiagnosticsFormatter.format(json, "1.2.3.4:445");
        assertTrue(text.contains("本机网络：获取失败（no ip）"));
        assertTrue(text.contains("端口状态：端口 445 开放"));
    }

    @Test
    public void passingCaseShowsRecommendation() {
        String json = "{\"local_info\": {\"local_ip\": \"10.0.0.2\", \"subnet\": \"10.0.0.0/24\"},"
                + " \"subnet_check\": {\"cross_subnet\": false, \"message\": \"同一网段\"},"
                + " \"host_reachable\": {\"reachable\": true, \"message\": \"主机可达\"},"
                + " \"port_check\": {\"open\": true, \"message\": \"端口 445 开放\"},"
                + " \"recommendations\": [\"网络检测通过，可以尝试连接\"]}";
        String text = DiagnosticsFormatter.format(json, "10.0.0.9:445");
        assertTrue(text.contains("网段判断：同一网段"));
        assertTrue(text.contains("建议："));
        assertTrue(text.contains("· 网络检测通过，可以尝试连接"));
    }

    @Test
    public void hostnameTargetSkipsSubnetComparison() {
        String json = "{\"local_info\": {\"local_ip\": \"192.168.110.217\", \"subnet\": \"192.168.110.0/24\"},"
                + " \"subnet_check\": {\"cross_subnet\": false, \"message\": \"IP地址格式无效\"},"
                + " \"port_check\": {\"open\": true, \"message\": \"端口 51445 开放\"}}";
        String text = DiagnosticsFormatter.format(json, "www.example.com:51445");
        assertTrue(text.contains("网段判断：目标为域名，暂不做网段比较"));
        assertFalse(text.contains("IP地址格式无效"));
    }

    @Test
    public void localhostHostnameIsHidden() {
        String json = "{\"local_info\": {\"local_ip\": \"192.168.110.217\", \"hostname\": \"localhost\"}}";
        String text = DiagnosticsFormatter.format(json, "192.168.110.9:445");
        assertTrue(text.contains("本机地址：192.168.110.217"));
        assertFalse(text.contains("localhost"));
    }

    @Test
    public void ipTargetKeepsSubnetComparison() {
        String json = "{\"subnet_check\": {\"cross_subnet\": false, \"message\": \"同一网段\"}}";
        String text = DiagnosticsFormatter.format(json, "192.168.110.9:445");
        assertTrue(text.contains("网段判断：同一网段"));
        assertFalse(text.contains("目标为域名"));
    }
}
