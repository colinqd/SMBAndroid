package org.smbclient.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Android Keystore + AES-256-GCM 加解密工具。
 *
 * 失败语义（v2.1 起）：加密/解密失败一律抛出 IllegalStateException，
 * 不再返回空串。返回空串会让调用方把「失败」当成「空密码」写入磁盘，
 * 从而永久丢失用户密码。
 */
public class CryptoHelper {

    /** 密文前缀，与 settings.py 中的 ENCRYPTED_PREFIX 保持一致。 */
    public static final String ENCRYPTED_PREFIX = "enc:v1:";

    private static final String KEY_ALIAS = "smb_client_key";
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int TAG_LENGTH_BIT = 128;
    private static final int IV_LENGTH_BYTE = 12;

    private static KeyStore keyStore;
    private static boolean initialized = false;

    public static synchronized void init() {
        if (initialized) return;

        try {
            keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
            keyStore.load(null);

            if (!keyStore.containsAlias(KEY_ALIAS)) {
                createKey();
            }
            initialized = true;
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void createKey() throws Exception {
        KeyGenerator keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);

        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build();

        keyGenerator.init(spec);
        keyGenerator.generateKey();
    }

    private static SecretKey getSecretKey() {
        init();
        if (keyStore == null) {
            throw new IllegalStateException("AndroidKeyStore 不可用");
        }
        try {
            KeyStore.SecretKeyEntry entry = (KeyStore.SecretKeyEntry) keyStore.getEntry(KEY_ALIAS, null);
            if (entry == null) {
                throw new IllegalStateException("密钥不存在: " + KEY_ALIAS);
            }
            return entry.getSecretKey();
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("读取密钥失败: " + e.getMessage(), e);
        }
    }

    /**
     * 加密明文。
     *
     * @return Base64(IV || ciphertext)，不带 enc:v1: 前缀（前缀由 Python 侧统一添加）
     * @throws IllegalStateException 加密不可用或失败时
     */
    public static String encrypt(String plainText) {
        if (plainText == null || plainText.isEmpty()) {
            return "";
        }

        try {
            SecretKey secretKey = getSecretKey();

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, secretKey);

            byte[] iv = cipher.getIV();
            byte[] encrypted = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));

            byte[] combined = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);

            String result = Base64.encodeToString(combined, Base64.NO_WRAP);
            if (result.isEmpty()) {
                throw new IllegalStateException("加密结果为空");
            }
            return result;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("加密失败: " + e.getMessage(), e);
        }
    }

    /**
     * 解密密文。
     *
     * @param encryptedText 可带 enc:v1: 前缀
     * @throws IllegalStateException 解密失败时（而不是返回空串）
     */
    public static String decrypt(String encryptedText) {
        if (encryptedText == null || encryptedText.isEmpty()) {
            return "";
        }

        String payload = encryptedText;
        if (payload.startsWith(ENCRYPTED_PREFIX)) {
            payload = payload.substring(ENCRYPTED_PREFIX.length());
        }

        try {
            byte[] combined = Base64.decode(payload, Base64.NO_WRAP);

            if (combined.length <= IV_LENGTH_BYTE) {
                throw new IllegalStateException("密文长度非法: " + combined.length);
            }

            byte[] iv = new byte[IV_LENGTH_BYTE];
            byte[] encrypted = new byte[combined.length - IV_LENGTH_BYTE];
            System.arraycopy(combined, 0, iv, 0, IV_LENGTH_BYTE);
            System.arraycopy(combined, IV_LENGTH_BYTE, encrypted, 0, encrypted.length);

            SecretKey secretKey = getSecretKey();

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            GCMParameterSpec spec = new GCMParameterSpec(TAG_LENGTH_BIT, iv);
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec);

            byte[] decrypted = cipher.doFinal(encrypted);
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("解密失败: " + e.getMessage(), e);
        }
    }

    /** 仅当前缀存在时才认为是密文，不再猜测 Base64 长度。 */
    public static boolean isEncrypted(String text) {
        return text != null && text.startsWith(ENCRYPTED_PREFIX);
    }
}
