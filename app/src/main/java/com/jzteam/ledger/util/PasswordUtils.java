package com.jzteam.ledger.util;

import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * 本地账号的密码处理：随机盐 + PBKDF2-HMAC-SHA256，绝不保存明文。
 *
 * <h3>为什么不是单轮 SHA-256</h3>
 * 原来存的是 {@code SHA-256(salt + password)}，单轮无迭代。现代 GPU 每秒能算几十亿次
 * SHA-256，而密码只要求 ≥4 位——设备被 root、或有人拿到
 * {@code xiaozhangben_prefs.xml} 之后，弱密码几分钟就能穷举出来，账号形同虚设。
 *
 * <p>改成 {@code PBKDF2WithHmacSHA256} + 10 万次迭代后，单次校验约几十毫秒
 * （用户完全感知不到），但暴力破解成本直接抬高了 5 个数量级。
 *
 * <h3>老账号怎么迁移</h3>
 * 登录时先用新算法算，不匹配再退回旧算法试一次：靠旧算法通过就说明这是老账号，
 * 立刻用新算法重算并覆盖（见 {@link Prefs#login}），实现「下次登录成功时自动升级」
 * 的平滑迁移——用户无感，也不用强制重设密码。
 *
 * <p>存的是 {@code hash = PBKDF2(password, salt, 100000, 256)}，登录时用同样方式
 * 算一遍比对。盐让两个相同密码得到不同哈希，避免「撞库」式反查。
 */
public final class PasswordUtils {

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int SALT_BYTES = 16;

    /** PBKDF2 迭代次数：10 万次是 OWASP 对 PBKDF2-HMAC-SHA256 的推荐下限 */
    private static final int ITERATIONS = 100_000;
    /** 派生密钥长度（位） */
    private static final int KEY_BITS = 256;

    /**
     * 全局复用一个 SecureRandom：它内部有种子池，每次 {@code new} 一遍既浪费
     * 初始化开销，在某些 ROM 上还可能重复从系统熵源取种。
     * SecureRandom 本身是线程安全的。
     */
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordUtils() {
    }

    /** 生成 16 字节随机盐，转成 32 位十六进制字符串 */
    public static String newSalt() {
        byte[] bytes = new byte[SALT_BYTES];
        RANDOM.nextBytes(bytes);
        return toHex(bytes);
    }

    /**
     * 计算密码哈希（新版 PBKDF2）。
     * <p>
     * 耗时操作（10 万次迭代约几十毫秒），调用方应放在子线程或可接受短暂等待的场合。
     */
    public static String hash(String password, String salt) {
        if (password == null || salt == null) {
            throw new IllegalArgumentException("password/salt 不能为 null");
        }
        // PBEKeySpec 用 char[] 持有密码，finally 里清零，避免密码在堆里多留一份
        PBEKeySpec spec = new PBEKeySpec(password.toCharArray(),
                salt.getBytes(UTF8), ITERATIONS, KEY_BITS);
        try {
            SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return toHex(factory.generateSecret(spec).getEncoded());
        } catch (NoSuchAlgorithmException e) {
            // Android 与标准 JVM 都提供 PBKDF2WithHmacSHA256（低版本由 BouncyCastle 兜底），
            // 理论上不会到这里
            throw new IllegalStateException("PBKDF2WithHmacSHA256 not available", e);
        } catch (InvalidKeySpecException e) {
            throw new IllegalStateException("PBKDF2 key spec invalid", e);
        } finally {
            spec.clearPassword();
        }
    }

    /** 旧版单轮 SHA-256(盐 + 密码)，仅用于校验并迁移老账号 */
    private static String legacyHash(String password, String salt) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt.getBytes(UTF8));
            return toHex(md.digest(password.getBytes(UTF8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    /**
     * 校验密码是否匹配已存的哈希，并区分这次是靠新算法还是旧算法通过的。
     * <p>
     * 新旧哈希都是 64 位十六进制（SHA-256 与 PBKDF2-256 都是 32 字节），
     * 靠长度区分不了，所以两套都算一遍——顺带也避免了通过响应时间
     * 探测「这个账号是不是老格式」。
     *
     * @return 匹配结果；{@link Match#OK_LEGACY} 表示需要调用方重算并覆盖
     */
    public static Match verify(String password, String salt, String expectedHash) {
        if (password == null || salt == null || expectedHash == null) {
            return Match.FAIL;
        }
        if (constantTimeEquals(hash(password, salt), expectedHash)) {
            return Match.OK_CURRENT;
        }
        if (constantTimeEquals(legacyHash(password, salt), expectedHash)) {
            return Match.OK_LEGACY;
        }
        return Match.FAIL;
    }

    /** 校验密码是否匹配已存的哈希（不关心新旧算法） */
    public static boolean matches(String password, String salt, String expectedHash) {
        return verify(password, salt, expectedHash) != Match.FAIL;
    }

    /** 校验结果：区分「靠新算法通过」「靠旧算法通过（需迁移）」「不匹配」 */
    public enum Match {
        /** 新算法（PBKDF2）校验通过 */
        OK_CURRENT,
        /** 旧算法（单轮 SHA-256）校验通过，调用方应立即重算并覆盖 */
        OK_LEGACY,
        /** 密码不对 */
        FAIL
    }

    /**
     * 常量时间比较，避免通过响应时间逐字节猜哈希（时序侧信道）。
     * <p>
     * 原来用 {@code equalsIgnoreCase}，会在第一个不匹配字符处提前返回，
     * 攻击者理论上能靠耗时差异逐位试出来。
     */
    private static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        byte[] x = a.getBytes(UTF8);
        byte[] y = b.getBytes(UTF8);
        // 长度不同直接判失败，但仍然跑完整个循环，避免长度差异本身泄露时序信息
        int result = x.length ^ y.length;
        if (y.length == 0) {
            // b 是空串：一个字节都没得比，直接按长度差判不相等。
            // 这里必须提前返回：下面的 y[i % y.length] 会取模成 0，越界取 y[0] 直接抛
            // ArrayIndexOutOfBoundsException——存的用户数据一旦损坏，登录就会崩。
            return result == 0;
        }
        for (int i = 0; i < x.length; i++) {
            result |= x[i] ^ y[i % y.length];
        }
        return result == 0;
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
