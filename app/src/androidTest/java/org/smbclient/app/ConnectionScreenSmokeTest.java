package org.smbclient.app;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import android.content.Context;
import android.widget.EditText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.smbclient.app.ui.LockFragment;

/**
 * 启动流程冒烟测试（L3 层，需真机或 arm64 模拟器）。
 *
 * 验证：
 * 1. 未设置凭据时首屏是解锁页的「首次设置」形态
 * 2. 设置凭据后能进入连接页
 * 3. 首屏不包含文件列表 / 共享列表
 */
@RunWith(AndroidJUnit4.class)
public class ConnectionScreenSmokeTest {

    /** 仪器测试专用假凭据，仅存活于测试进程内存，与任何真实账号无关。 */
    private static final String TEST_USER = "testuser";
    private static final String TEST_PASSWORD = "test-pass-0001";

    @Before
    public void resetCredentials() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        context.getSharedPreferences("app_credentials", Context.MODE_PRIVATE)
                .edit().clear().commit();
    }

    @Test
    public void launcherShowsLockScreenInSetupMode() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                if (!(activity.getSupportFragmentManager()
                        .findFragmentById(R.id.fragmentContainer) instanceof LockFragment)) {
                    throw new AssertionError("首屏必须是解锁页");
                }
            });

            onView(withId(R.id.btnUnlock)).check(matches(isDisplayed()));
            onView(withId(R.id.etLockPassword)).check(matches(isDisplayed()));
            onView(withId(R.id.tvLockHint))
                    .check(matches(withText("首次使用，请设置解锁用户名与密码")));
        }
    }

    @Test
    public void completingSetupEntersConnectionScreen() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.etLockUsername)).setText(TEST_USER);
                ((EditText) activity.findViewById(R.id.etLockPassword)).setText(TEST_PASSWORD);
                ((EditText) activity.findViewById(R.id.etLockConfirm)).setText(TEST_PASSWORD);
                activity.findViewById(R.id.btnUnlock).performClick();
            });

            onView(withId(R.id.etServerIp)).check(matches(isDisplayed()));
            onView(withId(R.id.etPort)).check(matches(isDisplayed()));
            onView(withId(R.id.btnConnect)).check(matches(isDisplayed()));
            onView(withId(R.id.tvStatus)).check(matches(withText("未连接")));
        }
    }

    @Test
    public void browserViewsAreNotShownOnStart() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                if (activity.findViewById(R.id.lvFiles) != null) {
                    throw new AssertionError("首屏不应包含文件列表");
                }
                if (activity.findViewById(R.id.lvShares) != null) {
                    throw new AssertionError("首屏不应包含共享列表");
                }
            });
        }
    }
}
