package org.smbclient.app;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import org.smbclient.app.smb.SessionState;
import org.smbclient.app.smb.SmbRepository;
import org.smbclient.app.ui.BrowserFragment;
import org.smbclient.app.ui.ConnectionFragment;
import org.smbclient.app.ui.SharesFragment;

import java.util.ArrayList;
import java.util.List;

/**
 * 应用宿主。
 *
 * 只负责：Python 初始化、权限、会话状态、三个页面之间的切换与返回键分发。
 * 具体业务全部下沉到 {@link SmbRepository}，UI 实现全在各 Fragment 中。
 */
public class MainActivity extends AppCompatActivity {

    private static final int PERMISSION_REQUEST_CODE = 100;
    private static final String TAG_CONNECTION = "connection";
    private static final String TAG_BROWSER = "browser";
    private static final String TAG_SHARES = "shares";

    private final SessionState session = new SessionState();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SmbRepository repository;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        CryptoHelper.init();

        if (!Python.isStarted()) {
            Python.start(new AndroidPlatform(this));
        }

        try {
            repository = SmbRepository.create(Python.getInstance());
        } catch (Exception e) {
            String detail = e.getMessage();
            if (e.getCause() != null && e.getCause().getMessage() != null) {
                detail = detail + "\n原因: " + e.getCause().getMessage();
            }
            showError("Python 模块初始化失败:\n" + detail);
        }

        setContentView(R.layout.activity_main);
        checkPermissions();

        if (savedInstanceState == null) {
            showConnection();
        }

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (!handleBack()) {
                    finish();
                }
            }
        });
    }

    // ------------------------------------------------------------------
    // 供 Fragment 使用的宿主能力
    // ------------------------------------------------------------------

    public SmbRepository repository() {
        return repository;
    }

    public SessionState session() {
        return session;
    }

    public Handler ui() {
        return ui;
    }

    public void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    public void showError(String message) {
        if (isFinishing()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("错误")
                .setMessage(message)
                .setPositiveButton("确定", null)
                .show();
    }

    public void showConnection() {
        replace(new ConnectionFragment(), TAG_CONNECTION);
    }

    public void showShares() {
        session.setViewingShares(true);
        replace(new SharesFragment(), TAG_SHARES);
    }

    public void showBrowser() {
        session.setViewingShares(false);
        replace(new BrowserFragment(), TAG_BROWSER);
    }

    /** 断开连接后回到连接页。 */
    public void handleDisconnected() {
        session.reset();
        showConnection();
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private void replace(Fragment fragment, String tag) {
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.fragmentContainer, fragment, tag)
                .commitAllowingStateLoss();
    }

    private Fragment currentFragment() {
        return getSupportFragmentManager().findFragmentById(R.id.fragmentContainer);
    }

    /** @return true 表示已消费返回事件 */
    private boolean handleBack() {
        Fragment current = currentFragment();
        if (current instanceof BrowserFragment) {
            return ((BrowserFragment) current).handleBack();
        }
        if (current instanceof SharesFragment) {
            ((SharesFragment) current).disconnectAndReturn();
            return true;
        }
        return false;
    }

    private void checkPermissions() {
        List<String> missing = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.INTERNET)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.INTERNET);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_NETWORK_STATE)
                != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.ACCESS_NETWORK_STATE);
        }
        // 文件读写全部通过 SAF 或应用私有目录完成，无需任何存储权限
        if (!missing.isEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toArray(new String[0]),
                    PERMISSION_REQUEST_CODE);
        }
    }
}
