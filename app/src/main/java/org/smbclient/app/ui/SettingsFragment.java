package org.smbclient.app.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.smbclient.app.MainActivity;
import org.smbclient.app.databinding.FragmentSettingsBinding;
import org.smbclient.app.security.AppCredentialsStore;
import org.smbclient.app.security.PasswordHasher;

/** 设置页：修改应用登录用户名与密码（需验证当前密码）。 */
public class SettingsFragment extends Fragment {

    private FragmentSettingsBinding binding;
    private MainActivity host;
    private AppCredentialsStore store;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentSettingsBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        host = (MainActivity) requireActivity();
        store = host.credentials();

        binding.etSettingsUsername.setText(store.username());
        binding.btnSettingsSave.setOnClickListener(v -> save());
        binding.btnSettingsBack.setOnClickListener(v -> host.showConnection());
    }

    private void save() {
        if (binding == null) {
            return;
        }
        String currentPassword = raw(binding.etSettingsCurrentPassword);
        if (currentPassword.isEmpty()) {
            host.toast("请输入当前密码");
            return;
        }
        if (!store.verifyPassword(currentPassword)) {
            binding.etSettingsCurrentPassword.setText("");
            host.toast("当前密码错误");
            return;
        }

        String newUsername = text(binding.etSettingsUsername);
        String newPassword = raw(binding.etSettingsNewPassword);
        String confirm = raw(binding.etSettingsConfirmPassword);

        String error = PasswordHasher.validateUsername(newUsername);
        if (error == null && !newPassword.isEmpty()) {
            error = PasswordHasher.validatePassword(newPassword);
        }
        if (error == null && !newPassword.isEmpty()) {
            error = PasswordHasher.validateConfirmation(newPassword, confirm);
        }
        if (error != null) {
            host.toast(error);
            return;
        }

        try {
            if (newPassword.isEmpty()) {
                // 只改用户名，密码哈希与盐保持不变
                store.updateUsername(newUsername);
            } else {
                store.save(newUsername, newPassword);
            }
        } catch (IllegalArgumentException e) {
            host.toast(e.getMessage());
            return;
        }

        binding.etSettingsCurrentPassword.setText("");
        binding.etSettingsNewPassword.setText("");
        binding.etSettingsConfirmPassword.setText("");
        host.toast("已保存，请使用新凭据解锁");
        host.lock();
    }

    private static String text(android.widget.TextView view) {
        return view.getText() == null ? "" : view.getText().toString().trim();
    }

    private static String raw(android.widget.TextView view) {
        return view.getText() == null ? "" : view.getText().toString();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
