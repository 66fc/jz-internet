package com.jzteam.ledger.util;

import android.content.Context;
import android.os.Build;
import android.security.KeyPairGeneratorSpec;
import android.util.Base64;
import android.util.Log;

import androidx.annotation.RequiresApi;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Date;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.security.auth.x500.X500Principal;

/**
 * 客户端令牌保险箱：用 Android Keystore 里不可导出的密钥加密 SharedPreferences 中的令牌。
 *
 * <p>API 23+ 用 AES/GCM；API 21~22 用 AndroidKeyStore 的 RSA 密钥加密（兼容老设备）。
 * Keystore 不可用时返回 null，调用方退回旧行为而不是崩溃；下次登录会重新尝试加密。</p>
 *
 * <p>API 23 才有的类全部隔离在 {@link Api23} 里，避免 API 21/22 在类校验阶段
 * 因为找不到 KeyGenParameterSpec / KeyProperties 而直接失败。</p>
 */
public final class SecureTokenStore {

    private static final String TAG = "SecureTokenStore";
    private static final String AES_ALIAS = "ledger_token_aes_v1";
    private static final String RSA_ALIAS = "ledger_token_rsa_v1";
    private static final String PREFIX_AES = "v1:";
    private static final String PREFIX_RSA = "v1r:";

    private SecureTokenStore() {
    }

    public static boolean isEncrypted(String value) {
        return value != null && (value.startsWith(PREFIX_AES) || value.startsWith(PREFIX_RSA));
    }

    /** 加密失败返回 null，由调用方决定是否保留旧格式。 */
    public static String encrypt(Context context, String plain) {
        if (plain == null || plain.isEmpty()) {
            return null;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                return Api23.encrypt(plain);
            }
            PublicKey key = getOrCreateRsaKey(context).getPublic();
            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return PREFIX_RSA + Base64.encodeToString(body, Base64.NO_WRAP);
        } catch (Exception e) {
            Log.w(TAG, "令牌加密失败: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** 解密失败返回 null（例如用户改了锁屏导致密钥失效），调用方应视为未登录。 */
    public static String decrypt(Context context, String stored) {
        if (stored == null || !isEncrypted(stored)) {
            return null;
        }
        try {
            if (stored.startsWith(PREFIX_AES)) {
                // API 21/22 不可能生成 v1:，但备份恢复等场景可能带来；
                // 没有 AES 密钥就直接视为不可解析，让用户重新登录。
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                    return null;
                }
                return Api23.decrypt(stored.substring(PREFIX_AES.length()));
            }
            byte[] body = Base64.decode(stored.substring(PREFIX_RSA.length()), Base64.NO_WRAP);
            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateRsaKey(context).getPrivate());
            return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.w(TAG, "令牌解密失败: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** API 21/22 的 RSA 分支；API 23+ 走 {@link Api23#getOrCreateRsaKey()}。 */
    private static KeyPair getOrCreateRsaKey(Context context) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry entry = ks.getEntry(RSA_ALIAS, null);
        if (entry instanceof KeyStore.PrivateKeyEntry) {
            KeyStore.PrivateKeyEntry p = (KeyStore.PrivateKeyEntry) entry;
            return new KeyPair(p.getCertificate().getPublicKey(), p.getPrivateKey());
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Api23.createRsaKey();
        }
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
        kpg.initialize(new KeyPairGeneratorSpec.Builder(context)
                .setAlias(RSA_ALIAS)
                .setKeySize(2048)
                .setSubject(new X500Principal("CN=ledger-token"))
                .setSerialNumber(BigInteger.ONE)
                .setStartDate(new Date(0))
                .setEndDate(new Date(4102444800000L))
                .build());
        kpg.generateKeyPair();
        KeyStore.PrivateKeyEntry p = (KeyStore.PrivateKeyEntry) ks.getEntry(RSA_ALIAS, null);
        return new KeyPair(p.getCertificate().getPublicKey(), p.getPrivateKey());
    }

    /**
     * API 23+ 专用实现。外层类只在 SDK_INT >= M 时调用，API 21/22 不会加载这个嵌套类。
     */
    @RequiresApi(Build.VERSION_CODES.M)
    private static final class Api23 {

        private Api23() {
        }

        static String encrypt(String plain) throws Exception {
            SecretKey key = getOrCreateAesKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] iv = cipher.getIV();
            byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(iv.length);
            out.write(iv);
            out.write(body);
            return PREFIX_AES + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        }

        static String decrypt(String base64) throws Exception {
            byte[] all = Base64.decode(base64, Base64.NO_WRAP);
            int ivLen = all[0] & 0xff;
            if (ivLen <= 0 || ivLen > 32 || all.length <= ivLen + 1) {
                return null;
            }
            byte[] iv = new byte[ivLen];
            byte[] body = new byte[all.length - 1 - ivLen];
            System.arraycopy(all, 1, iv, 0, ivLen);
            System.arraycopy(all, 1 + ivLen, body, 0, body.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateAesKey(),
                    new javax.crypto.spec.GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
        }

        static KeyPair createRsaKey() throws Exception {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA", "AndroidKeyStore");
            kpg.initialize(new android.security.keystore.KeyGenParameterSpec.Builder(
                    RSA_ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT
                            | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(2048)
                    .setDigests(android.security.keystore.KeyProperties.DIGEST_SHA256)
                    .setEncryptionPaddings(
                            android.security.keystore.KeyProperties.ENCRYPTION_PADDING_RSA_PKCS1)
                    .build());
            kpg.generateKeyPair();
            KeyStore.PrivateKeyEntry p = (KeyStore.PrivateKeyEntry) ks.getEntry(RSA_ALIAS, null);
            return new KeyPair(p.getCertificate().getPublicKey(), p.getPrivateKey());
        }

        private static SecretKey getOrCreateAesKey() throws Exception {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            KeyStore.Entry entry = ks.getEntry(AES_ALIAS, null);
            if (entry instanceof KeyStore.SecretKeyEntry) {
                return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
            }
            javax.crypto.KeyGenerator kg = javax.crypto.KeyGenerator.getInstance(
                    android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
                    "AndroidKeyStore");
            kg.init(new android.security.keystore.KeyGenParameterSpec.Builder(
                    AES_ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT
                            | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(
                            android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            return kg.generateKey();
        }
    }
}
