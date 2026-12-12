package org.smbclient.app.ui;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.GestureDetector;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;

import org.json.JSONObject;
import org.smbclient.app.FileListAdapter;
import org.smbclient.app.MainActivity;
import org.smbclient.app.databinding.FragmentBrowserBinding;
import org.smbclient.app.smb.ConnectionErrors;
import org.smbclient.app.smb.FileEntry;
import org.smbclient.app.smb.MimeTypes;
import org.smbclient.app.smb.Result;
import org.smbclient.app.smb.SmbRepository;
import org.smbclient.app.smb.TransferKeys;
import org.smbclient.app.smb.TransferOutcome;
import org.smbclient.app.smb.TransferRecord;
import org.smbclient.app.smb.TransferRecordStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** 浏览页：目录导航、文件操作、上传与断点续传下载。 */
public class BrowserFragment extends Fragment {

    private static final int SWIPE_THRESHOLD_PX = 100;
    private static final int SWIPE_VELOCITY = 100;

    private FragmentBrowserBinding binding;
    private MainActivity host;
    private FileListAdapter adapter;
    private final List<FileEntry> entries = new ArrayList<>();

    private final Map<String, TransferRecord> records = new ConcurrentHashMap<>();
    private TransferRecordStore recordStore;

    private volatile boolean progressRunning;
    private Thread progressThread;
    private volatile boolean cancelRequested;
    private volatile boolean batchRunning;

    /** 断线重连对话框是否正在显示，防止连续失败时叠加多个对话框。 */
    private boolean reconnectDialogShowing;

    private String pendingDownloadName;
    private String pendingDownloadKey;

    private GestureDetector gestureDetector;

    private final ActivityResultLauncher<String> pickFile = registerForActivityResult(
            new ActivityResultContracts.GetContent(),
            uri -> {
                if (uri != null) {
                    startUpload(uri);
                }
            });

    private final ActivityResultLauncher<Uri> pickDownloadTree = registerForActivityResult(
            new ActivityResultContracts.OpenDocumentTree(),
            uri -> {
                if (uri != null) {
                    onDownloadTreeChosen(uri);
                }
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentBrowserBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        host = (MainActivity) requireActivity();

        adapter = new FileListAdapter(requireContext(), entries);
        binding.lvFiles.setAdapter(adapter);
        binding.lvFiles.setOnItemClickListener((parent, v, position, id) -> onEntryClick(position));
        binding.lvFiles.setOnItemLongClickListener((parent, v, position, id) -> {
            FileEntry entry = adapter.getItem(position);
            if (entry == null) {
                return true;
            }
            if (adapter.isSelectionMode()) {
                toggleSelection(entry);
            } else {
                enterSelectionMode(entry);
            }
            return true;
        });

        binding.btnBack.setOnClickListener(v -> goBack());
        binding.btnForward.setOnClickListener(v -> goForward());
        binding.btnHome.setOnClickListener(v -> goHome());
        binding.btnUp.setOnClickListener(v -> navigateUp());
        binding.btnRefresh.setOnClickListener(v -> loadCurrent());
        binding.btnNewDir.setOnClickListener(v -> showCreateDirectoryDialog());
        binding.btnUpload.setOnClickListener(v -> pickFile.launch("*/*"));
        binding.btnPaste.setOnClickListener(v -> paste());
        binding.btnDisconnect.setOnClickListener(v -> disconnect());
        binding.btnCancelTransfer.setOnClickListener(v -> requestCancel());
        binding.btnSelAll.setOnClickListener(v -> {
            if (adapter.allSelected()) {
                adapter.clearSelection();
            } else {
                adapter.selectAll();
            }
            updateSelectionUi();
        });
        binding.btnSelRename.setOnClickListener(v -> renameSelected());
        binding.btnSelCopy.setOnClickListener(v -> batchClipboard(true));
        binding.btnSelCut.setOnClickListener(v -> batchClipboard(false));
        binding.btnSelDelete.setOnClickListener(v -> confirmDeleteSelected());
        binding.btnSelCancel.setOnClickListener(v -> exitSelection());

        setupGestures(view);

        File storage = new File(requireContext().getFilesDir(), "transfer_records.json");
        recordStore = new TransferRecordStore(storage);
        records.clear();
        records.putAll(recordStore.load());

        loadCurrent();
    }

    // ------------------------------------------------------------------
    // 导航
    // ------------------------------------------------------------------

    private void loadCurrent() {
        if (binding == null) {
            return;
        }
        final String path = host.session().currentPath();
        binding.tvPath.setText(path);
        updateNavButtons();

        SmbRepository repository = host.repository();
        if (repository == null) {
            host.showError("Python 模块未初始化");
            return;
        }

        repository.listDirectory(path).whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null) {
                if (!offerReconnect(error.getMessage(), path, null)) {
                    host.showError("加载目录失败: " + error.getMessage());
                }
                return;
            }
            if (result.isError()) {
                if (!offerReconnect(result.message(), path, null)) {
                    host.showError(result.message());
                }
                return;
            }
            adapter.submit(result.data());
            exitSelection();
            refreshClipboard();
        }));
    }

    private void openPath(String path) {
        openPath(path, true);
    }

    /**
     * 列目录成功后才切换路径与标题；失败时停在原目录，
     * 避免“标题已变、内容还是旧目录”的错乱显示。
     *
     * @param pushHistory true 表示入后退栈（点击目录、上级），false 仅替换当前路径
     */
    private void openPath(String path, boolean pushHistory) {
        final String current = host.session().currentPath();
        if (path.equals(current)) {
            return;
        }
        loadAndEnter(path, () -> {
            if (pushHistory) {
                host.session().navigate(path);
            } else {
                host.session().replaceCurrent(path);
            }
        });
    }

    private void goBack() {
        final String target = host.session().peekBack();
        if (target == null) {
            host.toast("没有后退历史");
            return;
        }
        loadAndEnter(target, () -> host.session().goBack());
    }

    private void goForward() {
        final String target = host.session().peekForward();
        if (target == null) {
            host.toast("没有前进历史");
            return;
        }
        loadAndEnter(target, () -> host.session().goForward());
    }

    /** 先列目录，成功后才提交会话状态并刷新界面；失败时停留在原目录。 */
    private void loadAndEnter(String path, Runnable commit) {
        SmbRepository repository = host.repository();
        if (repository == null) {
            host.showError("Python 模块未初始化");
            return;
        }
        repository.listDirectory(path).whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null) {
                if (!offerReconnect(error.getMessage(), path, commit)) {
                    host.showError("打开目录失败: " + error.getMessage());
                }
                return;
            }
            if (result.isError()) {
                if (!offerReconnect(result.message(), path, commit)) {
                    host.showError(result.message());
                }
                return;
            }
            commit.run();
            adapter.submit(result.data());
            binding.tvPath.setText(path);
            updateNavButtons();
            exitSelection();
            refreshClipboard();
        }));
    }

    /**
     * 连接类错误时弹「重新连接」对话框，复用最近一次连接参数一键重连。
     *
     * @return true 表示已弹出重连对话框（调用方不必再 showError）
     */
    private boolean offerReconnect(String message, String path, Runnable commit) {
        SmbRepository repository = host.repository();
        if (repository == null
                || !ConnectionErrors.isLost(message)
                || !repository.hasActiveConnection()
                || reconnectDialogShowing) {
            return false;
        }
        reconnectDialogShowing = true;
        new AlertDialog.Builder(requireContext())
                .setTitle("连接已断开")
                .setMessage("与服务器的连接已断开。\n\n" + message)
                .setCancelable(false)
                .setPositiveButton("重新连接", (dialog, which) -> {
                    reconnectDialogShowing = false;
                    doReconnect(path, commit);
                })
                .setNegativeButton("取消", (dialog, which) -> reconnectDialogShowing = false)
                .show();
        return true;
    }

    /** 重连成功后回到用户操作失败时所在的目录；失败则回连接页并说明原因。 */
    private void doReconnect(String path, Runnable commit) {
        SmbRepository repository = host.repository();
        if (repository == null) {
            return;
        }
        java.util.concurrent.CompletableFuture<Result<String>> future = repository.reconnect();
        if (future == null) {
            host.handleDisconnected();
            return;
        }
        future.whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded()) {
                return;
            }
            if (error != null || result == null || result.isError()) {
                String detail = error != null ? error.getMessage() : result.message();
                host.showError("重新连接失败: " + detail);
                host.handleDisconnected();
                return;
            }
            host.toast("重新连接成功");
            if (repository.currentShare().isEmpty()) {
                // 连接时未指定共享，走共享选择流程
                host.showShares();
            } else if (commit != null) {
                loadAndEnter(path, commit);
            } else {
                loadCurrent();
            }
        }));
    }

    private void goHome() {
        if (cancelRequested) {
            host.toast("正在取消传输，请稍候");
        }
        host.showShares();
    }

    private void navigateUp() {
        SmbRepository repository = host.repository();
        if (repository == null) {
            return;
        }
        repository.navigateUp().whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null) {
                host.showError("返回上级失败: " + error.getMessage());
                return;
            }
            if (result.isError()) {
                host.showError(result.message());
                return;
            }
            // 与点击目录一致：列表成功后才切换路径
            openPath(result.data(), true);
        }));
    }

    private void updateNavButtons() {
        if (binding == null) {
            return;
        }
        binding.btnBack.setEnabled(host.session().canGoBack());
        binding.btnForward.setEnabled(host.session().canGoForward());
    }

    /** @return true 表示已消费返回事件 */
    public boolean handleBack() {
        if (host.session().canGoBack()) {
            goBack();
            return true;
        }
        host.showShares();
        return true;
    }

    private void disconnect() {
        SmbRepository repository = host.repository();
        if (repository == null) {
            host.handleDisconnected();
            return;
        }
        repository.disconnect().whenComplete((result, error) -> {
            if (host != null) {
                host.ui().post(host::handleDisconnected);
            }
        });
    }

    private void setupGestures(View root) {
        gestureDetector = new GestureDetector(requireContext(),
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                        if (e1 == null || e2 == null) {
                            return false;
                        }
                        float dx = e2.getX() - e1.getX();
                        float dy = e2.getY() - e1.getY();
                        if (Math.abs(dx) > Math.abs(dy)
                                && Math.abs(dx) > SWIPE_THRESHOLD_PX
                                && Math.abs(vx) > SWIPE_VELOCITY) {
                            if (dx > 0) {
                                goBack();
                            } else {
                                goForward();
                            }
                            return true;
                        }
                        return false;
                    }
                });
        root.setOnTouchListener((v, event) -> {
            gestureDetector.onTouchEvent(event);
            return false;
        });
    }

    // ------------------------------------------------------------------
    // 文件操作
    // ------------------------------------------------------------------

    private void onEntryClick(int position) {
        FileEntry entry = adapter.getItem(position);
        if (entry == null) {
            return;
        }
        if (adapter.isSelectionMode()) {
            toggleSelection(entry);
            return;
        }
        if (entry.directory) {
            openPath(TransferKeys.joinRemote(host.session().currentPath(), entry.filename));
        } else {
            showFileActions(entry);
        }
    }

    // ------------------------------------------------------------------
    // 多选
    // ------------------------------------------------------------------

    /** 长按条目进入多选模式，并把该条目选中。 */
    private void enterSelectionMode(FileEntry entry) {
        adapter.setSelectionMode(true);
        adapter.addSelected(entry.filename);
        binding.layoutSelection.setVisibility(View.VISIBLE);
        updateSelectionUi();
    }

    private void exitSelection() {
        if (!adapter.isSelectionMode() && binding.layoutSelection.getVisibility() != View.VISIBLE) {
            return;
        }
        adapter.setSelectionMode(false);
        binding.layoutSelection.setVisibility(View.GONE);
    }

    private void toggleSelection(FileEntry entry) {
        adapter.toggleSelected(entry.filename);
        if (adapter.selectedCount() == 0) {
            exitSelection();
            return;
        }
        updateSelectionUi();
    }

    private void updateSelectionUi() {
        int count = adapter.selectedCount();
        binding.tvSelectedCount.setText("已选 " + count + " 项");
        binding.btnSelRename.setEnabled(count == 1);
        binding.btnSelCopy.setEnabled(count > 0);
        binding.btnSelCut.setEnabled(count > 0);
        binding.btnSelDelete.setEnabled(count > 0);
    }

    private List<FileEntry> selectedTargets() {
        List<FileEntry> targets = adapter.selectedEntries();
        if (targets.isEmpty()) {
            host.toast("请先选择条目");
        }
        return targets;
    }

    private void renameSelected() {
        List<FileEntry> targets = selectedTargets();
        if (targets.size() != 1) {
            return;
        }
        showRenameDialog(targets.get(0).filename);
    }

    /** 批量复制/剪切：逐项写入多项目剪贴板。 */
    private void batchClipboard(final boolean copy) {
        final List<FileEntry> targets = selectedTargets();
        if (targets.isEmpty() || batchRunning) {
            return;
        }
        SmbRepository repository = host.repository();
        if (repository == null) {
            return;
        }
        batchRunning = true;
        final int[] okCount = {0};
        final int[] failCount = {0};
        java.util.concurrent.CompletableFuture<Result<String>> chain =
                java.util.concurrent.CompletableFuture.completedFuture(Result.ok("开始"));
        for (final FileEntry e : targets) {
            chain = chain.thenCompose(prev -> {
                java.util.concurrent.CompletableFuture<Result<String>> f = copy
                        ? repository.copyToClipboard(e.filename, e.directory)
                        : repository.cutToClipboard(e.filename, e.directory);
                return f.whenComplete((r, err) -> {
                    if (err == null && r.isOk()) {
                        okCount[0]++;
                    } else {
                        failCount[0]++;
                    }
                });
            });
        }
        chain.whenComplete((last, error) -> host.ui().post(() -> {
            batchRunning = false;
            if (!isAdded() || binding == null) {
                return;
            }
            String verb = copy ? "已复制 " : "已剪切 ";
            if (failCount[0] == 0) {
                host.toast(verb + okCount[0] + " 项到剪贴板");
            } else {
                host.showError(verb + "完成 " + okCount[0] + " 项，失败 " + failCount[0] + " 项");
            }
            exitSelection();
            refreshClipboard();
        }));
    }

    private void confirmDeleteSelected() {
        final List<FileEntry> targets = selectedTargets();
        if (targets.isEmpty() || batchRunning) {
            return;
        }
        new AlertDialog.Builder(requireContext())
                .setTitle("确认删除")
                .setMessage("确定要删除选中的 " + targets.size() + " 项吗？")
                .setPositiveButton("删除", (dialog, which) -> batchDelete(targets))
                .setNegativeButton("取消", null)
                .show();
    }

    private void batchDelete(final List<FileEntry> targets) {
        SmbRepository repository = host.repository();
        if (repository == null || batchRunning) {
            return;
        }
        batchRunning = true;
        final int[] failCount = {0};
        java.util.concurrent.CompletableFuture<Result<String>> chain =
                java.util.concurrent.CompletableFuture.completedFuture(Result.ok("开始"));
        for (final FileEntry e : targets) {
            chain = chain.thenCompose(prev -> repository.remove(e.filename, e.directory)
                    .whenComplete((r, err) -> {
                        if (err != null || !r.isOk()) {
                            failCount[0]++;
                        }
                    }));
        }
        chain.whenComplete((last, error) -> host.ui().post(() -> {
            batchRunning = false;
            if (!isAdded() || binding == null) {
                return;
            }
            int ok = targets.size() - failCount[0];
            host.toast("删除完成 " + ok + " 项"
                    + (failCount[0] > 0 ? "，失败 " + failCount[0] + " 项" : ""));
            exitSelection();
            loadCurrent();
        }));
    }

    // ------------------------------------------------------------------
    // 文件操作
    // ------------------------------------------------------------------

    private void showFileActions(FileEntry entry) {
        final String[] options = entry.directory
                ? new String[]{"打开", "重命名", "复制", "剪切", "删除"}
                : new String[]{"打开/下载", "断点续传下载", "重命名", "复制", "剪切", "删除"};

        new AlertDialog.Builder(requireContext())
                .setTitle((entry.directory ? "\uD83D\uDCC1 " : "\uD83D\uDCC4 ") + entry.filename)
                .setItems(options, (dialog, which) -> {
                    if (entry.directory) {
                        handleDirAction(entry, which);
                    } else {
                        handleFileAction(entry, which);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void handleDirAction(FileEntry entry, int which) {
        switch (which) {
            case 0:
                openPath(TransferKeys.joinRemote(host.session().currentPath(), entry.filename));
                break;
            case 1:
                showRenameDialog(entry.filename);
                break;
            case 2:
                clipboardOperation(entry, true);
                break;
            case 3:
                clipboardOperation(entry, false);
                break;
            case 4:
                confirmDelete(entry.filename, true);
                break;
            default:
                break;
        }
    }

    private void handleFileAction(FileEntry entry, int which) {
        switch (which) {
            case 0:
                downloadAndOpen(entry.filename);
                break;
            case 1:
                downloadWithResume(entry.filename);
                break;
            case 2:
                showRenameDialog(entry.filename);
                break;
            case 3:
                clipboardOperation(entry, true);
                break;
            case 4:
                clipboardOperation(entry, false);
                break;
            case 5:
                confirmDelete(entry.filename, false);
                break;
            default:
                break;
        }
    }

    private void showCreateDirectoryDialog() {
        final EditText input = new EditText(requireContext());
        input.setHint("目录名称");
        input.setPadding(32, 24, 32, 24);

        new AlertDialog.Builder(requireContext())
                .setTitle("新建目录")
                .setView(input)
                .setPositiveButton("创建", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        host.toast("请输入目录名称");
                        return;
                    }
                    runSimple(host.repository().createDirectory(name), "创建目录失败");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showRenameDialog(final String oldName) {
        final EditText input = new EditText(requireContext());
        input.setText(oldName);
        input.setSelection(input.getText().length());
        input.setPadding(32, 24, 32, 24);

        new AlertDialog.Builder(requireContext())
                .setTitle("重命名")
                .setView(input)
                .setPositiveButton("确定", (dialog, which) -> {
                    String newName = input.getText().toString().trim();
                    if (newName.isEmpty() || newName.equals(oldName)) {
                        return;
                    }
                    runSimple(host.repository().rename(oldName, newName), "重命名失败");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDelete(final String name, final boolean directory) {
        new AlertDialog.Builder(requireContext())
                .setTitle("确认删除")
                .setMessage("确定要删除" + (directory ? "目录" : "文件") + " \"" + name + "\" 吗？")
                .setPositiveButton("删除", (dialog, which) -> {
                    if (host.repository() == null) {
                        return;
                    }
                    runSimple(host.repository().remove(name, directory), "删除失败");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 复制或剪切：把选中条目放入应用内剪贴板。 */
    private void clipboardOperation(final FileEntry entry, final boolean copy) {
        if (entry == null || host.repository() == null) {
            return;
        }
        SmbRepository repository = host.repository();
        java.util.concurrent.CompletableFuture<Result<String>> future = copy
                ? repository.copyToClipboard(entry.filename, entry.directory)
                : repository.cutToClipboard(entry.filename, entry.directory);
        future.whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null) {
                host.showError((copy ? "复制失败: " : "剪切失败: ") + error.getMessage());
                return;
            }
            host.toast(result.message());
            refreshClipboard();
        }));
    }

    private void paste() {
        SmbRepository repository = host.repository();
        if (repository == null) {
            return;
        }
        repository.paste().whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null) {
                host.showError("粘贴失败: " + error.getMessage());
                return;
            }
            host.toast(result.message());
            loadCurrent();
        }));
    }

    private void refreshClipboard() {
        SmbRepository repository = host.repository();
        if (repository == null || binding == null) {
            return;
        }
        repository.clipboard().whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            JSONObject info = result.isOk() ? result.data() : null;
            org.json.JSONArray items = info == null ? null : info.optJSONArray("items");
            boolean has = items != null && items.length() > 0;
            binding.btnPaste.setEnabled(has);
            if (has) {
                String operation = info.optString("operation", "");
                StringBuilder names = new StringBuilder();
                for (int i = 0; i < items.length() && i < 2; i++) {
                    if (i > 0) {
                        names.append("、");
                    }
                    names.append(items.optJSONObject(i) == null
                            ? "?" : items.optJSONObject(i).optString("filename", "?"));
                }
                if (items.length() > 2) {
                    names.append(" 等").append(items.length()).append("项");
                }
                binding.tvClipboard.setText("剪贴板: "
                        + ("copy".equals(operation) ? "复制" : "剪切") + " - " + names);
                binding.tvClipboard.setVisibility(View.VISIBLE);
            } else {
                binding.tvClipboard.setVisibility(View.GONE);
            }
        }));
    }

    private void runSimple(java.util.concurrent.CompletableFuture<Result<String>> future,
                           String errorPrefix) {
        if (future == null) {
            return;
        }
        future.whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null) {
                host.showError(errorPrefix + ": " + error.getMessage());
                return;
            }
            host.toast(result.message());
            if (result.isOk()) {
                loadCurrent();
            }
        }));
    }

    // ------------------------------------------------------------------
    // 上传
    // ------------------------------------------------------------------

    private void startUpload(final Uri uri) {
        final Context appContext = requireContext().getApplicationContext();
        final String name = displayNameOf(appContext, uri);
        showTransfer(true, "上传: " + name);

        new Thread(() -> {
            File temp = null;
            try {
                temp = new File(appContext.getCacheDir(),
                        "upload_" + System.currentTimeMillis() + "_" + sanitize(name));
                try (InputStream in = appContext.getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(temp)) {
                    if (in == null) {
                        throw new java.io.IOException("无法读取所选文件");
                    }
                    byte[] buffer = new byte[8192];
                    int read;
                    long copied = 0;
                    while ((read = in.read(buffer)) != -1) {
                        if (cancelRequested) {
                            host.ui().post(() -> {
                                hideTransfer();
                                host.toast("上传已取消");
                            });
                            return;
                        }
                        out.write(buffer, 0, read);
                        copied += read;
                        final long copiedNow = copied;
                        host.ui().post(() -> {
                            if (binding != null) {
                                binding.tvTransferProgress.setText(
                                        "准备上传: " + name + "  " + formatSize(copiedNow));
                            }
                        });
                    }
                }

                final File uploadFile = temp;
                host.repository().upload(name, uploadFile.getAbsolutePath())
                        .whenComplete((result, error) -> host.ui().post(() -> {
                            if (!isAdded()) {
                                return;
                            }
                            hideTransfer();
                            if (error != null) {
                                host.showError("上传失败: " + error.getMessage());
                                return;
                            }
                            TransferOutcome outcome = result.isOk() ? result.data() : null;
                            if (outcome == null) {
                                host.showError(result.message());
                                return;
                            }
                            if (outcome.success) {
                                host.toast(outcome.message);
                                loadCurrent();
                            } else if (outcome.cancelled) {
                                host.toast("上传已取消");
                            } else {
                                host.showError(outcome.message);
                            }
                        }));
            } catch (Exception e) {
                host.ui().post(() -> {
                    hideTransfer();
                    host.showError("上传失败: " + e.getMessage());
                });
            } finally {
                if (temp != null) {
                    temp.delete();
                }
            }
        }).start();
    }

    // ------------------------------------------------------------------
    // 下载
    // ------------------------------------------------------------------

    private void downloadAndOpen(final String name) {
        SmbRepository repository = host.repository();
        if (repository == null) {
            return;
        }
        File dir = new File(requireContext().getCacheDir(), "downloads");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        final String localPath = new File(dir, sanitize(name)).getAbsolutePath();
        showTransfer(true, "下载: " + name);

        repository.downloadResume(name, localPath, 0).whenComplete((result, error) -> host.ui().post(() -> {
            hideTransfer();
            if (!isAdded()) {
                return;
            }
            if (error != null) {
                host.showError("下载失败: " + error.getMessage());
                return;
            }
            TransferOutcome outcome = result.isOk() ? result.data() : null;
            if (outcome == null) {
                host.showError(result.message());
                return;
            }
            if (outcome.success) {
                openFileWithSystemApp(localPath, name);
            } else if (outcome.cancelled) {
                host.toast("下载已取消");
            } else {
                host.showError(outcome.message);
            }
        }));
    }

    private void downloadWithResume(final String name) {
        SmbRepository repository = host.repository();
        if (repository == null) {
            return;
        }
        final String key = TransferKeys.build(repository.currentServerIp(),
                repository.currentShare(), host.session().currentPath(), name);
        final TransferRecord record = records.get(key);
        if (record == null) {
            selectDownloadLocation(name, key);
            return;
        }
        new AlertDialog.Builder(requireContext())
                .setTitle("断点续传")
                .setMessage("发现未完成的下载记录，已下载 " + formatSize(record.transferredBytes)
                        + "。\n是否继续下载？")
                .setPositiveButton("继续", (dialog, which) -> resumeDownload(name, key, record))
                .setNegativeButton("重新下载", (dialog, which) -> selectDownloadLocation(name, key))
                .setNeutralButton("删除记录", (dialog, which) -> {
                    records.remove(key);
                    saveRecords();
                    host.toast("下载记录已删除");
                })
                .show();
    }

    private void resumeDownload(String name, String key, TransferRecord record) {
        if (record.useSaf && record.treeUriString != null && !record.treeUriString.isEmpty()) {
            performSafDownload(name, key, record, Uri.parse(record.treeUriString));
        } else {
            performDownload(name, key, record);
        }
    }

    private void selectDownloadLocation(final String name, final String key) {
        new AlertDialog.Builder(requireContext())
                .setTitle("选择保存位置")
                .setItems(new String[]{"应用下载目录", "选择其他位置"}, (dialog, which) -> {
                    if (which == 0) {
                        File dir = requireContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                        if (dir == null) {
                            dir = requireContext().getFilesDir();
                        }
                        TransferRecord record = new TransferRecord();
                        record.remotePath = TransferKeys.joinRemote(
                                host.session().currentPath(), name);
                        record.localPath = new File(dir, sanitize(name)).getAbsolutePath();
                        record.download = true;
                        records.put(key, record);
                        saveRecords();
                        performDownload(name, key, record);
                    } else {
                        pendingDownloadName = name;
                        pendingDownloadKey = key;
                        pickDownloadTree.launch(null);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void performDownload(final String name, final String key, final TransferRecord record) {
        SmbRepository repository = host.repository();
        if (repository == null) {
            return;
        }
        showTransfer(true, "下载: " + name);
        repository.downloadResume(name, record.localPath, record.transferredBytes)
                .whenComplete((result, error) -> host.ui().post(() -> {
                    if (!isAdded()) {
                        return;
                    }
                    hideTransfer();
                    if (error != null) {
                        host.showError("下载失败: " + error.getMessage());
                        return;
                    }
                    TransferOutcome outcome = result.isOk() ? result.data() : null;
                    if (outcome == null) {
                        host.showError(result.message());
                        return;
                    }
                    if (outcome.success) {
                        records.remove(key);
                        saveRecords();
                        host.toast("下载完成: " + name);
                        return;
                    }
                    record.transferredBytes = outcome.transferredBytes;
                    record.totalBytes = outcome.totalBytes;
                    records.put(key, record);
                    saveRecords();
                    if (outcome.cancelled) {
                        host.toast("下载已取消，可稍后继续");
                    } else {
                        host.showError(outcome.message);
                    }
                }));
    }

    private void onDownloadTreeChosen(Uri treeUri) {
        final String name = pendingDownloadName;
        final String key = pendingDownloadKey;
        pendingDownloadName = null;
        pendingDownloadKey = null;
        if (name == null || key == null) {
            return;
        }
        try {
            requireContext().getContentResolver().takePersistableUriPermission(treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {
            // 部分提供者不允许持久授权，仍可在本次会话使用
        }

        TransferRecord record = new TransferRecord();
        record.remotePath = TransferKeys.joinRemote(host.session().currentPath(), name);
        record.localPath = name;
        record.treeUriString = treeUri.toString();
        record.useSaf = true;
        record.download = true;
        records.put(key, record);
        saveRecords();
        performSafDownload(name, key, record, treeUri);
    }

    private void performSafDownload(final String name, final String key,
                                    final TransferRecord record, final Uri treeUri) {
        SmbRepository repository = host.repository();
        if (repository == null) {
            return;
        }
        final Context appContext = requireContext().getApplicationContext();
        showTransfer(true, "下载: " + name);

        new Thread(() -> {
            File temp = null;
            try {
                temp = new File(appContext.getCacheDir(),
                        "download_" + System.currentTimeMillis() + "_" + sanitize(name));
                Result<TransferOutcome> result = repository
                        .downloadResume(name, temp.getAbsolutePath(), record.transferredBytes)
                        .get(120, TimeUnit.MINUTES);
                TransferOutcome outcome = result.isOk() ? result.data() : null;

                if (outcome == null) {
                    final String msg = result.message();
                    host.ui().post(() -> {
                        hideTransfer();
                        host.showError(msg);
                    });
                    return;
                }
                if (outcome.success) {
                    Uri documentUri = getOrCreateDocumentUri(appContext, treeUri, name);
                    final boolean copied = documentUri != null && copyToDocument(appContext, temp, documentUri);
                    host.ui().post(() -> {
                        hideTransfer();
                        if (copied) {
                            records.remove(key);
                            saveRecords();
                            host.toast("下载完成: " + name);
                        } else {
                            host.showError("保存文件到指定目录失败");
                        }
                    });
                    return;
                }

                record.transferredBytes = outcome.transferredBytes;
                record.totalBytes = outcome.totalBytes;
                records.put(key, record);
                saveRecords();
                host.ui().post(() -> {
                    hideTransfer();
                    if (outcome.cancelled) {
                        host.toast("下载已取消，可稍后继续");
                    } else {
                        host.showError(outcome.message);
                    }
                });
            } catch (Exception e) {
                host.ui().post(() -> {
                    hideTransfer();
                    host.showError("下载失败: " + e.getMessage());
                });
            } finally {
                if (temp != null) {
                    temp.delete();
                }
            }
        }).start();
    }

    private Uri getOrCreateDocumentUri(Context ctx, Uri treeUri, String filename) {
        try {
            String treeDocumentId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri documentsTreeUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocumentId);
            Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocumentId);

            try (Cursor cursor = ctx.getContentResolver().query(childrenUri,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null)) {
                if (cursor != null) {
                    while (cursor.moveToNext()) {
                        if (filename.equals(cursor.getString(1))) {
                            return DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(0));
                        }
                    }
                }
            }
            return DocumentsContract.createDocument(ctx.getContentResolver(),
                    documentsTreeUri, MimeTypes.of(filename), filename);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean copyToDocument(Context ctx, File source, Uri documentUri) {
        try (InputStream in = new FileInputStream(source);
             OutputStream out = ctx.getContentResolver().openOutputStream(documentUri)) {
            if (out == null) {
                return false;
            }
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // 传输 UI
    // ------------------------------------------------------------------

    private void requestCancel() {
        if (cancelRequested) {
            return;
        }
        cancelRequested = true;
        if (binding != null) {
            binding.btnCancelTransfer.setEnabled(false);
            binding.tvTransferProgress.setText("正在取消…");
        }
        SmbRepository repository = host.repository();
        if (repository != null) {
            repository.cancelTransfer();
        }
    }

    private void showTransfer(boolean show, String message) {
        if (binding == null) {
            return;
        }
        binding.layoutTransfer.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            cancelRequested = false;
            binding.btnCancelTransfer.setEnabled(true);
            binding.tvTransferProgress.setText(message);
            binding.progressBarTransfer.setProgress(0);
            // 传输期间禁用会再次争抢 SMB 连接的操作，避免静默排队或直接报错
            setActionsEnabled(false);
            startProgressPolling();
        } else {
            stopProgressPolling();
            setActionsEnabled(true);
        }
    }

    private void hideTransfer() {
        stopProgressPolling();
        cancelRequested = false;
        if (binding == null) {
            return;
        }
        binding.layoutTransfer.setVisibility(View.GONE);
        binding.btnCancelTransfer.setEnabled(true);
        binding.progressBarTransfer.setProgress(0);
        setActionsEnabled(true);
        // 传输结束后剪贴板状态可能已变化，重新同步粘贴按钮
        refreshClipboard();
    }

    /** 传输中禁用冲突按钮；传输结束再恢复。 */
    private void setActionsEnabled(boolean enabled) {
        if (binding == null) {
            return;
        }
        binding.btnUp.setEnabled(enabled);
        binding.btnRefresh.setEnabled(enabled);
        binding.btnNewDir.setEnabled(enabled);
        binding.btnUpload.setEnabled(enabled);
        binding.btnHome.setEnabled(enabled);
        binding.btnDisconnect.setEnabled(enabled);
        if (enabled) {
            updateNavButtons();
        } else {
            binding.btnBack.setEnabled(false);
            binding.btnForward.setEnabled(false);
            binding.btnPaste.setEnabled(false);
        }
    }

    private void startProgressPolling() {
        stopProgressPolling();
        progressRunning = true;
        progressThread = new Thread(() -> {
            while (progressRunning) {
                try {
                    Result<JSONObject> result = host.repository()
                            .transferState().get(3, TimeUnit.SECONDS);
                    if (result.isOk() && result.data() != null) {
                        JSONObject state = result.data();
                        if (state.optBoolean("active", false)) {
                            long transferred = state.optLong("transferred", 0);
                            long total = state.optLong("total", 0);
                            String kind = state.optString("kind", "");
                            String name = state.optString("name", "");
                            int percent = total > 0
                                    ? (int) Math.max(0, Math.min(100, transferred * 100 / total)) : 0;
                            String text = ("upload".equals(kind) ? "上传: " : "下载: ") + name
                                    + "  " + formatSize(transferred)
                                    + (total > 0 ? " / " + formatSize(total) : "")
                                    + (total > 0 ? "  " + percent + "%" : "");
                            host.ui().post(() -> {
                                if (binding != null) {
                                    binding.progressBarTransfer.setProgress(percent);
                                    binding.tvTransferProgress.setText(text);
                                }
                            });
                        }
                    }
                } catch (Exception ignored) {
                    // 轮询失败不影响传输本身
                }
                try {
                    Thread.sleep(300);
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        progressThread.start();
    }

    private void stopProgressPolling() {
        progressRunning = false;
        if (progressThread != null) {
            progressThread.interrupt();
            progressThread = null;
        }
    }

    private void saveRecords() {
        if (recordStore != null) {
            recordStore.save(records);
        }
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private void openFileWithSystemApp(String filePath, String filename) {
        try {
            File file = new File(filePath);
            if (!file.exists()) {
                host.showError("文件不存在: " + filePath);
                return;
            }
            Uri uri = FileProvider.getUriForFile(requireContext(),
                    requireContext().getPackageName() + ".fileprovider", file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, MimeTypes.of(filename));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (android.content.ActivityNotFoundException e) {
            host.showError("没有应用可以打开此文件类型: " + MimeTypes.of(filename));
        } catch (Exception e) {
            host.showError("打开文件失败: " + e.getMessage());
        }
    }

    private String displayNameOf(Context ctx, Uri uri) {
        String name = null;
        try (Cursor cursor = ctx.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    name = cursor.getString(index);
                }
            }
        } catch (Exception ignored) {
            // 回退到最后一段路径
        }
        if (name == null || name.isEmpty()) {
            String segment = uri.getLastPathSegment();
            name = segment == null ? "upload_file" : segment;
        }
        return name;
    }

    /** 只替换文件系统非法字符，保留中文与空格。 */
    static String sanitize(String name) {
        if (name == null || name.isEmpty()) {
            return "file";
        }
        StringBuilder sb = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|' || c < 0x20) {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024 * 1024) {
            return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024));
        }
        return String.format(java.util.Locale.US, "%.1f GB", bytes / (1024.0 * 1024 * 1024));
    }

    @Override
    public void onDestroyView() {
        stopProgressPolling();
        super.onDestroyView();
        binding = null;
    }
}
