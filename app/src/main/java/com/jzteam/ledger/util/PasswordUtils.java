package com.jzteam.ledger.util;

import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * 本地账号的密码处理：随机盐 + SHA-256，绝不保存明文。
 *
 * 存的是 hash = SHA-256(salt + password)，登录时用同样方式算一遍比对。
 * 盐让两个相同密码得到不同哈希，避免“撞库”式反查。
 */
public final class PasswordUtils {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int SALT_BYTES = 16;

    private PasswordUtils() {
    }

    /** 生成 16 字节随机盐，转成 32 位十六进制字符串 */
    public static String newSalt() {
        byte[] bytes = new byte[SALT_BYTES];
        new SecureRandom().nextBytes(bytes);
        return toHex(bytes);
    }

    /** 计算 SHA-256(盐 + 密码) */
    public static String hash(String password, String salt) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt.getBytes(UTF8));
            return toHex(md.digest(password.getBytes(UTF8)));
        } catch (NoSuchAlgorithmException e) {
            // Android 与标准 JVM 都保证有 SHA-256，理论上不会到这里
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /** 校验密码是否匹配已存的哈希 */
    public static boolean matches(String password, String salt, String expectedHash) {
        if (salt == null || expectedHash == null) {
            return false;
        }
        return hash(password, salt).equalsIgnoreCase(expectedHash);
    }

    private static String toHex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            int v = b & 0xFF;
            if (v < 16) {
                sb.append('0');
            }
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }
}
