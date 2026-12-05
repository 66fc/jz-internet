package com.jzteam.ledger.server.auth;

import com.jzteam.ledger.server.web.ApiException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 密码强度校验：注册和改密共用同一套规则。
 *
 * <h3>为什么要有</h3>
 * 之前只要 4 位就能注册，等于允许用户用 "1234"、"abcd" 这种一猜就中的密码。
 * 服务端已经有限流（每账号每分钟 10 次），但限流只是拖慢爆破速度，
 * 弱密码在几轮内就会被跑出来。真正治本的是让密码本身就猜不动。
 *
 * <h3>规则</h3>
 * <ul>
 *   <li>长度 8~64 位：太短没有熵，太长会让 BCrypt 变慢（BCrypt 只用前 72 字节）</li>
 *   <li>至少包含大写、小写、数字、符号中的 3 类</li>
 *   <li>不能是常见弱密码（不管大小写）</li>
 *   <li>不能包含用户名（防止 "leotest123" 这种一猜就中的）</li>
 *   <li>不能是 3 个以上连续相同字符（"aaaa"、"1111"）</li>
 * </ul>
 *
 * <h3>为什么不做「必须含符号」这类更严的规则</h3>
 * 规则越死板，用户越倾向于用 "Password1!" 这种满足规则但依然很好猜的密码，
 * 或者把密码写在便签上。这里取「3 类字符 + 长度 8」这个平衡点。
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 64;
    /** 四类字符里至少命中几类 */
    private static final int MIN_CATEGORIES = 3;

    /**
     * 常见弱密码黑名单。数量不多但覆盖了实际爆破时命中率最高的那批，
     * 全部小写比较，不区分大小写。
     */
    private static final Set<String> WEAK = new HashSet<>(Arrays.asList(
            "12345678", "123456789", "1234567890", "11111111", "00000000",
            "password", "password1", "passw0rd", "qwertyui", "qwerty123",
            "abcd1234", "abcdefgh", "iloveyou", "admin123", "admin888",
            "root1234", "test1234", "welcome1", "letmein1", "dragon12",
            "monkey12", "abc12345", "a1234567", "1234abcd", "qaz12345",
            "woaini12", "woaini123", "88888888", "66666666", "1qaz2wsx",
            "qwer1234", "asdf1234", "zxcv1234", "p@ssw0rd", "password123"
    ));

    private PasswordPolicy() {
    }

    /**
     * 校验密码，不合格直接抛 400，message 里说清缺什么——用户能照着改，
     * 而不是只看到一句"密码太弱"。
     *
     * @param password 待校验密码
     * @param username 用户名，用于拦掉"用户名+数字"这类密码；可为 null
     */
    public static void requireStrong(String password, String username) {
        List<String> problems = check(password, username);
        if (!problems.isEmpty()) {
            throw new ApiException(400, "密码强度不够：" + String.join("；", problems));
        }
    }

    /**
     * 返回所有不满足的项，空列表表示合格。给需要展示逐项提示的场景用。
     */
    public static List<String> check(String password, String username) {
        List<String> problems = new ArrayList<>();
        if (password == null || password.isEmpty()) {
            problems.add("不能为空");
            return problems;
        }
        if (password.length() < MIN_LENGTH) {
            problems.add("至少 " + MIN_LENGTH + " 位（当前 " + password.length() + " 位）");
        }
        if (password.length() > MAX_LENGTH) {
            problems.add("最多 " + MAX_LENGTH + " 位");
        }

        int categories = 0;
        boolean hasUpper = false, hasLower = false, hasDigit = false, hasSymbol = false;
        for (int i = 0; i < password.length(); i++) {
            char c = password.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                hasUpper = true;
            } else if (c >= 'a' && c <= 'z') {
                hasLower = true;
            } else if (c >= '0' && c <= '9') {
                hasDigit = true;
            } else {
                hasSymbol = true;
            }
        }
        if (hasUpper) categories++;
        if (hasLower) categories++;
        if (hasDigit) categories++;
        if (hasSymbol) categories++;
        if (categories < MIN_CATEGORIES) {
            problems.add("需要大写字母、小写字母、数字、符号中的至少 " + MIN_CATEGORIES + " 类"
                    + "（当前 " + categories + " 类）");
        }

        // 连续相同字符：aaa、1111 这类虽然长度够但熵极低
        int repeat = 1;
        for (int i = 1; i < password.length(); i++) {
            if (password.charAt(i) == password.charAt(i - 1)) {
                repeat++;
                if (repeat >= 4) {
                    problems.add("不能有 4 个以上连续相同的字符");
                    break;
                }
            } else {
                repeat = 1;
            }
        }

        String lower = password.toLowerCase();
        if (WEAK.contains(lower)) {
            problems.add("这是常见弱密码，换一个");
        }

        if (username != null && !username.trim().isEmpty()) {
            String u = username.trim().toLowerCase();
            if (u.length() >= 3 && lower.contains(u)) {
                problems.add("不能包含用户名");
            }
        }
        return problems;
    }
}
