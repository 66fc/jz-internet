package com.jzteam.ledger.accessibility;

import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.auto.TextMasker;
import com.jzteam.ledger.db.Bill;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从支付结果页的界面文字里解析一笔交易。
 * <p>
 * 这一层是纯函数：输入是「无障碍读到的一串文本节点」，输出 {@link ParsedTxn}，
 * 不碰 Android、不碰数据库，因此可以在 JVM 单测里用一段真实页面文案验证，
 * 不必每次都拿真机去走一遍支付。
 * <p>
 * 硬性边界（与提示词 4.2 一致）：
 * <ul>
 *   <li>只解析白名单包名；</li>
 *   <li>遇到密码框、验证码、支付密码页直接放弃，不产生任何结果；</li>
 *   <li>必须同时有「金额」和「成功/处理中」两类锚点才认，避免把账单列表页误当支付页；</li>
 *   <li>页面没写时间时用读屏时刻代替，但标记 {@code timeInferred} 并扣分，不冒充真实时间。</li>
 * </ul>
 */
public final class A11yPaymentParser {

    public static final String PKG_WECHAT = "com.tencent.mm";
    public static final String PKG_ALIPAY = "com.eg.android.AlipayGphone";
    public static final String PKG_UNIONPAY = "com.unionpay";

    private A11yPaymentParser() {
    }

    /** 只允许读这三个 App 的界面，其他包名连事件都不接 */
    public static boolean supports(String pkg) {
        return PKG_WECHAT.equals(pkg) || PKG_ALIPAY.equals(pkg) || PKG_UNIONPAY.equals(pkg);
    }

    public static String sourceName(String pkg) {
        if (PKG_WECHAT.equals(pkg)) {
            return "微信支付";
        }
        if (PKG_ALIPAY.equals(pkg)) {
            return "支付宝";
        }
        if (PKG_UNIONPAY.equals(pkg)) {
            return "云闪付";
        }
        return "未知来源";
    }

    /** 出现这些词说明还在输密码/验证码，任何情况下都不读 */
    private static final String[] GUARD_WORDS = {
            "支付密码", "请输入密码", "输入密码", "验证码", "安全键盘",
            "指纹支付", "面容支付", "刷脸支付", "短信校验"
    };

    private static final String[] FAIL_WORDS = {
            "支付失败", "付款失败", "交易失败", "扣款失败", "支付超时",
            "已取消", "支付取消", "余额不足", "银行卡余额不足"
    };

    private static final String[] PENDING_WORDS = {
            "处理中", "支付中", "等待付款", "待支付", "等待支付", "订单已提交"
    };

    private static final String[] SUCCESS_WORDS = {
            "支付成功", "付款成功", "交易成功", "支付完成", "已支付", "付款完成",
            "收款成功", "收款到账"
    };

    private static final String[] REFUND_WORDS = {
            "退款成功", "已退款", "退款到账", "退款完成"
    };

    private static final String[] INCOME_WORDS = {
            "收款成功", "收款到账", "已收款", "转账到账", "已到账"
    };

    /** 支付结果页的结构特征：聊天页/列表页不会有这些标签 */
    private static final String[] PAYMENT_CHROME_WORDS = {
            "支付方式", "付款方式", "商户全称", "商户名称", "收款方", "收款人",
            "交易单号", "订单号", "支付时间", "付款时间", "转账时间", "到账时间", "收款时间"
    };

    private static final String[] MERCHANT_LABELS = {
            "商户全称", "商户名称", "收款方全称", "收款方", "收款人", "转账给", "付款给", "商户"
    };

    private static final String[] ORDER_LABELS = {
            "交易单号", "交易订单号", "商户单号", "订单号"
    };

    /** ¥23.00 / ￥23 / 23.00元 */
    private static final Pattern AMOUNT_SYMBOL = Pattern.compile("[¥￥]\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)");
    private static final Pattern AMOUNT_YUAN = Pattern.compile("([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*元");
    /** 2026-12-08 21:30:12 / 2026年12月8日 21:30 / 2026/12/08 21:30 */
    private static final Pattern TIME = Pattern.compile(
            "(20\\d{2})[-/年.](\\d{1,2})[-/月.](\\d{1,2})日?\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?");
    private static final Pattern ORDER_NO = Pattern.compile("[0-9]{8,}");

    /**
     * @param pkg      来源包名
     * @param rawTexts 界面上按层级顺序收集到的文本（已去空、去重）
     * @param now      读屏时刻，页面没写时间时作为推断时间
     * @return 解析失败、页面不安全、或不是支付结果页时返回 null
     */
    public static ParsedTxn parse(String pkg, List<String> rawTexts, long now) {
        if (!supports(pkg)) {
            return null;
        }
        List<String> texts = clean(rawTexts);
        if (texts.isEmpty()) {
            return null;
        }
        String all = join(texts);
        if (containsAny(all, GUARD_WORDS)) {
            return null;
        }
        if (containsAny(all, FAIL_WORDS)) {
            return null;
        }
        boolean pending = containsAny(all, PENDING_WORDS);
        boolean success = containsAny(all, SUCCESS_WORDS);
        boolean refund = containsAny(all, REFUND_WORDS);
        if (!success && !pending && !refund) {
            return null;
        }
        long amountFen = findAmount(texts);
        if (amountFen <= 0) {
            return null;
        }
        // 聊天页里也可能出现「已支付」和金额（转账气泡）。真正的支付结果页一定有
        // 支付方式、商户/收款方、订单号、支付时间这几类结构信息中的至少一项，
        // 缺了就不要认，宁可漏一笔让账单对账去补。
        boolean hasPaymentChrome = containsAny(all, PAYMENT_CHROME_WORDS);
        if (!hasPaymentChrome) {
            return null;
        }

        ParsedTxn txn = new ParsedTxn();
        txn.pkg = pkg;
        txn.sourceName = sourceName(pkg);
        txn.billSource = Bill.SOURCE_A11Y;
        txn.title = "无障碍读屏";
        String masked = TextMasker.mask(all);
        txn.text = masked.length() > 500 ? masked.substring(0, 500) : masked;
        txn.amountFen = amountFen;
        txn.amountRaw = BigDecimal.valueOf(amountFen, 2).toPlainString();
        txn.merchant = findMerchant(texts);
        txn.orderNo = findOrderNo(texts);
        txn.notifKey = "a11y|" + pkg + "|" + Integer.toHexString(all.hashCode());

        parseTime(texts, txn, now);

        if (refund) {
            txn.type = Bill.TYPE_INCOME;
            txn.kind = Bill.KIND_REFUND;
        } else if (containsAny(all, INCOME_WORDS)) {
            txn.type = Bill.TYPE_INCOME;
            txn.kind = all.contains("收款") ? Bill.KIND_COLLECTION : Bill.KIND_TRANSFER;
        } else {
            txn.type = Bill.TYPE_EXPENSE;
            txn.kind = Bill.KIND_NORMAL;
        }

        int confidence = 35;
        txn.addEvidence("金额 +35");
        if (txn.timeInferred) {
            confidence -= 20;
            txn.addEvidence("页面无时间，用读屏时刻推断 -20");
        } else {
            confidence += 25;
            txn.addEvidence("时间 +25");
        }
        if (txn.merchant != null) {
            confidence += 20;
            txn.addEvidence("商户 +20");
        } else {
            txn.addEvidence("未识别到商户");
        }
        if (success || refund) {
            confidence += 15;
            txn.addEvidence("成功态 +15");
        }
        if (pending) {
            // 中间态一律不自动入账：宁可进待确认，也不能把「处理中」写成已支付
            confidence = Math.min(confidence, 45);
            txn.addEvidence("页面显示处理中");
        }
        txn.confidence = Math.max(0, Math.min(100, confidence));
        return txn;
    }

    // ---------------- 字段解析 ----------------

    static long findAmount(List<String> texts) {
        long best = 0;
        for (int i = 0; i < texts.size(); i++) {
            String t = texts.get(i);
            if (isDigitLike(t) || t.contains("单号") || t.contains("尾号") || t.contains("卡号")) {
                continue;
            }
            Matcher m = AMOUNT_SYMBOL.matcher(t);
            if (m.find()) {
                long fen = toFen(m.group(1));
                if (fen > 0) {
                    return fen;
                }
            }
            m = AMOUNT_YUAN.matcher(t);
            if (m.find()) {
                long fen = toFen(m.group(1));
                if (fen > 0) {
                    return fen;
                }
            }
            // 标签和值分两个节点：「金额」+「23.00」
            if (isAmountLabel(t) && i + 1 < texts.size()) {
                long fen = toFen(texts.get(i + 1).replace(",", ""));
                if (fen > 0) {
                    best = best == 0 ? fen : best;
                }
            }
        }
        return best;
    }

    static String findMerchant(List<String> texts) {
        for (int i = 0; i < texts.size(); i++) {
            String t = stripColon(texts.get(i));
            for (String label : MERCHANT_LABELS) {
                if (t.equals(label) && i + 1 < texts.size()) {
                    String v = validMerchant(texts.get(i + 1));
                    if (v != null) {
                        return v;
                    }
                }
                if (t.startsWith(label) && t.length() > label.length()) {
                    String v = validMerchant(t.substring(label.length()));
                    if (v != null) {
                        return v;
                    }
                }
            }
        }
        return null;
    }

    static String findOrderNo(List<String> texts) {
        for (int i = 0; i < texts.size(); i++) {
            String t = stripColon(texts.get(i));
            for (String label : ORDER_LABELS) {
                String tail = null;
                if (t.equals(label) && i + 1 < texts.size()) {
                    tail = texts.get(i + 1);
                } else if (t.startsWith(label) && t.length() > label.length()) {
                    tail = t.substring(label.length());
                }
                if (tail == null) {
                    continue;
                }
                Matcher m = ORDER_NO.matcher(tail.replace(" ", ""));
                if (m.find()) {
                    return m.group();
                }
            }
        }
        return null;
    }

    private static void parseTime(List<String> texts, ParsedTxn txn, long now) {
        for (String t : texts) {
            Matcher m = TIME.matcher(t);
            if (!m.find()) {
                continue;
            }
            try {
                Calendar c = Calendar.getInstance();
                c.setLenient(false);
                c.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1,
                        Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)),
                        Integer.parseInt(m.group(5)), m.group(6) == null ? 0 : Integer.parseInt(m.group(6)));
                long at = c.getTimeInMillis();
                // 页面上的时间不可能在未来；差太多说明匹配到的是别的日期（比如账单周期）
                if (at > now + 10 * 60 * 1000L || now - at > 7L * 24 * 60 * 60 * 1000) {
                    continue;
                }
                txn.txnTime = at;
                txn.timeInferred = false;
                return;
            } catch (RuntimeException ignored) {
                // 解析失败就继续找下一段
            }
        }
        txn.txnTime = now;
        txn.timeInferred = true;
    }

    // ---------------- 工具 ----------------

    private static List<String> clean(List<String> raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        String prev = null;
        for (String s : raw) {
            if (s == null) {
                continue;
            }
            String t = s.replace('\u00A0', ' ').trim();
            if (t.isEmpty() || t.equals(prev)) {
                continue;
            }
            prev = t;
            out.add(t);
            if (out.size() >= 200) {
                break;
            }
        }
        return out;
    }

    private static String join(List<String> texts) {
        StringBuilder sb = new StringBuilder();
        for (String t : texts) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(t);
        }
        return sb.toString();
    }

    private static boolean containsAny(String all, String[] words) {
        for (String w : words) {
            if (all.contains(w)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isAmountLabel(String t) {
        return "金额".equals(t) || "支付金额".equals(t) || "付款金额".equals(t) || "实付金额".equals(t);
    }

    private static boolean isDigitLike(String t) {
        String s = t.replace(",", "").replace(".", "").replace(" ", "");
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static String validMerchant(String raw) {
        String v = stripColon(raw).trim();
        if (v.length() < 2 || v.length() > 40) {
            return null;
        }
        if (isDigitLike(v)) {
            return null;
        }
        for (String label : MERCHANT_LABELS) {
            if (v.equals(label)) {
                return null;
            }
        }
        String[] noise = {"支付方式", "付款方式", "零钱", "余额", "银行卡", "成功", "处理中", "查看", "完成"};
        for (String n : noise) {
            if (v.contains(n)) {
                return null;
            }
        }
        return v;
    }

    private static String stripColon(String s) {
        return s == null ? "" : s.replaceFirst("^[\\s:：]+", "").replaceFirst("[\\s:：]+$", "");
    }

    private static long toFen(String number) {
        try {
            BigDecimal d = new BigDecimal(number.replace(",", "").trim());
            if (d.signum() <= 0) {
                return 0;
            }
            return d.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).longValue();
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
