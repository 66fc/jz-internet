package com.jzteam.ledger.server.security;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * 手机号的落库加密。
 *
 * <p>手机号是「知道就能重置密码」的凭据，等价于半个密码，不能像用户名那样明文躺在库里。
 * 用 AES/GCM 加密，密钥从环境变量 {@code LEDGER_SECRET} 派生（SHA-256 拉成 128 位）。
 *
 * <p>开发环境缺少环境变量时使用仅供本地开发的密钥；生产环境缺少环境变量会拒绝启动。
 * 解密时兼容旧版开发密钥，避免配置新密钥后历史手机号密文无法读取。
 *
 * <p>存储格式 {@code Base64(iv || ciphertext || tag)}，每次加密随机 IV，同一号码两次入库也不同。
 */
public final class SecretBox {

    private static final String ENV_KEY = "LEDGER_SECRET";
    private static final String DEV_ONLY_KEY = "local-development-only-not-for-production";
    /** 兼容旧版本曾使用的开发密钥；只用于解密历史密文，不再用于新加密。 */
    private static final String LEGACY_DEV_KEY = "jz-ledger-dev-secret-2026";
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final SecretKeySpec KEY = deriveKey();
    /** 当前是否使用开发密钥；仅供诊断，不允许生产依赖该状态继续运行。 */
    private static final boolean USING_FALLBACK = isBlank(System.getenv(ENV_KEY));

    private SecretBox() {
    }

    /** 加密，null / 空串原样返回 */
    public static String seal(String plain) {
        if (isBlank(plain)) {
            return null;
        }
        try {
            byte[] iv = new byte[12];
            RANDOM.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, KEY, new GCMParameterSpec(128, iv));
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            byte[] out = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, out, 0, iv.length);
            System.arraycopy(ct, 0, out, iv.length, ct.length);
            return Base64.getEncoder().encodeToString(out);
        } catch (Exception e) {
            // 加密失败不该把明文写进库，直接失败让调用方回 500
            throw new IllegalStateException("手机号加密失败", e);
        }
    }

    /** 解密，失败返回 null（密钥换过、数据被改过都算失败，按「没绑」处理） */
    public static String open(String sealed) {
        if (isBlank(sealed)) {
            return null;
        }
        String plain = decrypt(sealed, KEY);
        if (plain != null) return plain;
        // 兼容此前源码内置的开发密钥。新写入的数据始终使用 LEDGER_SECRET / 开发专用新密钥。
        try {
            SecretKeySpec legacyKey = deriveKeyFrom(LEGACY_DEV_KEY);
            return decrypt(sealed, legacyKey);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static boolean usingFallbackKey() {
        return USING_FALLBACK;
    }

    private static SecretKeySpec deriveKey() {
        String raw = System.getenv(ENV_KEY);
        if (isBlank(raw)) {
            String profile = System.getenv("SPRING_PROFILES_ACTIVE");
            if (isBlank(profile)) profile = System.getenv("SPRING_PROFILE");
            if (isBlank(profile)) profile = System.getProperty("spring.profiles.active", "dev");
            if (profile != null && profile.toLowerCase(java.util.Locale.ROOT).contains("prod")) {
                throw new IllegalStateException("生产环境必须配置 LEDGER_SECRET，拒绝使用开发密钥启动");
            }
            raw = DEV_ONLY_KEY;
        }
        return deriveKeyFrom(raw);
    }

    private static SecretKeySpec deriveKeyFrom(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            return new SecretKeySpec(digest, "AES");
        } catch (Exception e) {
            throw new IllegalStateException("无法初始化加密密钥", e);
        }
    }

    private static String decrypt(String sealed, SecretKeySpec key) {
        try {
            byte[] all = Base64.getDecoder().decode(sealed);
            if (all.length <= 12) return null;
            byte[] iv = new byte[12];
            System.arraycopy(all, 0, iv, 0, 12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] plain = cipher.doFinal(all, 12, all.length - 12);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
