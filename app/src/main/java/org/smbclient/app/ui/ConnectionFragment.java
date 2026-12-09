package org.smbclient.app.ui;

import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import org.json.JSONObject;
import org.smbclient.app.MainActivity;
import org.smbclient.app.databinding.FragmentConnectionBinding;
import org.smbclient.app.smb.ConnectionInfo;
import org.smbclient.app.smb.DiagnosticsFormatter;
import org.smbclient.app.smb.SmbProtocol;
import org.smbclient.app.smb.SmbRepository;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** 连接页：选择/新建连接、连接、诊断、保存、删除。 */
public class ConnectionFragment extends Fragment {

    private static final String DEFAULT_PORT = "445";

    private FragmentConnectionBinding binding;
    private MainActivity host;
    /** 已保存连接名称（未排序）。 */
    private final List<String> connectionNames = new ArrayList<>();
    /** 下拉框实际显示的条目（首项为“新建”占位项）。 */
    private final List<String> spinnerItems = new ArrayList<>();
    private JSONObject savedConnections = new JSONObject();
    private ArrayAdapter<String> spinnerAdapter;
    /** 当前选中的已保存连接名；null 表示正在新建。 */
    private String selectedName;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentConnectionBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        host = (MainActivity) requireActivity();

        binding.btnConnect.setOnClickListener(v -> connect());
        binding.btnDiagnose.setOnClickListener(v -> diagnose());
        binding.btnSaveConn.setOnClickListener(v -> saveConnection());
        binding.btnDeleteConn.setOnClickListener(v -> deleteConnection());
        binding.btnNewConn.setOnClickListener(v -> startNewConnection());
        binding.btnSettings.setOnClickListener(v -> host.showSettings());

        spinnerAdapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_item, spinnerItems);
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.spinnerConnections.setAdapter(spinnerAdapter);
        binding.spinnerConnections.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View v, int position, long id) {
                onConnectionPicked(position);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                // 无需处理
            }
        });

        ArrayAdapter<String> protocolAdapter = new ArrayAdapter<>(requireContext(),
                android.R.layout.simple_spinner_item, SmbProtocol.LABELS);
        protocolAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        binding.spinnerProtocol.setAdapter(protocolAdapter);

        clearForm();
        loadConnections(false);
    }

    // ------------------------------------------------------------------
    // 新建 / 回填
    // ------------------------------------------------------------------

    /** 点击「新建」：清空表单，回到未选中任何已保存连接的状态。 */
    private void startNewConnection() {
        if (binding == null) {
            return;
        }
        selectedName = null;
        clearForm();
        if (binding.spinnerConnections.getSelectedItemPosition() != 0) {
            // 触发回调后再清一次，clearForm 是幂等的
            binding.spinnerConnections.setSelection(0);
        }
        host.toast("已清空，请填写新的服务器信息");
    }

    /** 清空表单并恢复默认值。 */
    private void clearForm() {
        if (binding == null) {
            return;
        }
        binding.etServerIp.setText("");
        binding.etPort.setText(DEFAULT_PORT);
        binding.etUsername.setText("");
        binding.etPassword.setText("");
        binding.etShareName.setText("");
        binding.spinnerProtocol.setSelection(SmbProtocol.positionOf(SmbProtocol.AUTO));
        binding.tvStatus.setText("未连接");
        binding.etServerIp.requestFocus();
    }

    /** 下拉框选中项变化：位置 0 为占位项，其余为已保存连接；新建统一走「新建」按钮。 */
    private void onConnectionPicked(int position) {
        String name = ConnectionSelection.nameAt(spinnerItems, position);
        if (name == null) {
            selectedName = null;
            clearForm();
            return;
        }
        selectedName = name;
        applySavedConnection(name);
    }

    private void applySavedConnection(String name) {
        JSONObject data = savedConnections.optJSONObject(name);
        if (data == null || binding == null) {
            return;
        }
        ConnectionInfo info = ConnectionInfo.fromJson(name, data);
        binding.etServerIp.setText(info.serverIp);
        binding.etPort.setText(info.port);
        binding.etUsername.setText(info.username);
        binding.etPassword.setText(info.usablePassword());
        binding.etShareName.setText(info.shareName);
        binding.spinnerProtocol.setSelection(SmbProtocol.positionOf(info.protocol));
        if (info.passwordDecryptFailed) {
            host.toast("该连接的密码已失效，请重新输入");
        }
    }

    // ------------------------------------------------------------------
    // 连接
    // ------------------------------------------------------------------

    private void connect() {
        final String ip = text(binding.etServerIp);
        final String port = text(binding.etPort).isEmpty() ? DEFAULT_PORT : text(binding.etPort);
        final String user = text(binding.etUsername);
        final String password = text(binding.etPassword);
        final String share = text(binding.etShareName);
        final String protocol = SmbProtocol.valueAt(binding.spinnerProtocol.getSelectedItemPosition());

        if (ip.isEmpty()) {
            host.toast("请输入服务器IP");
            return;
        }

        SmbRepository repository = requireRepository();
        if (repository == null) {
            return;
        }

        setBusy(true);
        binding.tvStatus.setText("正在连接...");

        repository.connect(ip, port, user, password, share, protocol).whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            setBusy(false);
            if (error != null) {
                binding.tvStatus.setText("未连接");
                host.showError("连接失败: " + error.getMessage());
                return;
            }
            binding.tvStatus.setText(result.message());
            if (result.isError()) {
                host.showError(result.message());
                return;
            }
            if (share.isEmpty()) {
                host.showShares();
            } else {
                repository.setShare(share).whenComplete((r, e) -> host.ui().post(() -> {
                    if (!isAdded() || binding == null) {
                        return;
                    }
                    if (e != null) {
                        binding.tvStatus.setText("未连接");
                        host.showError("打开共享失败: " + e.getMessage());
                        return;
                    }
                    if (r.isError()) {
                        binding.tvStatus.setText("未连接");
                        host.showError(r.message());
                        return;
                    }
                    host.session().reset();
                    host.showBrowser();
                }));
            }
        }));
    }

    private void diagnose() {
        final String ip = text(binding.etServerIp);
        if (ip.isEmpty()) {
            host.toast("请输入服务器IP");
            return;
        }
        final int port = parsePort(text(binding.etPort), 445);
        SmbRepository repository = requireRepository();
        if (repository == null) {
            return;
        }

        setBusy(true);
        repository.diagnose(ip, port).whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            setBusy(false);
            if (error != null) {
                host.showError("诊断失败: " + error.getMessage());
                return;
            }
            if (result.isError()) {
                host.showError(result.message());
                return;
            }
            new AlertDialog.Builder(requireContext())
                    .setTitle("网络诊断")
                    .setMessage(DiagnosticsFormatter.format(result.data(), ip + ":" + port))
                    .setPositiveButton("关闭", null)
                    .show();
        }));
    }

    // ------------------------------------------------------------------
    // 已保存连接
    // ------------------------------------------------------------------

    private void saveConnection() {
        final String ip = text(binding.etServerIp);
        if (ip.isEmpty()) {
            host.toast("请输入服务器IP");
            return;
        }

        final EditText input = new EditText(requireContext());
        input.setHint("连接名称");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setPadding(32, 24, 32, 24);
        if (selectedName != null) {
            // 已选中已保存连接时默认覆盖原名称
            input.setText(selectedName);
            input.setSelection(selectedName.length());
        }

        new AlertDialog.Builder(requireContext())
                .setTitle(selectedName == null ? "保存连接" : "更新连接")
                .setView(input)
                .setPositiveButton("保存", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        host.toast("请输入连接名称");
                        return;
                    }
                    final ConnectionInfo info = new ConnectionInfo(
                            name, ip, text(binding.etPort), text(binding.etUsername),
                            text(binding.etPassword), text(binding.etShareName),
                            SmbProtocol.valueAt(binding.spinnerProtocol.getSelectedItemPosition()), false);
                    SmbRepository repository = requireRepository();
                    if (repository == null) {
                        return;
                    }
                    repository.saveConnection(info).whenComplete((result, error) -> host.ui().post(() -> {
                        if (!isAdded() || binding == null) {
                            return;
                        }
                        if (error != null) {
                            host.showError("保存失败: " + error.getMessage());
                            return;
                        }
                        if (result.isError()) {
                            host.showError(result.message());
                            return;
                        }
                        host.toast(result.message());
                        selectedName = name;
                        loadConnections(false);
                    }));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void loadConnections(boolean notifyWhenEmpty) {
        SmbRepository repository = requireRepository();
        if (repository == null) {
            return;
        }
        repository.savedConnections().whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null || result.isError()) {
                if (notifyWhenEmpty) {
                    host.showError("加载连接失败: "
                            + (error != null ? error.getMessage() : result.message()));
                }
                return;
            }
            savedConnections = result.data() == null ? new JSONObject() : result.data();

            connectionNames.clear();
            Iterator<String> keys = savedConnections.keys();
            while (keys.hasNext()) {
                connectionNames.add(keys.next());
            }

            List<String> items = ConnectionSelection.buildItems(connectionNames);
            spinnerItems.clear();
            spinnerItems.addAll(items);
            spinnerAdapter.notifyDataSetChanged();

            if (selectedName != null) {
                int target = ConnectionSelection.positionOf(spinnerItems, selectedName);
                if (target == 0) {
                    selectedName = null;
                } else if (binding.spinnerConnections.getSelectedItemPosition() != target) {
                    binding.spinnerConnections.setSelection(target);
                }
            }

            if (connectionNames.isEmpty() && notifyWhenEmpty) {
                host.toast("没有保存的连接");
            }
        }));
    }

    private void deleteConnection() {
        if (connectionNames.isEmpty()) {
            host.toast("没有保存的连接");
            return;
        }
        if (selectedName != null && connectionNames.contains(selectedName)) {
            confirmDelete(selectedName);
            return;
        }
        final String[] names = connectionNames.toArray(new String[0]);
        new AlertDialog.Builder(requireContext())
                .setTitle("选择要删除的连接")
                .setItems(names, (dialog, which) -> confirmDelete(names[which]))
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDelete(final String name) {
        new AlertDialog.Builder(requireContext())
                .setTitle("确认删除")
                .setMessage("确定要删除连接 \"" + name + "\" 吗？")
                .setPositiveButton("删除", (dialog, which) -> {
                    SmbRepository repository = requireRepository();
                    if (repository == null) {
                        return;
                    }
                    repository.deleteConnection(name).whenComplete((result, error) -> host.ui().post(() -> {
                        if (!isAdded() || binding == null) {
                            return;
                        }
                        if (error != null) {
                            host.showError("删除失败: " + error.getMessage());
                            return;
                        }
                        host.toast(result.message());
                        if (!result.isOk()) {
                            return;
                        }
                        if (name.equals(selectedName)) {
                            selectedName = null;
                            clearForm();
                            if (binding.spinnerConnections.getSelectedItemPosition() != 0) {
                                binding.spinnerConnections.setSelection(0);
                            }
                        }
                        loadConnections(false);
                    }));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ------------------------------------------------------------------
    // 工具
    // ------------------------------------------------------------------

    private SmbRepository requireRepository() {
        SmbRepository repository = host == null ? null : host.repository();
        if (repository == null) {
            host.showError("Python 模块未初始化，请重启应用");
        }
        return repository;
    }

    private void setBusy(boolean busy) {
        if (binding == null) {
            return;
        }
        binding.progressBar.setVisibility(busy ? View.VISIBLE : View.GONE);
        binding.btnConnect.setEnabled(!busy);
        binding.btnDiagnose.setEnabled(!busy);
    }

    private static String text(android.widget.TextView view) {
        return view.getText() == null ? "" : view.getText().toString().trim();
    }

    private static int parsePort(String value, int fallback) {
        try {
            int port = Integer.parseInt(value);
            return port > 0 && port < 65536 ? port : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
