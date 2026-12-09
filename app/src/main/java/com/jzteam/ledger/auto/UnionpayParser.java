package com.jzteam.ledger.auto;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 云闪付通知适配器。
 * <p>
 * 云闪付（包名 {@code com.unionpay}）的通知和微信/支付宝有几处不同，单独写适配器而不是
 * 塞进通用骨架：
 * <ul>
 *   <li>正文常带<b>银行卡尾号</b>与「在 XX 消费」句式，商户提取依赖 {@code 在…消费} 规则；</li>
 *   <li>时间格式常是「12月08日 18:30」这种没有年份的写法，需要按通知到达时间补年份；</li>
 *   <li>状态词更啰嗦：「交易成功」「已扣款」「退款已退回」，也会出现「交易失败」的干扰项。</li>
 * </ul>
 * 失败/取消类通知由 {@link TxnKind#looksLikeTransaction} 与金额缺失共同挡掉，
 * 这里不重复写一份否定词表。
 */
public class UnionpayParser extends AbstractPaymentParser {

    /** 云闪付官方 App 包名 */
    public static final String PKG = "com.unionpay";

    @Override
    public String packageName() {
        return PKG;
    }

    @Override
    public String sourceName() {
        return "云闪付";
    }

    @Override
    protected String[] orderPatterns() {
        return new String[]{
                "(?:订单号|交易单号|商户订单号|交易流水号|流水号|参考号|凭证号)\\s*[:：]?\\s*([A-Za-z0-9]{8,40})",
                "(?:交易序号|授权号)\\s*[:：]?\\s*([A-Za-z0-9]{6,40})"
        };
    }

    /** 完整日期时间：2026-12-08 18:30:12 / 2026/12/8 18:30 */
    private static final Pattern FULL_TIME = Pattern.compile(
            "(\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)");

    /** 无年份：12月08日 18:30 / 12-08 18:30 */
    private static final Pattern MONTH_DAY_TIME = Pattern.compile(
            "(\\d{1,2})\\s*[月-]\\s*(\\d{1,2})\\s*日?\\s*(\\d{1,2}):(\\d{2})");

    /** 只有时间：18:30:12，按通知到达当天补日期 */
    private static final Pattern CLOCK_ONLY = Pattern.compile("(?<!\\d)(\\d{1,2}):(\\d{2})(?::(\\d{2}))?(?!\\d)");

    @Override
    protected long txnTimeOf(String text, long postedAt) {
        if (text == null || text.isEmpty()) {
            return postedAt;
        }
        Long full = parseFullTime(text, postedAt);
        if (full != null) {
            return full;
        }
        Long monthDay = parseMonthDay(text, postedAt);
        if (monthDay != null) {
            return monthDay;
        }
        Long clock = parseClockOnly(text, postedAt);
        return clock != null ? clock : postedAt;
    }

    private Long parseFullTime(String text, long postedAt) {
        Matcher m = FULL_TIME.matcher(text);
        if (!m.find()) {
            return null;
        }
        String raw = m.group(1).replace('/', '-');
        String fmt = raw.length() > 16 ? "yyyy-M-d HH:mm:ss" : "yyyy-M-d HH:mm";
        return parseDate(raw, fmt, postedAt);
    }

    private Long parseMonthDay(String text, long postedAt) {
        Matcher m = MONTH_DAY_TIME.matcher(text);
        while (m.find()) {
            int month = safeInt(m.group(1));
            int day = safeInt(m.group(2));
            int hour = safeInt(m.group(3));
            int minute = safeInt(m.group(4));
            if (month < 1 || month > 12 || day < 1 || day > 31 || hour > 23 || minute > 59) {
                continue;
            }
            Calendar target = Calendar.getInstance();
            target.setTimeInMillis(postedAt);
            target.set(Calendar.MONTH, month - 1);
            target.set(Calendar.DAY_OF_MONTH, day);
            target.set(Calendar.HOUR_OF_DAY, hour);
            target.set(Calendar.MINUTE, minute);
            target.set(Calendar.SECOND, 0);
            target.set(Calendar.MILLISECOND, 0);
            long t = target.getTimeInMillis();
            // 跨年：1 月的通知里写 12月31日，按到达时间补年份会变成「今年 12 月」即未来，
            // 往前退一年才是真正的交易时间
            if (t - postedAt > 24L * 3600 * 1000) {
                target.add(Calendar.YEAR, -1);
                t = target.getTimeInMillis();
            }
            if (Math.abs(t - postedAt) < 7L * 24 * 3600 * 1000) {
                return t;
            }
        }
        return null;
    }

    private Long parseClockOnly(String text, long postedAt) {
        Matcher m = CLOCK_ONLY.matcher(text);
        while (m.find()) {
            int hour = safeInt(m.group(1));
            int minute = safeInt(m.group(2));
            int second = m.group(3) == null ? 0 : safeInt(m.group(3));
            if (hour > 23 || minute > 59 || second > 59) {
                continue;
            }
            Calendar target = Calendar.getInstance();
            target.setTimeInMillis(postedAt);
            target.set(Calendar.HOUR_OF_DAY, hour);
            target.set(Calendar.MINUTE, minute);
            target.set(Calendar.SECOND, second);
            target.set(Calendar.MILLISECOND, 0);
            long t = target.getTimeInMillis();
            // 只有时刻时允许跨零点：23:58 的支付，通知在 00:01 到达
            if (t - postedAt > 12L * 3600 * 1000) {
                t -= 24L * 3600 * 1000;
            } else if (postedAt - t > 12L * 3600 * 1000) {
                t += 24L * 3600 * 1000;
            }
            if (Math.abs(t - postedAt) < 24L * 3600 * 1000) {
                return t;
            }
        }
        return null;
    }

    private Long parseDate(String raw, String fmt, long postedAt) {
        try {
            SimpleDateFormat f = new SimpleDateFormat(fmt, Locale.CHINA);
            f.setLenient(false);
            Date d = f.parse(raw);
            if (d == null) {
                return null;
            }
            long t = d.getTime();
            return Math.abs(t - postedAt) < 7L * 24 * 3600 * 1000 ? t : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static int safeInt(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
