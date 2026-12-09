package org.smbclient.app.smb;

import com.chaquo.python.PyObject;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** SMB1 后端：继续使用 pysmb（connection.py / file_browser.py）。 */
public final class PythonSmbBackend implements SmbBackend {

    private final PyObject connectionManager;
    private final PyObject fileBrowser;

    public PythonSmbBackend(PyObject connectionManager, PyObject fileBrowser) {
        this.connectionManager = connectionManager;
        this.fileBrowser = fileBrowser;
    }

    @Override
    public Result<String> connect(String host, int port, String user, String password, String share) {
        return ResponseParser.parse(connectionManager
                .callAttr("connect", host, String.valueOf(port), user, password, share)
                .toString());
    }

    @Override
    public Result<List<String>> listShares() {
        String json = connectionManager.callAttr("get_available_shares_json").toString();
        List<String> shares = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                String name = arr.optString(i, "");
                if (!name.isEmpty()) {
                    shares.add(name);
                }
            }
        } catch (Exception e) {
            return Result.err("共享列表解析失败: " + e.getMessage());
        }
        return Result.ok(shares);
    }

    @Override
    public Result<String> setShare(String share) {
        // Python 侧用返回值表示共享是否存在，避免无效共享名也进入浏览页
        boolean ok = connectionManager.callAttr("set_current_share", share).toBoolean();
        if (!ok) {
            return Result.err("共享 \"" + share + "\" 不存在或无法访问");
        }
        return Result.ok(share);
    }

    @Override
    public Result<List<FileEntry>> listDirectory(String path) {
        fileBrowser.callAttr("load_path", path);
        if (!fileBrowser.callAttr("is_last_load_ok").toBoolean()) {
            return Result.err("列出目录失败: 目录不存在或服务器返回错误");
        }
        String json = fileBrowser.callAttr("get_current_files_json").toString();
        return Result.ok(FileEntry.listFromJson(json));
    }

    @Override
    public Result<String> navigateUp() {
        fileBrowser.callAttr("navigate_up");
        if (!fileBrowser.callAttr("is_last_load_ok").toBoolean()) {
            return Result.err("返回上级失败: 目录不存在或服务器返回错误");
        }
        return Result.ok(fileBrowser.callAttr("get_current_path").toString());
    }

    @Override
    public Result<String> createDirectory(String name) {
        return ResponseParser.parse(fileBrowser.callAttr("create_directory", name).toString());
    }

    @Override
    public Result<String> rename(String oldName, String newName) {
        return ResponseParser.parse(fileBrowser.callAttr("rename_item", oldName, newName).toString());
    }

    @Override
    public Result<String> remove(String name, boolean directory) {
        return ResponseParser.parse(
                fileBrowser.callAttr("delete_item", name, Boolean.valueOf(directory)).toString());
    }

    @Override
    public Result<String> copyToClipboard(String name, boolean directory) {
        return ResponseParser.parse(
                fileBrowser.callAttr("copy_to_clipboard", name, Boolean.valueOf(directory)).toString());
    }

    @Override
    public Result<String> cutToClipboard(String name, boolean directory) {
        return ResponseParser.parse(
                fileBrowser.callAttr("cut_to_clipboard", name, Boolean.valueOf(directory)).toString());
    }

    @Override
    public Result<String> paste() {
        return ResponseParser.parse(fileBrowser.callAttr("paste_from_clipboard").toString());
    }

    @Override
    public Result<JSONObject> clipboard() {
        String json = fileBrowser.callAttr("get_clipboard_info").toString();
        try {
            JSONObject obj = json == null || json.trim().isEmpty() ? new JSONObject() : new JSONObject(json);
            return Result.ok(obj);
        } catch (Exception e) {
            return Result.err("剪贴板解析失败: " + e.getMessage());
        }
    }

    @Override
    public Result<String> clearClipboard() {
        fileBrowser.callAttr("clear_clipboard");
        return Result.ok("已清空");
    }

    @Override
    public Result<TransferOutcome> upload(String name, String localPath) {
        return Result.ok(TransferOutcome.fromJson(
                fileBrowser.callAttr("upload_file", name, localPath).toString()));
    }

    @Override
    public Result<TransferOutcome> downloadResume(String name, String localPath, long startOffset) {
        return Result.ok(TransferOutcome.fromJson(
                fileBrowser.callAttr("download_file_resume", name, localPath,
                        Integer.valueOf((int) Math.max(0, startOffset))).toString()));
    }

    @Override
    public boolean cancelTransfer() {
        return connectionManager.callAttr("cancel_transfer").toBoolean();
    }

    @Override
    public Result<JSONObject> transferState() {
        String json = connectionManager.callAttr("get_transfer_state_json").toString();
        try {
            return Result.ok(new JSONObject(json));
        } catch (Exception e) {
            return Result.err("传输状态解析失败: " + e.getMessage());
        }
    }

    @Override
    public void disconnect() {
        try {
            connectionManager.callAttr("disconnect");
            fileBrowser.callAttr("clear_clipboard");
        } catch (Exception ignored) {
            // 断开失败不应阻断后续操作
        }
    }

    @Override
    public String currentServerIp() {
        try {
            return connectionManager.callAttr("get_current_server_ip").toString();
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public String currentShare() {
        try {
            return connectionManager.callAttr("get_current_share").toString();
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public String describe() {
        return "SMB1";
    }
}
