package com.jzteam.ledger.util;

import java.util.regex.Pattern;

/**
 * 手机号格式校验，和服务端 {@code AuthService.PHONE} 同一条规则：
 * 1 开头、第二位 3~9、共 11 位。
 *
 * <p>客户端先拦一遍只是省一次注定失败的请求，真正说了算的还是服务端。
 */
public final class PhoneUtil {

    private static final Pattern PATTERN = Pattern.compile("^1[3-9]\\d{9}$");

    private PhoneUtil() {
    }

    public static boolean isValid(String raw) {
        if (raw == null) {
            return false;
        }
        return PATTERN.matcher(raw.trim().replace(" ", "")).matches();
    }

    /** 去掉空格和横线，和用户输入习惯对齐 */
    public static String normalize(String raw) {
        return raw == null ? "" : raw.trim().replace(" ", "").replace("-", "");
    }
}
