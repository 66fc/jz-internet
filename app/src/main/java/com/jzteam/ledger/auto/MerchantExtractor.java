package com.jzteam.ledger.auto;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Locale;

/**
 * 商户（交易对方）提取。
 * <p>
 * 优先级：显式字段（付款给/收款方/商户）> 标题 > 正文中的「向 X 付款」> 无法确定返回 null。
 * <p>
 * 关键约束：绝不能把「微信支付」「支付宝」当成商户。这两个词几乎出现在每条通知里，
 * 一旦被识别成商户，所有账单的商户都会是渠道名，分类规则和去重全部失效。
 */
public final class MerchantExtractor {

    private MerchantExtractor() {
    }

    /** 渠道名 / 无信息量的标题，一律不能作为商户 */
    private static final String[] CHANNEL_WORDS = {
            "微信支付", "微信", "wechat", "weixin", "支付宝", "alipay", "支付成功", "付款成功",
            "交易成功", "收款成功", "退款成功", "支付通知", "扣款通知", "账单", "零钱",
            "服务通知", "通知", "验证码"
    };

    /** 显式商户字段：「付款给 星巴克」「收款方：某某店」 */
    private static final Pattern EXPLICIT = Pattern.compile(
            "(?:付款给|付款方为|向|收款方|收款人|商户全称|商户名称|商家名称|商户|商家|对方|转账给|支付给|来自)"
                    + "\\s*[:：]?\\s*"
                    // 「商户单号」「商户全称」是字段名，不是商户值
                    + "(?!(?:单号|全称|名称|编号|订单|详情|信息))"
                    + "([^\\s,，。;；:：￥¥0-9]{2,24})");

    /** 「在 某某店 消费」这类句式 */
    private static final Pattern AT_SHOP = Pattern.compile(
            "在\\s*([^\\s,，。;；:：￥¥0-9]{2,24})\\s*(?:消费|支付|付款|购物)");

    /**
     * 退款通知的商户常写在「退款」前面：「星巴克 退款成功 ¥30.00」。
     * 退款必须关联原交易，拿不到商户就只能进待确认，所以这条规则很关键。
     */
    private static final Pattern REFUND_MERCHANT = Pattern.compile(
            "([^\\s,，。;；:：￥¥0-9]{2,24})\\s*(?:退款成功|已退款|退款)");

    /** 尾部残留的动词/助词，提取后要削掉 */
    private static final String[] TRIM_SUFFIX = {
            "处付款", "处消费", "消费", "付款", "支付", "成功", "的", "处", "店铺", "商户",
            "转账", "收款", "红包", "红包转账"
    };

    /** 剥掉渠道名之后只剩这些词，说明标题里根本没有商户信息（如「微信支付凭证」） */
    private static final String[] NOISE_WORDS = {
            "凭证", "回执", "详情", "消息", "通知", "服务", "提醒", "到账", "入账", "收入", "支出",
            "红包", "转账", "收款", "付款", "扣款", "余额", "零钱", "消费", "交易",
            // 字段名不是商户值：「商户单号」「商户全称」「商家名称」…
            "单号", "订单号", "交易单号", "商户单号", "编号", "全称", "名称",
            "商户全称", "商户名称", "商家名称"
    };

    /**
     * @param title 通知标题
     * @param text  通知正文（可能由多个字段拼成）
     * @return 商户名；无法确定返回 null（调用方应降低置信度或进待确认）
     */
    public static String extract(String title, String text) {
        String fromText = fromPattern(EXPLICIT, text);
        if (fromText != null) {
            return fromText;
        }
        String fromAt = fromPattern(AT_SHOP, text);
        if (fromAt != null) {
            return fromAt;
        }
        String fromRefund = fromPattern(REFUND_MERCHANT, text);
        if (fromRefund != null && isUsable(fromRefund)) {
            return fromRefund;
        }
        // 标题兜底：只在标题本身像商户名时使用（排除渠道名与纯状态词）
        if (isUsable(title)) {
            return clean(title);
        }
        return null;
    }

    private static String fromPattern(Pattern pattern, String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            String candidate = clean(m.group(1));
            if (candidate != null && isUsable(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** 去掉句尾动词、去掉首尾标点，长度不合法的丢弃 */
    private static String clean(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().replaceAll("^[\\s,，。;；:：、-]+", "")
                .replaceAll("[\\s,，。;；:：、]+$", "");
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String suffix : TRIM_SUFFIX) {
                if (s.endsWith(suffix) && s.length() > suffix.length()) {
                    s = s.substring(0, s.length() - suffix.length());
                    changed = true;
                }
            }
        }
        s = s.trim();
        if (s.length() < 2 || s.length() > 24) {
            return null;
        }
        return s;
    }

    /** 是否是可用的商户名：不是渠道名、不是纯符号、不是纯数字 */
    public static boolean isUsable(String candidate) {
        if (candidate == null) {
            return false;
        }
        String s = candidate.trim();
        if (s.length() < 2) {
            return false;
        }
        String lower = s.toLowerCase(Locale.ROOT);
        for (String noise : NOISE_WORDS) {
            if (lower.equals(noise)) {
                return false;
            }
        }
        for (String channel : CHANNEL_WORDS) {
            if (lower.equals(channel) || lower.contains(channel)) {
                // 「微信支付-星巴克」这种仍含渠道名但带有商户信息，保留后半段
                int idx = lower.indexOf(channel);
                String rest = s.substring(idx + channel.length())
                        .replaceAll("^[\\s\\-—_·:：]+", "").trim();
                if (rest.length() >= 2 && !isNoise(rest)) {
                    return true;
                }
                return false;
            }
        }
        for (String word : DISCLAIMER_WORDS) {
            if (s.contains(word)) {
                return false;
            }
        }
        if (s.matches("[0-9\\p{Punct}\\s]+")) {
            return false;
        }
        // 截图里的时间戳常被当成商户名（「2O:2」其实是 20:2x 被 OCR 认错），一律丢掉
        if (isTimeLike(s)) {
            return false;
        }
        return true;
    }

    /**
     * 形如 12:09 / 2O:2 / 09.30 的时间串。先按图形相近的字符还原成数字，再判断，
     * 免得 OCR 把 0 认成 O、1 认成 l 就漏过去。
     */
    private static boolean isTimeLike(String s) {
        String t = s.replace('O', '0').replace('o', '0')
                .replace('I', '1').replace('l', '1')
                .replace('Z', '2').replace('z', '2')
                .replace('S', '5').replace('s', '5')
                .replace('B', '8')
                .replace('：', ':').replace('．', '.')
                .trim();
        return t.matches("^[0-9]{1,2}[:.][0-9]{1,2}$");
    }

    /** 截图免责声明里的词，绝不能出现在商户里（「请勿向他人泄露」曾被「向」规则误提取） */
    private static final String[] DISCLAIMER_WORDS = {
            "请勿", "勿", "泄露", "泄", "他人", "客服", "疑问", "联系"
    };

    /** 纯状态词（凭证/回执/到账…）不构成商户信息 */
    private static boolean isNoise(String s) {
        for (String noise : NOISE_WORDS) {
            if (s.contains(noise)) {
                return true;
            }
        }
        return false;
    }

    /** 「微信支付-星巴克」→「星巴克」：落库前把渠道前缀剥掉 */
    public static String stripChannel(String merchant) {
        if (merchant == null) {
            return null;
        }
        String s = merchant.trim();
        for (String channel : CHANNEL_WORDS) {
            if (s.toLowerCase(Locale.ROOT).startsWith(channel)) {
                String rest = s.substring(channel.length()).replaceAll("^[\\s\\-—_·:：]+", "").trim();
                if (rest.length() >= 2) {
                    s = rest;
                }
            }
        }
        return s;
    }
}
