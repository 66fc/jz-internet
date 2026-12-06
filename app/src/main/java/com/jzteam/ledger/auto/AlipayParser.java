package com.jzteam.ledger.auto;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付宝通知适配器。
 * <p>
 * 支付宝的支付通知通常带时间与订单号，商户多在标题或「付款给 X」句式里：
 * 「你已成功付款 23.00 元」「付款给 星巴克 23.00 元」「退款成功 30.00 元已退回」。
 * 有交易时间就直接用它——比「通知到达时间」更准，跨零点支付不会记错日期。
 */
public class AlipayParser extends AbstractPaymentParser {

    public static final String PKG = "com.eg.android.AlipayGphone";

    @Override
    public String packageName() {
        return PKG;
    }

    @Override
    public String sourceName() {
        return "支付宝";
    }

    @Override
    protected String[] orderPatterns() {
        return new String[]{
                "(?:订单号|交易号|交易单号|商户订单号)\\s*[:：]?\\s*([A-Za-z0-9]{8,40})",
                "(?:流水号)\\s*[:：]?\\s*([A-Za-z0-9]{8,40})"
        };
    }

    /** 支付宝偶尔在正文里写「2026-12-06 18:30:12」，能取到就用它 */
    private static final Pattern TIME_PATTERN = Pattern.compile(
            "(\\d{4}[-/]\\d{1,2}[-/]\\d{1,2}\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)");

    @Override
    protected long txnTimeOf(String text, long postedAt) {
        if (text == null) {
            return postedAt;
        }
        Matcher m = TIME_PATTERN.matcher(text);
        if (!m.find()) {
            return postedAt;
        }
        String raw = m.group(1).replace('/', '-');
        String[] formats = raw.length() > 16
                ? new String[]{"yyyy-M-d HH:mm:ss"}
                : new String[]{"yyyy-M-d HH:mm"};
        for (String fmt : formats) {
            try {
                java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(fmt, java.util.Locale.CHINA);
                java.util.Date d = f.parse(raw);
                if (d != null) {
                    long t = d.getTime();
                    // 偏差过大的（时区/年份解析异常）不采信，回落到通知时间
                    if (Math.abs(t - postedAt) < 7L * 24 * 3600 * 1000) {
                        return t;
                    }
                }
            } catch (java.text.ParseException ignored) {
                // 换下一个格式
            }
        }
        return postedAt;
    }
}
