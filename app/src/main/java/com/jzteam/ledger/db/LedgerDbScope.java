package com.jzteam.ledger.db;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * 本地数据库作用域：同一个账号始终落到同一个 SQLite 文件。
 *
 * <p>用用户名而不是云端 userId 作为作用域，原因是离线登录时只有用户名、
 * 没有云端 id；同一个账号后来联网登录不能因此换一份空库。用户名本身不直接
 * 出现在文件名里，避免中文/特殊字符导致路径问题，也避免文件名泄露账号名。</p>
 */
public final class LedgerDbScope {

    private LedgerDbScope() {
    }

    /** 空用户名返回空串，表示当前没有可用的账本作用域（未登录）。 */
    public static String keyFor(String username) {
        String name = username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty()) {
            return "";
        }
        return "u_" + sha256Hex(name).substring(0, 24);
    }

    /** 用于数据库文件名，短且稳定。 */
    public static String shortHash(String scope) {
        return sha256Hex(scope == null ? "" : scope).substring(0, 16);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            // SHA-256 在 Android/Java 上必然存在；真出现异常时退回长度受限的稳定值，
            // 不能返回空串，否则所有账号会挤到同一个库里。
            return Integer.toHexString(value.hashCode());
        }
    }
}
