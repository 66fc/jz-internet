package com.jzteam.ledger.server.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 登录令牌摘要。
 *
 * <p>数据库只存 SHA-256(token)，不存原始令牌；客户端拿到的是原始令牌。
 * 即使数据库被拖走，攻击者也不能直接把 user_token 表里的值拿来当 Bearer token。
 * 令牌本身是 32 位随机 UUID（128 bit），不需要再加盐或慢哈希。</p>
 */
public final class TokenHash {

    private TokenHash() {
    }

    public static String hash(String raw) {
        if (raw == null) {
            return "";
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
