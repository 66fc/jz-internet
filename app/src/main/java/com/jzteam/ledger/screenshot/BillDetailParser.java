package com.jzteam.ledger.screenshot;

import com.jzteam.ledger.auto.AmountParser;
import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.db.Bill;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付宝 / 抖音 / 微信「账单详情」页的专用解析。
 * <p>
 * 这类页面和支付通知不同：页面里同时有订单金额、商家折扣、红包广告、顶部记账浮层，
 * 金额和商户必须按版面位置与字段名取，不能再用「全页最像金额/最像商户的一行」。
 */
final class BillDetailParser {

    private BillDetailParser() {
    }

    /** 整行就是一个带符号的金额；允许 ¥/￥、竖线、负号被 OCR 认成一。 */
    private static final Pattern AMOUNT_LINE = Pattern.compile(
            "^\\s*[|｜·•]?\\s*([+＋\\-−—–－一]?)\\s*[¥￥]?\\s*"
                    + "(\\d{1,7}(?:,\\d{3})*[.．]\\d{1,2})\\s*(?:元)?\\s*[>›へ]?\\s*$");

    /** 金额和图标/文字粘在一起时的兜底。 */
    private static final Pattern AMOUNT_LOOSE = Pattern.compile(
            "(?<![0-9A-Za-z])(?:[¥￥]\\s*)?([+＋\\-−—–－一]?)\\s*"
                    + "(\\d{1,7}(?:,\\d{3})*[.．]\\d{1,2})(?![0-9A-Za-z])");

    private static final Pattern ORDER_PATTERN = Pattern.compile(
            "(?:交易单号|商户单号|订单号|支付订单号|账单号|流水号|凭证号|退款单号|订单编号)"
                    + "\\s*(?:为|:：)?\\s*([A-Za-z0-9]{8,40})");

    private static final Pattern TIME_PATTERN = Pattern.compile(
            "(\\d{4}\\s*[-/年]\\s*\\d{1,2}\\s*[-/月]\\s*\\d{1,2}\\s*日?"
                    + "\\s*\\d{1,2}:\\d{2}(?::\\d{2})?)");

    /** 时间的小时/分钟被 OCR 认成 I/l/| 时，整段 TIME_PATTERN 会直接失配；至少先拿到日期。 */
    private static final Pattern DATE_PATTERN = Pattern.compile(
            "(\\d{4})\\s*[-/年]\\s*(\\d{1,2})\\s*[-/月]\\s*(\\d{1,2})");

    /** 账单详情页才有的强字段；普通支付成功页不要走这里。 */
    private static final String[] BILL_HINTS = {
            "当前状态", "支付时间", "付款时间", "交易时间", "创建时间",
            "交易单号", "商户单号", "商户全称", "收款方全称",
            "账单详情", "订单金额", "商家折扣", "退款单号", "退款方式"
    };

    /** 页面按钮 / 广告 / 状态词，不是商户。 */
    private static final String[] MERCHANT_NOISE = {
            "联系商家", "商家电话", "查看记账", "查看原账单", "查看关联账单", "查看关联记录",
            "关联记录", "申请电子凭证", "申请电子交易凭证", "申请电子回单", "在此商户的交易",
            "退款明细", "退款保障", "对账单有疑问", "对此订单有疑问", "联系客服", "咨询",
            "抖音商城官方客服", "规则", "点击展开", "商品订单", "账单管理", "我的消费图谱",
            "我的消费图鉴", "标签", "备注", "计入收支", "查看往来记录", "AA收款",
            "往来流水证明", "推荐服务", "为您推荐", "推荐", "猜你喜欢", "去领取", "更多",
            "服务", "交易详情", "交易服务",
            "全部账单", "账单分类", "删除", "完成", "当前状态", "支付时间", "付款时间", "创建时间",
            "退款时间", "退款方式", "支付方式", "付款方式", "商品说明", "收单机构",
            "商户全称", "收款方全称", "交易单号", "商户单号", "订单编号", "订单金额",
            "商家折扣", "支付奖励", "服务详情", "进入小程序", "已全额", "已全额退款",
            "折扣", "退款成功", "支付成功", "交易成功", "退款",
            "零钱", "零线", "零践", "银行卡", "储蓄卡", "信用卡", "财付通",
            "账单服务", "订单详情", "全部账单", "本服务由",
            "微信支付", "微信", "支付宝", "抖音支付", "处理进度",
            "退款已入账", "支付通知", "查账指引", "微信支付客服", "农行客服"
    };

    /** 明确是字段标签，不能把标签本身当商户。 */
    private static final String[] EXPLICIT_LABELS = {
            "收款方全称", "商户全称", "商户名称", "商家名称", "收款方", "付款给", "收款人"
    };

    /** 账单详情页的状态/字段起始行：金额通常在这之前。 */
    private static final String[] STATUS_WORDS = {
            "当前状态", "支付时间", "付款时间", "交易时间", "创建时间",
            "支付方式", "付款方式", "退款方式", "交易成功", "支付成功", "退款成功",
            "已全额退款", "关联记录", "商品订单", "账单管理", "商品说明", "收单机构",
            "商户全称", "收款方全称", "交易单号", "商户单号", "订单金额", "商家折扣",
            "支付奖励", "服务详情"
    };

    private static final String[] STRONG_PAY_WORDS = {
            "支付成功", "付款成功", "交易成功", "支付完成", "付款完成", "已支付", "已付款",
            "付款给", "扫码支付", "二维码支付", "支付凭证", "付款凭证", "转账成功",
            "收款到账", "退款成功", "退款到账", "已退款", "已全额退款"
    };

    static boolean looksLike(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String hint : BILL_HINTS) {
            if (text.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    static ParsedTxn parse(String text, long capturedAt) {
        ParsedTxn txn = new ParsedTxn();
        txn.pkg = ScreenshotPayParser.PKG;
        txn.sourceName = ScreenshotPayParser.SOURCE_NAME;
        txn.billSource = Bill.SOURCE_SCREENSHOT;
        txn.title = "截图记账";
        txn.text = text == null ? "" : text.trim();
        txn.txnTime = capturedAt;

        List<String> lines = splitLines(txn.text);
        BillAmount billAmount = pickAmount(lines);
        if (billAmount == null) {
            return null;
        }
        txn.amountFen = billAmount.fen;
        txn.amountRaw = billAmount.raw;

        txn.kind = detectKind(txn.text, txn.amountFen);
        txn.type = detectType(txn.text, txn.kind);
        txn.merchant = pickMerchant(lines, billAmount.lineIndex);
        txn.orderNo = findOrderNo(txn.text);

        long time = findTime(txn.text, capturedAt);
        if (time > 0) {
            txn.txnTime = time;
            txn.addEvidence("截图里有支付时间");
        }
        txn.confidence = score(txn, billAmount, txn.text);
        return txn;
    }

    private static List<String> splitLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        return lines;
    }

    private static BillAmount pickAmount(List<String> lines) {
        boolean[] skip = new boolean[lines.size()];
        // 状态栏在页面标题之前：09:54 / 46.7 / 5G / KB/s / 删除 都不是账单金额。
        int header = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.contains("删除") || line.contains("全部账单")
                    || line.contains("账单详情") || line.equals("<")) {
                header = i;
                break;
            }
        }
        for (int i = 0; i < header; i++) {
            skip[i] = true;
        }
        // 顶部「-¥20.00 / 查看记账」是本应用自己的浮层：金额行和按钮一起跳过。
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains("查看记账")) {
                for (int j = Math.max(0, i - 2); j <= i; j++) {
                    skip[j] = true;
                }
            }
            if (isStatusBarLine(lines.get(i))) {
                skip[i] = true;
            }
        }

        int firstStatus = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            if (isStatusLine(lines.get(i))) {
                firstStatus = i;
                break;
            }
        }

        // 1. 状态字段之前的主金额。支付宝/抖音账单详情都是这个版式。
        for (int i = 0; i < firstStatus; i++) {
            if (skip[i] || isNoiseAmountLine(lines.get(i))) {
                continue;
            }
            BillAmount amount = matchAmount(lines.get(i), i);
            if (amount != null) {
                return amount;
            }
        }

        // 2. 状态字段在前、金额在后（部分抖音详情页/OCR 顺序变化）。
        List<BillAmount> candidates = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            if (skip[i] || isNoiseAmountLine(lines.get(i))) {
                continue;
            }
            BillAmount amount = matchAmount(lines.get(i), i);
            if (amount != null) {
                candidates.add(amount);
            }
        }
        if (!candidates.isEmpty()) {
            // 支出主金额是负数；折扣/立减也是负数，但绝对值更小，取绝对值最大的负数。
            BillAmount bestNegative = null;
            for (BillAmount c : candidates) {
                if (c.negative && (bestNegative == null || c.fen > bestNegative.fen)) {
                    bestNegative = c;
                }
            }
            return bestNegative != null ? bestNegative : candidates.get(0);
        }

        // 3. 金额和文字粘在一行：-13.80、抖音电商商家 -13.80
        StringBuilder joined = new StringBuilder();
        for (String line : lines) {
            if (joined.length() > 0) {
                joined.append('\n');
            }
            joined.append(line);
        }
        Matcher loose = AMOUNT_LOOSE.matcher(joined.toString());
        BillAmount best = null;
        while (loose.find()) {
            String raw = loose.group(2);
            long fen = AmountParser.toFen(raw);
            if (fen <= 0) {
                continue;
            }
            BillAmount candidate = new BillAmount(fen, raw, lineOfRaw(lines, raw),
                    isNegative(loose.group(1)));
            if (best == null || (candidate.negative && !best.negative)
                    || (candidate.negative == best.negative && candidate.fen > best.fen)) {
                best = candidate;
            }
        }
        return best;
    }

    private static BillAmount matchAmount(String line, int lineIndex) {
        Matcher m = AMOUNT_LINE.matcher(line);
        if (!m.matches()) {
            return null;
        }
        long fen = AmountParser.toFen(m.group(2));
        if (fen <= 0) {
            return null;
        }
        return new BillAmount(fen, m.group(2), lineIndex, isNegative(m.group(1)));
    }

    private static boolean isNegative(String sign) {
        return sign != null && !sign.isEmpty()
                && (sign.charAt(0) == '-' || sign.charAt(0) == '−'
                || sign.charAt(0) == '—' || sign.charAt(0) == '–'
                || sign.charAt(0) == '－' || sign.charAt(0) == '一');
    }

    private static int lineOfRaw(List<String> lines, String raw) {
        if (raw == null) {
            return -1;
        }
        String normalized = raw.replace("．", ".");
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).replace("．", ".").contains(normalized)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean isStatusBarLine(String line) {
        String s = line.trim();
        if (s.isEmpty()) {
            return true;
        }
        return s.matches("^\\d{1,2}:\\d{2}.*")
                || s.matches(".*\\d{1,3}%!?.*")
                || s.matches("^[0-9.]+\\s*[KMG]?B?/s.*")
                || s.matches("^[0-9.]+\\s*5G.*")
                || s.matches("^[0-9]{1,2}[A-Za-z]?$")
                || s.equals("X") || s.equals("×") || s.equals("<") || s.equals(">")
                || s.contains("KB/s") || s.contains("MB/s") || s.contains("全部账单")
                || s.equals("删除") || s.equals("完成");
    }

    private static boolean isStatusLine(String line) {
        for (String word : STATUS_WORDS) {
            if (line.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNoiseAmountLine(String line) {
        for (String word : new String[]{
                "查看记账", "红包", "积分", "免单", "立减", "折扣", "优惠", "原价",
                "余额", "券", "订单金额", "商家折扣", "支付奖励", "广告"
        }) {
            if (line.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static String pickMerchant(List<String> lines, int amountLine) {
        String explicit = explicitMerchant(lines);
        if (explicit != null) {
            return explicit;
        }
        // 拼多多账单页顶部只写平台名，没有「商户全称」；OCR 也常把「拼多多」三个字
        // 识别得断断续续。平台名本身就是这笔交易的对手方，直接归一成导入账用的名称。
        for (String line : lines) {
            if (line.contains("拼多多")) {
                return "拼多多平台商户";
            }
        }

        // 抖音退款页经常把品牌写在「退款-品牌」标题里。
        if (amountLine >= 0) {
            for (int i = amountLine - 1; i >= 0; i--) {
                String line = lines.get(i);
                if (isUiMerchantLine(line)) {
                    continue;
                }
                String candidate = cleanMerchant(line);
                if (candidate != null) {
                    return candidate;
                }
            }
            // 有些页面 OCR 把金额块排到标题前（见 ScreenshotOcr.flatten 的注释）；
            // 向后找时只接受明显的商户名，避免把「交易成功 / 订单金额」当商户。
            for (int i = amountLine + 1; i < lines.size(); i++) {
                String line = lines.get(i);
                if (isUiMerchantLine(line) || isStatusLine(line)) {
                    continue;
                }
                String candidate = cleanMerchant(line);
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        for (String line : lines) {
            if (line.contains("抖音电商商家")) {
                return "抖音电商商家";
            }
        }
        return null;
    }

    /** 底部推荐、账单管理、分类标签等页面 UI，不能当商户。 */
    private static boolean isUiMerchantLine(String line) {
        if (line == null) {
            return true;
        }
        String s = line.trim();
        return s.contains("为您推荐") || s.contains("猜你喜欢") || s.contains("推荐")
                || s.contains("账单管理") || s.contains("咪单管理") || s.contains("账单分类")
                || s.contains("标签") || s.contains("服务详情") || s.contains("进入小程序")
                || s.contains("更多");
    }

    private static String explicitMerchant(List<String> lines) {
        for (String label : EXPLICIT_LABELS) {
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                if (!line.startsWith(label)) {
                    continue;
                }
                String value = line.substring(label.length())
                        .replaceFirst("^\\s*[:：]?\\s*", "").trim();
                if (value.isEmpty() && i + 1 < lines.size()) {
                    value = lines.get(i + 1);
                }
                String candidate = cleanMerchant(value);
                if (candidate != null) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static String cleanMerchant(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim()
                .replaceAll("^[\\s|｜·•>›へ\\-—]+", "")
                .replaceAll("[\\s|｜·•>›へ\\-—)\\]】]+$", "")
                .replaceFirst("^退款\\s*[-—－]\\s*", "")
                .replace("撈", "捞")
                .replace("鍋", "锅")
                .trim();
        s = s.replaceAll("\\s*[-+]?[¥￥]?\\d{1,7}(?:,\\d{3})*[.．]\\d{1,2}\\s*$", "").trim();
        if (s.length() < 2 || s.length() > 30) {
            return null;
        }
        if (s.matches("[0-9\\p{Punct}\\s]+")) {
            return null;
        }
        // 状态栏/网络标识：5G、KB/s、1.10 5G、46.7
        if (s.matches("^[0-9.]+$") || s.matches("^[0-9.]+\\s*[A-Za-z]{1,2}$")
                || s.matches("^[A-Za-z]{1,3}/[A-Za-z]{1,3}$")) {
            return null;
        }
        // 日期、时间、订单号所在行不是商户。
        if (s.matches(".*\\d{4}\\s*[-/年].*") || s.matches(".*\\d{1,2}:\\d{2}.*")
                || s.matches(".*[A-Za-z0-9]{8,}.*")) {
            return null;
        }
        // 闲鱼等平台会显示「×××7」「xxx4」这种打码卖家 ID，不是商户名。
        if (s.contains("×") || s.contains("*") || s.matches("^[xX]+\\d+$")
                || s.matches("^[xX×*]+$")) {
            return null;
        }
        for (String noise : MERCHANT_NOISE) {
            if (s.contains(noise) && !(isCompanyName(s) && isGenericCompanyNoise(noise))) {
                return null;
            }
        }
        if (s.contains("生活服务") && s.contains("套餐")) {
            return null;
        }
        if (s.startsWith("抖") && s.contains("电商商家") && !s.startsWith("抖音")) {
            s = "抖音" + s.substring(2);
        }
        return s;
    }

    private static boolean isCompanyName(String s) {
        return s.contains("有限公司") || s.contains("有限责任公司")
                || s.contains("股份有限公司") || s.contains("学院") || s.contains("大学");
    }

    /** 公司全称里允许出现的通用词，不能因为「服务」「支付」就判成 UI 文案。 */
    private static boolean isGenericCompanyNoise(String noise) {
        return "服务".equals(noise) || "支付".equals(noise) || "退款".equals(noise)
                || "交易".equals(noise) || "账单".equals(noise) || "红包".equals(noise)
                || "转账".equals(noise) || "收款".equals(noise) || "付款".equals(noise)
                || "消费".equals(noise) || "折扣".equals(noise) || "商家".equals(noise)
                || "商户".equals(noise) || "订单".equals(noise) || "详情".equals(noise)
                || "信息".equals(noise) || "名称".equals(noise) || "全称".equals(noise);
    }

    private static int detectKind(String text, long fen) {
        // 微信的退款详情页同时保留「支付时间」和「退款记录 / 已退款金额」，
        // 不能用「有支付时间」否定退款；「退款记录」这类区块标题才是决定性证据。
        boolean refundRecord = text.contains("退款记录") || text.contains("退款明细")
                || text.contains("退款金额") || text.contains("退款单号");
        if (refundRecord && !text.contains("退款失败")) {
            return Bill.KIND_REFUND;
        }
        boolean refundDetail = text.contains("退款成功")
                && (text.contains("退款时间") || text.contains("创建时间")
                || text.contains("退款方式"))
                && !text.contains("支付时间");
        if (refundDetail) {
            return Bill.KIND_REFUND;
        }
        if (text.contains("已全额退款") && text.contains("支付时间")) {
            // 支付页后来变成「已全额退款」：这是原支付，不是退款详情页。
            return Bill.KIND_NORMAL;
        }
        if (fen < 0 && (text.contains("支付成功") || text.contains("交易成功")
                || text.contains("已全额退款"))) {
            return Bill.KIND_NORMAL;
        }
        if (text.contains("退款成功") && !text.contains("支付成功")) {
            return Bill.KIND_REFUND;
        }
        if (text.contains("微信红包") || text.contains("红包到账")
                || text.contains("收到红包")) {
            return Bill.KIND_REDPACKET;
        }
        return Bill.KIND_NORMAL;
    }

    private static int detectType(String text, int kind) {
        if (kind == Bill.KIND_REFUND) {
            return Bill.TYPE_EXPENSE;
        }
        if (kind == Bill.KIND_REDPACKET && text.contains("收到")) {
            return Bill.TYPE_INCOME;
        }
        return Bill.TYPE_EXPENSE;
    }

    private static String findOrderNo(String text) {
        String compact = text.replaceAll("[ \\t]", "");
        Matcher m = ORDER_PATTERN.matcher(compact);
        if (m.find()) {
            String no = m.group(1).trim();
            if (no.length() >= 8) {
                return no;
            }
        }
        return null;
    }

    private static long findTime(String text, long capturedAt) {
        String normalized = text.replace('：', ':');
        Matcher m = TIME_PATTERN.matcher(normalized);
        if (m.find()) {
            String raw = m.group(1)
                    .replace("年", "-").replace("月", "-").replace("日", "")
                    .replace("/", "-").replaceAll("\\s+", " ").trim();
            String[] formats = raw.length() > 16
                    ? new String[]{"yyyy-M-d HH:mm:ss", "yyyy-M-d H:mm:ss"}
                    : new String[]{"yyyy-M-d HH:mm", "yyyy-M-d H:mm"};
            for (String fmt : formats) {
                try {
                    Date d = new SimpleDateFormat(fmt, Locale.CHINA).parse(raw);
                    if (d != null) {
                        long t = d.getTime();
                        if (Math.abs(t - System.currentTimeMillis())
                                < 365L * 24 * 3600 * 1000) {
                            return t;
                        }
                    }
                } catch (Exception ignored) {
                    // 继续试下一个格式
                }
            }
        }

        // 这张图的 OCR 把 23:53:55 认成 23:I3:I，完整时间必然失配；
        // 但日期 2026-12-02 是清楚的。旧截图不能因为时间丢了就当成今天：
        // 日期与截图创建日相同才用 capturedAt，否则用当天 00:00，
        // 让 ScreenshotRouter 的 1 小时偏差保护把它放进待确认。
        Matcher dateMatcher = DATE_PATTERN.matcher(normalized);
        if (dateMatcher.find()) {
            try {
                int year = Integer.parseInt(dateMatcher.group(1));
                int month = Integer.parseInt(dateMatcher.group(2));
                int day = Integer.parseInt(dateMatcher.group(3));
                Calendar date = Calendar.getInstance();
                date.clear();
                date.set(year, month - 1, day);
                long start = date.getTimeInMillis();
                Calendar captured = Calendar.getInstance();
                captured.setTimeInMillis(capturedAt);
                if (captured.get(Calendar.YEAR) == year
                        && captured.get(Calendar.MONTH) == month - 1
                        && captured.get(Calendar.DAY_OF_MONTH) == day) {
                    return capturedAt;
                }
                return start;
            } catch (Exception ignored) {
                // 日期本身不合法就退回 capturedAt
            }
        }
        return 0;
    }

    private static int score(ParsedTxn txn, BillAmount amount, String all) {
        int score = 100;
        boolean strongPay = false;
        for (String word : STRONG_PAY_WORDS) {
            if (all.contains(word)) {
                strongPay = true;
                break;
            }
        }
        if (!strongPay) {
            score -= 22;
            txn.addEvidence("缺少明确的支付成功字样");
        }
        if (!amount.labeled) {
            score -= 2;
            txn.addEvidence("未标币种，按人民币记账");
        }
        if (amount.suspicious) {
            score -= 15;
            txn.addEvidence("截图含多个金额，取值存疑");
        }
        if (txn.merchant == null) {
            score -= 30;
            txn.addEvidence("未识别到商户");
        }
        if (txn.orderNo == null) {
            score -= 6;
            txn.addEvidence("截图未识别到订单号");
        } else {
            score += 5;
            txn.addEvidence("有订单号");
        }
        if (all.length() > 300) {
            score -= 5;
            txn.addEvidence("截图文字较长，可能含多笔");
        }
        if (score > 100) {
            score = 100;
        }
        return Math.max(score, 0);
    }

    private static final class BillAmount {
        final long fen;
        final String raw;
        final int lineIndex;
        final boolean negative;
        final boolean labeled = true;
        final boolean suspicious = false;

        BillAmount(long fen, String raw, int lineIndex, boolean negative) {
            this.fen = fen;
            this.raw = raw;
            this.lineIndex = lineIndex;
            this.negative = negative;
        }
    }
}
