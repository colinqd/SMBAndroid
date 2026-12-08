package org.smbclient.app.security;

import java.security.GeneralSecurityException;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * 应用自身登录密码的哈希工具。
 *
 * 设计要点：
 * 1. 只存 PBKDF2 派生的哈希 + 随机盐，不存明文也不存可逆密文；
 * 2. 盐与哈希均用十六进制字符串表示，避开 Android / JVM 上 Base64 实现差异
 *    （android.util.Base64 在 JVM 单测里是 stub，java.util.Base64 需 API 26）；
 * 3. 比对使用常量时间算法，避免逐字节提前返回泄露信息；
 * 4. 纯 Java，不碰 Android API，可直接在 JVM 单测里验证。
 */
public final class PasswordHasher {

    /** 迭代次数。调高会更安全，但开机解锁会变慢。 */
    public static final int DEFAULT_ITERATIONS = 120000;

    private static final String ALGORITHM_SHA256 = "PBKDF2WithHmacSHA256";
    private static final String ALGORITHM_SHA1 = "PBKDF2WithHmacSHA1";
    private static final int KEY_BITS = 256;
    private static final int SALT_BYTES = 16;

    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private PasswordHasher() {
    }

    // ------------------------------------------------------------------
    // 盐与哈希
    // ------------------------------------------------------------------

    public static String newSalt() {
        byte[] salt = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(salt);
        return toHex(salt);
    }

    public static String hash(String password, String saltHex) {
        return hash(password, saltHex, DEFAULT_ITERATIONS);
    }

    public static String hash(String password, String saltHex, int iterations) {
        if (password == null) {
            throw new IllegalArgumentException("password 不能为空");
        }
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), fromHex(saltHex),
                    iterations, KEY_BITS);
            try {
                byte[] derived = factory().generateSecret(spec).getEncoded();
                return toHex(derived);
            } finally {
                spec.clearPassword();
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("无法计算密码哈希: " + e.getMessage(), e);
        }
    }

    public static boolean verify(String password, String saltHex, int iterations,
                                 String expectedHashHex) {
        if (password == null || saltHex == null || saltHex.isEmpty()
                || expectedHashHex == null || expectedHashHex.isEmpty()) {
            return false;
        }
        String actual;
        try {
            actual = hash(password, saltHex, iterations);
        } catch (RuntimeException e) {
            return false;
        }
        return constantTimeEquals(actual, expectedHashHex);
    }

    /** 等长字符串的常量时间比对。 */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }

    // ------------------------------------------------------------------
    // 输入校验（返回 null 表示通过，否则返回错误提示）
    // ------------------------------------------------------------------

    public static String validateUsername(String username) {
        if (username == null || username.trim().isEmpty()) {
            return "用户名不能为空";
        }
        String trimmed = username.trim();
        if (trimmed.length() > 32) {
            return "用户名最长 32 个字符";
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                return "用户名不能包含空格";
            }
        }
        return null;
    }

    public static String validatePassword(String password) {
        if (password == null || password.isEmpty()) {
            return "密码不能为空";
        }
        if (password.length() < 4) {
            return "密码至少 4 位";
        }
        if (password.length() > 128) {
            return "密码最长 128 位";
        }
        return null;
    }

    /** 校验两次输入是否一致（返回 null 表示通过）。 */
    public static String validateConfirmation(String password, String confirm) {
        if (password == null) {
            password = "";
        }
        if (confirm == null) {
            confirm = "";
        }
        if (!password.equals(confirm)) {
            return "两次输入的密码不一致";
        }
        return null;
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private static SecretKeyFactory factory() throws NoSuchAlgorithmException {
        try {
            return SecretKeyFactory.getInstance(ALGORITHM_SHA256);
        } catch (NoSuchAlgorithmException ignored) {
            // API 24/25 上可能没有 PBKDF2WithHmacSHA256
            return SecretKeyFactory.getInstance(ALGORITHM_SHA1);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    private static byte[] fromHex(String hex) {
        if (hex == null) {
            throw new IllegalArgumentException("salt 不能为空");
        }
        String value = hex.trim();
        if (value.isEmpty() || value.length() % 2 != 0) {
            throw new IllegalArgumentException("salt 格式无效");
        }
        byte[] out = new byte[value.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(value.charAt(i * 2), 16);
            int lo = Character.digit(value.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("salt 格式无效");
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }
}
