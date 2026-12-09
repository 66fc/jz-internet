package com.jzteam.ledger.auto;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 通知文本清洗。
 * <p>
 * 微信在同一个会话里堆了多条消息时，会在通知正文前加「[2条]」「【99+条】」这类计数前缀。
 * 它表示「有几条未读」，不是交易内容；不剥掉会跟着备注一起落库（如
 * 「[2条]微信支付: 已支付¥0.01」），也会干扰商户提取。
 */
public final class NotificationText {

    private static final Pattern COUNT_PREFIX = Pattern.compile(
            "^\\s*(?:[\\[【(（]\\s*\\d+\\s*\\+?\\s*条\\s*[\\]】)）]|\\d+\\s*\\+?\\s*条\\s*[:：])\\s*");

    private NotificationText() {
    }

    /** 去掉开头的一条或多条「[N条]」计数前缀，其余内容原样保留 */
    public static String clean(String text) {
        if (text == null) {
            return "";
        }
        String out = text;
        for (int i = 0; i < 3; i++) {
            Matcher matcher = COUNT_PREFIX.matcher(out);
            if (!matcher.find()) {
                break;
            }
            out = out.substring(matcher.end());
        }
        return out.trim();
    }
}
