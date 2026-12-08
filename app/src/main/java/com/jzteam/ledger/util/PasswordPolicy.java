package com.jzteam.ledger.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;

/**
 * 密码强度校验：规则与服务端 {@code PasswordPolicy} 保持一致。
 *
 * <p>为什么客户端也要校验一遍：服务端是最终防线，但只在提交后才告诉用户"密码太弱"，
 * 用户得回来改一遍。这里在输入时就实时提示，省掉一次往返。
 *
 * <p>⚠️ 客户端校验只是体验优化，<b>不能替代服务端校验</b>——攻击者可以绕开 App
 * 直接调接口。所以服务端那份才是真正生效的。
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    public static final int MAX_LENGTH = 64;
    private static final int MIN_CATEGORIES = 3;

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

    /** 不合格项列表，空表示合格。用于输入框下方的实时提示 */
    public static List<String> check(String password, String username) {
        List<String> problems = new ArrayList<>();
        if (password == null || password.isEmpty()) {
            return problems;
        }
        if (password.length() < MIN_LENGTH) {
            problems.add("至少 " + MIN_LENGTH + " 位（还差 " + (MIN_LENGTH - password.length()) + " 位）");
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
            problems.add("大写、小写、数字、符号至少 " + MIN_CATEGORIES + " 类（当前 " + categories + " 类）");
        }

        int repeat = 1;
        for (int i = 1; i < password.length(); i++) {
            if (password.charAt(i) == password.charAt(i - 1)) {
                repeat++;
                if (repeat >= 4) {
                    problems.add("不能有 4 个以上连续相同字符");
                    break;
                }
            } else {
                repeat = 1;
            }
        }

        String lower = password.toLowerCase(Locale.ROOT);
        if (WEAK.contains(lower)) {
            problems.add("这是常见弱密码");
        }
        if (username != null && username.trim().length() >= 3
                && lower.contains(username.trim().toLowerCase(Locale.ROOT))) {
            problems.add("不能包含用户名");
        }
        return problems;
    }

    /** 密码是否合格 */
    public static boolean isStrong(String password, String username) {
        return check(password, username).isEmpty();
    }
}
