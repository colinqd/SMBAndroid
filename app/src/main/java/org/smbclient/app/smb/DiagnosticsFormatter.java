package org.smbclient.app.smb;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 把 network_diagnostics.full_diagnostics() 返回的 JSON 渲染成人能读的文本。
 *
 * 之前直接把原始 JSON 丢给 AlertDialog，用户看到的是带缩进、带引号、带英文
 * 键名的一大块内容，既看不懂也容易被截断。这里把每项拆成一行「标签：值」的形式，
 * 并把 recommendations 列表渲染成逐行条目。
 *
 * 纯函数，不依赖 Android，可以直接在 JVM 单测里验证。
 */
public final class DiagnosticsFormatter {

    private DiagnosticsFormatter() {
    }

    public static String format(String rawJson) {
        return format(rawJson, null);
    }

    /**
     * @param target 形如 "192.168.1.10:445" 的目标地址，为空时不输出该行
     */
    public static String format(String rawJson, String target) {
        if (rawJson == null || rawJson.trim().isEmpty()) {
            return "诊断结果为空";
        }

        JSONObject root;
        try {
            root = new JSONObject(rawJson);
        } catch (Exception e) {
            // 拿不到结构化数据时，至少把原始文本原样交给用户
            return rawJson.trim();
        }

        List<String> lines = new ArrayList<>();
        if (target != null && !target.trim().isEmpty()) {
            lines.add("目标地址：" + target.trim());
        }

        JSONObject local = root.optJSONObject("local_info");
        if (local != null) {
            String ip = local.optString("local_ip", "");
            String hostname = local.optString("hostname", "");
            String subnet = local.optString("subnet", "");
            String error = local.optString("error", "");
            if (!error.isEmpty()) {
                lines.add("本机网络：获取失败（" + error + "）");
            } else {
                StringBuilder sb = new StringBuilder("本机地址：");
                sb.append(ip.isEmpty() ? "未知" : ip);
                if (!hostname.isEmpty() && !"localhost".equalsIgnoreCase(hostname)) {
                    sb.append("（").append(hostname).append("）");
                }
                lines.add(sb.toString());
                if (!subnet.isEmpty()) {
                    lines.add("本机网段：" + subnet);
                }
            }
        }

        JSONObject subnetCheck = root.optJSONObject("subnet_check");
        boolean targetIsHostname = target != null && !target.trim().isEmpty() && !isIpv4(hostOf(target.trim()));
        if (subnetCheck != null && targetIsHostname) {
            // 目标是域名时，Python 侧会把 IP 解析失败当成「格式无效」，对用户没有意义
            lines.add("网段判断：目标为域名，暂不做网段比较");
        } else if (subnetCheck != null) {
            String message = subnetCheck.optString("message", "");
            if (!message.isEmpty()) {
                lines.add("网段判断：" + message);
            }
            String localSubnet = subnetCheck.optString("local_subnet", "");
            String targetSubnet = subnetCheck.optString("target_subnet", "");
            if (!localSubnet.isEmpty() && !targetSubnet.isEmpty()) {
                lines.add("　本机 " + localSubnet + " → 目标 " + targetSubnet);
            }
            String suggestion = subnetCheck.optString("suggestion", "");
            if (!suggestion.isEmpty()) {
                lines.add("　" + suggestion);
            }
        }

        JSONObject host = root.optJSONObject("host_reachable");
        if (host != null) {
            lines.add("主机状态：" + host.optString("message", "未知"));
        }

        JSONObject port = root.optJSONObject("port_check");
        if (port != null) {
            lines.add("端口状态：" + port.optString("message", "未知"));
        }

        JSONArray recommendations = root.optJSONArray("recommendations");
        if (recommendations != null && recommendations.length() > 0) {
            boolean headerAdded = false;
            for (int i = 0; i < recommendations.length(); i++) {
                String item = recommendations.optString(i, "");
                if (item.isEmpty()) {
                    continue;
                }
                if (!headerAdded) {
                    lines.add("");
                    lines.add("建议：");
                    headerAdded = true;
                }
                // 首行本身就是标题（以「请检查」结尾），不额外加符号
                if (item.endsWith("：") || item.endsWith(":")) {
                    lines.add(item);
                } else {
                    lines.add("· " + item);
                }
            }
        }

        if (lines.isEmpty()) {
            return rawJson.trim();
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                out.append('\n');
            }
            out.append(lines.get(i));
        }
        return out.toString();
    }

    private static String hostOf(String target) {
        int idx = target.lastIndexOf(':');
        return idx > 0 ? target.substring(0, idx) : target;
    }

    private static boolean isIpv4(String host) {
        if (host.isEmpty()) {
            return false;
        }
        String[] parts = host.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) {
                return false;
            }
            for (int i = 0; i < part.length(); i++) {
                if (!Character.isDigit(part.charAt(i))) {
                    return false;
                }
            }
            if (Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }
}
