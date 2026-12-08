package org.smbclient.app.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import org.smbclient.app.MainActivity;
import org.smbclient.app.databinding.FragmentLockBinding;
import org.smbclient.app.security.AppCredentialsStore;
import org.smbclient.app.security.PasswordHasher;

/**
 * 解锁页。
 *
 * 两种形态：
 * 1. 首次使用（未设置过凭据）—— 引导设置用户名与密码；
 * 2. 已设置—— 只验证密码，用户名仅做展示（避免在锁屏上泄露账号输入痕迹）。
 */
public class LockFragment extends Fragment {

    private FragmentLockBinding binding;
    private MainActivity host;
    private AppCredentialsStore store;
    private boolean setupMode;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        binding = FragmentLockBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        host = (MainActivity) requireActivity();
        store = host.credentials();
        setupMode = !store.isConfigured();

        binding.btnUnlock.setOnClickListener(v -> submit());
        binding.etLockPassword.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit();
                return true;
            }
            return false;
        });
        binding.etLockConfirm.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit();
                return true;
            }
            return false;
        });

        render();
    }

    private void render() {
        if (binding == null) {
            return;
        }
        if (setupMode) {
            binding.tvLockHint.setText("首次使用，请设置解锁用户名与密码");
            binding.tvLockUser.setVisibility(View.GONE);
            binding.etLockUsername.setVisibility(View.VISIBLE);
            binding.etLockConfirm.setVisibility(View.VISIBLE);
            binding.btnUnlock.setText("设置并进入");
        } else {
            binding.tvLockUser.setVisibility(View.VISIBLE);
            binding.tvLockUser.setText("当前用户：" + store.username());
            binding.etLockUsername.setVisibility(View.GONE);
            binding.etLockConfirm.setVisibility(View.GONE);
            binding.btnUnlock.setText("解锁");
            binding.tvLockHint.setText("请输入密码解锁");
        }
    }

    // ------------------------------------------------------------------
    // 交互
    // ------------------------------------------------------------------

    private void submit() {
        if (binding == null) {
            return;
        }
        if (setupMode) {
            doSetup();
        } else {
            doUnlock();
        }
    }

    private void doSetup() {
        String username = text(binding.etLockUsername);
        String password = raw(binding.etLockPassword);
        String confirm = raw(binding.etLockConfirm);

        String error = PasswordHasher.validateUsername(username);
        if (error == null) {
            error = PasswordHasher.validatePassword(password);
        }
        if (error == null) {
            error = PasswordHasher.validateConfirmation(password, confirm);
        }
        if (error != null) {
            host.toast(error);
            return;
        }

        try {
            store.save(username, password);
        } catch (IllegalArgumentException e) {
            host.toast(e.getMessage());
            return;
        }
        clearInputs();
        host.onUnlocked();
    }

    private void doUnlock() {
        String password = raw(binding.etLockPassword);
        if (password.isEmpty()) {
            host.toast("请输入密码");
            return;
        }
        if (!store.verifyPassword(password)) {
            binding.etLockPassword.setText("");
            host.toast("密码错误");
            return;
        }
        clearInputs();
        host.onUnlocked();
    }

    private void clearInputs() {
        if (binding == null) {
            return;
        }
        binding.etLockUsername.setText("");
        binding.etLockPassword.setText("");
        binding.etLockConfirm.setText("");
    }

    private static String text(android.widget.TextView view) {
        return view.getText() == null ? "" : view.getText().toString().trim();
    }

    /** 密码不能 trim：前后空格也是密码的一部分。 */
    private static String raw(android.widget.TextView view) {
        return view.getText() == null ? "" : view.getText().toString();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        binding = null;
    }
}
