package org.smbclient.app.security;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 应用解锁凭据的本地存储。
 *
 * 只保存用户名、盐、迭代次数与 PBKDF2 哈希，不保存明文密码。
 * 数据落在应用私有 SharedPreferences 里，不会进入代码仓库。
 */
public final class AppCredentialsStore {

    private static final String PREFS_NAME = "app_credentials";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_SALT = "salt";
    private static final String KEY_HASH = "hash";
    private static final String KEY_ITERATIONS = "iterations";

    private final SharedPreferences prefs;

    public AppCredentialsStore(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 是否已经设置过解锁凭据。未设置时应引导用户首次设置。 */
    public boolean isConfigured() {
        return !prefs.getString(KEY_USERNAME, "").isEmpty()
                && !prefs.getString(KEY_SALT, "").isEmpty()
                && !prefs.getString(KEY_HASH, "").isEmpty();
    }

    public String username() {
        return prefs.getString(KEY_USERNAME, "");
    }

    /** 仅校验密码（解锁页用）。 */
    public boolean verifyPassword(String password) {
        if (!isConfigured()) {
            return false;
        }
        return PasswordHasher.verify(
                password,
                prefs.getString(KEY_SALT, ""),
                prefs.getInt(KEY_ITERATIONS, PasswordHasher.DEFAULT_ITERATIONS),
                prefs.getString(KEY_HASH, ""));
    }

    /** 校验用户名 + 密码。 */
    public boolean verify(String username, String password) {
        String stored = username();
        if (stored.isEmpty() || !stored.equals(username == null ? "" : username.trim())) {
            return false;
        }
        return verifyPassword(password);
    }

    /** 首次设置或整体重置：同时写入用户名与密码。 */
    public void save(String username, String password) {
        String name = username == null ? "" : username.trim();
        String pwd = password == null ? "" : password;
        if (PasswordHasher.validateUsername(name) != null) {
            throw new IllegalArgumentException(PasswordHasher.validateUsername(name));
        }
        if (PasswordHasher.validatePassword(pwd) != null) {
            throw new IllegalArgumentException(PasswordHasher.validatePassword(pwd));
        }
        String salt = PasswordHasher.newSalt();
        prefs.edit()
                .putString(KEY_USERNAME, name)
                .putString(KEY_SALT, salt)
                .putInt(KEY_ITERATIONS, PasswordHasher.DEFAULT_ITERATIONS)
                .putString(KEY_HASH, PasswordHasher.hash(pwd, salt))
                .apply();
    }

    /** 只改用户名，保留原密码哈希与盐。 */
    public void updateUsername(String username) {
        String name = username == null ? "" : username.trim();
        String error = PasswordHasher.validateUsername(name);
        if (error != null) {
            throw new IllegalArgumentException(error);
        }
        prefs.edit().putString(KEY_USERNAME, name).apply();
    }
}
