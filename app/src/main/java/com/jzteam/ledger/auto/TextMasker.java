package com.jzteam.ledger.auto;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 通知原文脱敏。
 * <p>
 * 自动记账要把原始通知留作证据，但通知里经常混着订单号、手机号、银行卡号、身份证号。
 * 这些字段对「这笔账是不是真的」没有帮助，却一旦进库（还会随备份、导出扩散）就是实打实的
 * 隐私泄露。所以入库前统一过一遍这里：保留金额、商户、时间、状态这些可解释片段，
 * 把标识类信息替换成「首尾可见 + 星号」。
 * <p>
 * 只在<b>写库</b>时调用；解析永远用原文，否则金额规则会被星号打断。
 * <p>
 * 实现上刻意只用 Java 8 的 Matcher.appendReplacement，不用 replaceAll(Function) ——
 * 后者是 Java 9 才有的 API，在 minSdk 21 的工程里会直接 NoSuchMethodError。
 */
public final class TextMasker {

    private TextMasker() {
    }

    /** 订单号 / 流水号 / 凭证号：保留前 4 位，其余打码 */
    private static final Pattern ORDER_NO = Pattern.compile(
            "((?:支付凭证号|交易单号|商户单号|订单号|交易号|流水号|参考号|凭证号|转账单号|红包单号)"
                    + "\\s*[:：]?\\s*)([A-Za-z0-9]{8,40})");

    /** 手机号：138****8000 */
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(1[3-9]\\d{9})(?!\\d)");

    /** 银行卡号：16~19 位数字（允许中间有空格或短横），只留后 4 位 */
    private static final Pattern BANK_CARD = Pattern.compile(
            "(?<!\\d)((?:\\d[\\s-]?){15,19}\\d)(?!\\d)");

    /** 身份证号：17 位数字 + 校验位（数字或 X） */
    private static final Pattern ID_CARD = Pattern.compile(
            "(?<![0-9A-Za-z])(\\d{17}[\\dXx])(?![0-9A-Za-z])");

    /** 邮箱：a***@example.com */
    private static final Pattern EMAIL = Pattern.compile(
            "([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*@([A-Za-z0-9.-]+\\.[A-Za-z]{2,})");

    /**
     * 脱敏并按上限截断。
     *
     * @param raw    原始文本，可为 null
     * @param maxLen 入库最大长度；<=0 表示不截断
     */
    public static String mask(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return raw == null ? "" : raw;
        }
        String s = maskOrderNo(raw);
        s = replaceIdCard(s);
        s = replaceBankCard(s);
        s = replacePhone(s);
        s = replaceEmail(s);
        if (maxLen > 0 && s.length() > maxLen) {
            s = s.substring(0, maxLen) + "…";
        }
        return s;
    }

    /** 入库默认长度上限 */
    public static String mask(String raw) {
        return mask(raw, AutoConfig.RAW_TEXT_MAX);
    }

    private static String maskOrderNo(String s) {
        Matcher m = ORDER_NO.matcher(s);
        StringBuffer sb = new StringBuffer(s.length());
        while (m.find()) {
            String no = m.group(2);
            String masked = no.length() <= 4 ? no : no.substring(0, 4) + "****";
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + masked));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String replaceIdCard(String s) {
        Matcher m = ID_CARD.matcher(s);
        StringBuffer sb = new StringBuffer(s.length());
        while (m.find()) {
            m.appendReplacement(sb, "****");
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String replaceBankCard(String s) {
        Matcher m = BANK_CARD.matcher(s);
        StringBuffer sb = new StringBuffer(s.length());
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement("****" + last4(m.group(1))));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String replacePhone(String s) {
        Matcher m = PHONE.matcher(s);
        StringBuffer sb = new StringBuffer(s.length());
        while (m.find()) {
            String phone = m.group(1);
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    phone.substring(0, 3) + "****" + phone.substring(7)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String replaceEmail(String s) {
        Matcher m = EMAIL.matcher(s);
        StringBuffer sb = new StringBuffer(s.length());
        while (m.find()) {
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + "***@" + m.group(2)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String last4(String raw) {
        String digits = raw.replaceAll("\\D", "");
        return digits.length() <= 4 ? digits : digits.substring(digits.length() - 4);
    }
}
