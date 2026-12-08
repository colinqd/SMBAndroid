package org.smbclient.app;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * 启动后的第一屏冒烟测试（L3 层，需真机或 arm64 模拟器）。
 *
 * 这一层不验证 SMB 协议本身，只保证：
 * 1. Activity 能启动（含 Chaquopy Python 初始化不崩溃）
 * 2. 首屏是连接页，关键输入框可见
 * 3. 浏览页与共享页初始不可见
 */
@RunWith(AndroidJUnit4.class)
public class ConnectionScreenSmokeTest {

    @Test
    public void launcherShowsConnectionScreen() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                // 首屏必须落在连接页
                if (activity.getSupportFragmentManager().findFragmentById(R.id.fragmentContainer)
                        == null) {
                    throw new AssertionError("容器内没有 Fragment，首屏未加载");
                }
            });

            onView(withId(R.id.etServerIp)).check(matches(isDisplayed()));
            onView(withId(R.id.etPort)).check(matches(isDisplayed()));
            onView(withId(R.id.etUsername)).check(matches(isDisplayed()));
            onView(withId(R.id.etPassword)).check(matches(isDisplayed()));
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
