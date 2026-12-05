package com.jzteam.ledger.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 密码哈希的回归测试。
 * <p>
 * 覆盖两个最容易出错的点：
 * <ul>
 *   <li>PBKDF2 与旧版单轮 SHA-256 的**平滑迁移**——老账号必须还能登录，
 *       且登录后被升级成新算法</li>
 *   <li>常量时间比较不能因为长度不同而漏判</li>
 * </ul>
 */
public class PasswordUtilsTest {

    /** 复现旧版算法，用来造「老账号」数据 */
    private static String legacyHash(String password, String salt) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(salt.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest(password.getBytes(StandardCharsets.UTF_8))) {
            int v = b & 0xFF;
            if (v < 16) {
                sb.append('0');
            }
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    // ---------------- 盐 ----------------

    @Test
    public void newSalt_长度固定32位十六进制() {
        assertEquals(32, PasswordUtils.newSalt().length());
    }

    @Test
    public void newSalt_每次都不同() {
        // 盐重复就等于没有盐：两个相同密码会得到相同哈希，可以撞库反查
        assertNotEquals(PasswordUtils.newSalt(), PasswordUtils.newSalt());
    }

    // ---------------- 新算法 ----------------

    @Test
    public void hash_长度固定64位十六进制() {
        String h = PasswordUtils.hash("secret123", PasswordUtils.newSalt());
        assertEquals(64, h.length());
    }

    @Test
    public void hash_同密码不同盐得到不同哈希() {
        String h1 = PasswordUtils.hash("secret123", PasswordUtils.newSalt());
        String h2 = PasswordUtils.hash("secret123", PasswordUtils.newSalt());
        assertNotEquals(h1, h2);
    }

    @Test
    public void verify_新算法正确密码() {
        String salt = PasswordUtils.newSalt();
        String h = PasswordUtils.hash("secret123", salt);
        assertEquals(PasswordUtils.Match.OK_CURRENT, PasswordUtils.verify("secret123", salt, h));
    }

    @Test
    public void verify_新算法错误密码() {
        String salt = PasswordUtils.newSalt();
        String h = PasswordUtils.hash("secret123", salt);
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify("wrong", salt, h));
    }

    @Test
    public void verify_大小写敏感() {
        // 哈希是十六进制小写，比较时不区分大小写；但密码本身必须区分
        String salt = PasswordUtils.newSalt();
        String h = PasswordUtils.hash("Secret123", salt);
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify("secret123", salt, h));
    }

    // ---------------- 老账号迁移（关键路径） ----------------

    @Test
    public void verify_老账号正确密码标记为需迁移() throws Exception {
        String salt = PasswordUtils.newSalt();
        String legacy = legacyHash("oldpass", salt);
        // 必须能通过校验，否则老用户全部登不进去
        assertEquals(PasswordUtils.Match.OK_LEGACY,
                PasswordUtils.verify("oldpass", salt, legacy));
    }

    @Test
    public void verify_老账号错误密码仍然拒绝() throws Exception {
        String salt = PasswordUtils.newSalt();
        String legacy = legacyHash("oldpass", salt);
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify("nope", salt, legacy));
    }

    @Test
    public void 迁移后旧哈希不再匹配() throws Exception {
        // 模拟 Prefs.login 的迁移：旧算法通过后换新盐重算
        String oldSalt = PasswordUtils.newSalt();
        String oldHash = legacyHash("oldpass", oldSalt);
        assertEquals(PasswordUtils.Match.OK_LEGACY,
                PasswordUtils.verify("oldpass", oldSalt, oldHash));

        String newSalt = PasswordUtils.newSalt();
        String newHash = PasswordUtils.hash("oldpass", newSalt);

        // 迁移后走新算法，不再需要旧算法兜底
        assertEquals(PasswordUtils.Match.OK_CURRENT,
                PasswordUtils.verify("oldpass", newSalt, newHash));
        // 新哈希不会被误判成「老格式」
        assertNotEquals(PasswordUtils.Match.OK_LEGACY,
                PasswordUtils.verify("oldpass", newSalt, newHash));
    }

    // ---------------- 边界与防护 ----------------

    @Test
    public void verify_null参数返回FAIL() {
        String salt = PasswordUtils.newSalt();
        String h = PasswordUtils.hash("secret123", salt);
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify(null, salt, h));
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify("secret123", null, h));
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify("secret123", salt, null));
    }

    @Test
    public void verify_长度不同的哈希不会误判通过() {
        // 常量时间比较不能因为长度不同而漏判
        String salt = PasswordUtils.newSalt();
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify("secret123", salt, "abc"));
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify("secret123", salt, ""));
    }

    @Test
    public void matches_兼容旧接口() {
        String salt = PasswordUtils.newSalt();
        String h = PasswordUtils.hash("secret123", salt);
        assertTrue(PasswordUtils.matches("secret123", salt, h));
        assertTrue(!PasswordUtils.matches("wrong", salt, h));
    }

    @Test
    public void hash_中文与特殊字符密码() {
        String salt = PasswordUtils.newSalt();
        String pwd = "密码🔒!@#$%^&*()";
        String h = PasswordUtils.hash(pwd, salt);
        assertNotNull(h);
        assertEquals(PasswordUtils.Match.OK_CURRENT, PasswordUtils.verify(pwd, salt, h));
    }

    @Test
    public void hash_空密码也能算但不推荐() {
        // 长度校验在 LoginActivity，这里只保证不崩
        String salt = PasswordUtils.newSalt();
        String h = PasswordUtils.hash("", salt);
        assertEquals(64, h.length());
    }

    @Test
    public void hash_不泄露明文() {
        String salt = PasswordUtils.newSalt();
        String h = PasswordUtils.hash("secret123", salt);
        // 哈希里绝不能出现明文片段
        assertTrue(!h.contains("secret"));
        // 注意：不能断言哈希里没有 "123"——十六进制串里出现 "123" 的概率约 1.5%，
        // 那样写就是个会随机红的假失败。改成断言「格式是 64 位小写十六进制」。
        assertTrue("应为 64 位小写十六进制，实际: " + h, h.matches("[0-9a-f]{64}"));
    }

    @Test
    public void verify_存储的哈希为空串时判失败而不是崩溃() {
        // 存的数据一旦损坏（哈希为空），登录不能直接崩——
        // 原来的常量时间比较里 y[i % y.length] 会越界取 y[0]
        String salt = PasswordUtils.newSalt();
        assertEquals(PasswordUtils.Match.FAIL, PasswordUtils.verify("secret123", salt, ""));
    }
}
