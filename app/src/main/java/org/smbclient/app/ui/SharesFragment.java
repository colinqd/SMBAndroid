package org.smbclient.app.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;

import org.smbclient.app.MainActivity;
import org.smbclient.app.databinding.FragmentSharesBinding;
import org.smbclient.app.smb.SmbRepository;

import java.util.ArrayList;
import java.util.List;

/** 共享列表页：展示服务器上的可用共享并供选择。 */
public class SharesFragment extends Fragment {

    private FragmentSharesBinding binding;
    private MainActivity host;
    private final List<String> shares = new ArrayList<>();
    private ArrayAdapter<String> adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentSharesBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        host = (MainActivity) requireActivity();

        adapter = new ArrayAdapter<>(requireContext(), android.R.layout.simple_list_item_1, shares);
        binding.lvShares.setAdapter(adapter);
        binding.lvShares.setOnItemClickListener((parent, v, position, id) -> select(position));
        binding.btnSharesDisconnect.setOnClickListener(v -> disconnectAndReturn());

        loadShares();
    }

    private void loadShares() {
        SmbRepository repository = host.repository();
        if (repository == null) {
            host.showError("Python 模块未初始化");
            return;
        }
        if (!repository.supportsShareList()) {
            showShareInputDialog("SMB2/3 协议不支持自动枚举共享，请输入要访问的共享名。");
            return;
        }
        repository.listShares().whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null) {
                host.showError("获取共享列表失败: " + error.getMessage());
                return;
            }
            if (result.isError()) {
                showShareInputDialog("无法自动列出共享：\n" + result.message());
                return;
            }
            shares.clear();
            shares.addAll(result.data());
            adapter.notifyDataSetChanged();
            if (shares.isEmpty()) {
                host.toast("服务器没有可用共享");
            }
        }));
    }

    /** SMB2/3 没有共享枚举能力（或枚举失败）时，让用户直接输入共享名。 */
    private void showShareInputDialog(String reason) {
        if (!isAdded() || binding == null) {
            return;
        }
        final EditText input = new EditText(requireContext());
        input.setHint("共享名，例如 shared");
        input.setSingleLine(true);
        input.setPadding(32, 24, 32, 24);

        final AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setTitle("输入共享名")
                .setMessage(reason)
                .setView(input)
                .setPositiveButton("打开", null)
                .setNegativeButton("断开连接", (d, which) -> disconnectAndReturn())
                .setCancelable(false)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        input.setError("共享名不能为空");
                        return;
                    }
                    openShare(dialog, name);
                }));
        dialog.show();
    }

    private void openShare(final AlertDialog dialog, final String name) {
        SmbRepository repository = host.repository();
        if (repository == null) {
            host.showError("Python 模块未初始化");
            return;
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        repository.setShare(name).whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded() || binding == null) {
                return;
            }
            if (error != null) {
                dialog.dismiss();
                host.showError("打开共享失败: " + error.getMessage());
                return;
            }
            if (result.isError()) {
                dialog.dismiss();
                showShareInputDialog(result.message());
                return;
            }
            dialog.dismiss();
            host.session().reset();
            host.showBrowser();
        }));
    }

    private void select(int position) {
        if (position < 0 || position >= shares.size()) {
            return;
        }
        final String name = shares.get(position);
        host.repository().setShare(name).whenComplete((result, error) -> host.ui().post(() -> {
            if (!isAdded()) {
                return;
            }
            if (error != null) {
                host.showError("选择共享失败: " + error.getMessage());
                return;
            }
            host.session().reset();
            host.showBrowser();
        }));
    }

    /** 断开连接并回到连接页（返回键与底部按钮共用）。 */
    public void disconnectAndReturn() {
        if (host == null) {
            return;
        }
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

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
