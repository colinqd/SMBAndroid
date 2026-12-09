package org.smbclient.app.smb;

import org.json.JSONObject;

import java.util.List;

/**
 * SMB 后端统一契约。
 *
 * 上层（{@link SmbRepository}）只关心 Result / FileEntry / TransferOutcome，
 * 不关心底层是 pysmb（SMB1）还是 smbj（SMB2/3）。
 */
public interface SmbBackend {

    Result<String> connect(String host, int port, String user, String password, String share);

    Result<List<String>> listShares();

    /**
     * 后端是否支持自动枚举共享。
     *
     * SMB2/3 协议本身没有共享枚举能力（需要 srvsvc RPC），
     * UI 据此改为让用户手动输入共享名。
     */
    default boolean supportsShareList() {
        return true;
    }

    Result<String> setShare(String share);

    Result<List<FileEntry>> listDirectory(String path);

    Result<String> navigateUp();

    Result<String> createDirectory(String name);

    Result<String> rename(String oldName, String newName);

    Result<String> remove(String name, boolean directory);

    Result<String> copyToClipboard(String name, boolean directory);

    Result<String> cutToClipboard(String name, boolean directory);

    Result<String> paste();

    Result<JSONObject> clipboard();

    Result<String> clearClipboard();

    Result<TransferOutcome> upload(String name, String localPath);

    Result<TransferOutcome> downloadResume(String name, String localPath, long startOffset);

    boolean cancelTransfer();

    Result<JSONObject> transferState();

    void disconnect();

    String currentServerIp();

    String currentShare();

    /** 当前后端的人类可读名称，用于连接成功提示。 */
    String describe();
}
