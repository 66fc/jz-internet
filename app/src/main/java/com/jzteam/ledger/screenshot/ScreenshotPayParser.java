package com.jzteam.ledger.screenshot;

import com.jzteam.ledger.auto.AmountParser;
import com.jzteam.ledger.auto.MerchantExtractor;
import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.auto.TxnKind;
import com.jzteam.ledger.db.Bill;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付截图（本机 OCR 文本）→ 交易。
 * <p>
 * 和通知解析器分开写：截图里没有通知的标题/包名，多了状态栏、按钮、账单详情等噪声，
 * 但金额通常带 ¥，商户常常是页面最上方的大字。这里按截图的版式特点单独打分，
 * 门槛比通知高：没有订单号时宁可让用户确认一次，也不悄悄记错。
 */
public class ScreenshotPayParser {

    public static final String PKG = "screenshot";
    public static final String SOURCE_NAME = "截图";

    private static final Pattern ORDER_PATTERN = Pattern.compile(
            "(?:交易单号|商户单号|订单号|支付订单号|账单号|流水号|凭证号)\\s*[:：]?\\s*([A-Za-z0-9]{8,40})");

    /** 支付时间 / 交易时间 / 创建时间，允许「2026年12月7日 12:34」这种中文写法 */
    private static final Pattern TIME_PATTERN = Pattern.compile(
            "(\\d{4}\\s*[-/年]\\s*\\d{1,2}\\s*[-/月]\\s*\\d{1,2}\\s*日?"
                    + "\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)");

    /**
     * 「账单详情」类页面会单独一行放金额，且经常没有 ¥/￥/元：
     * 抖音/电商账单详情里就是一个大的「-13.80」。
     * 只认整行的小数金额，避免把订单号、日期、时间里的数字当成金额。
     * OCR 可能在行首带竖线、把负号认成「一」，也可能在数字中间插空格。
     */
    private static final Pattern DETAIL_AMOUNT = Pattern.compile(
            "(?m)^\\s*[|｜·•]?\\s*[¥￥]?\\s*([-−—–－一]?)\\s*"
                    + "(\\d{1,7}(?:,\\d{3})*[.．]\\s*\\d{1,2})(?:\\s*元)?\\s*$");

    /**
     * 金额不在单独一行时（例如 OCR 把金额和别的字粘在一起）的兜底：
     * 只取前后都不是字母/数字的小数，避免从订单号、日期里截一段。
     */
    private static final Pattern DETAIL_AMOUNT_LOOSE = Pattern.compile(
            "(?<![0-9A-Za-z])(?:[¥￥]\\s*)?([-−—–－一]?)\\s*"
                    + "(\\d{1,7}(?:,\\d{3})*[.．]\\s*\\d{1,2})(?![0-9A-Za-z])");

    /** 账单详情页常把商户单独放一行，如「抖音电商商家」「XX旗舰店」；也可能紧跟金额 */
    private static final Pattern MERCHANT_LINE = Pattern.compile(
            "(?m)^\\s*([^\\r\\n]{2,24}(?:商家|商户|旗舰店|专卖店|专营店|商店|门店))"
                    + "\\s*(?:[¥￥]?\\s*[-−—–－一]?\\s*\\d{1,7}(?:,\\d{3})*[.．]\\d{1,2}\\s*元?)?\\s*$");

    private static final String[] STRONG_PAY_WORDS = {
            "支付成功", "付款成功", "交易成功", "支付完成", "付款完成",
            "已支付", "已付款", "付款给", "扫码支付", "二维码支付",
            "支付凭证", "付款凭证", "转账成功", "收款到账", "退款成功", "退款到账", "已退款"
    };

    private static final String[] PAY_HINT_WORDS = {
            "支付", "付款", "交易", "账单", "转账", "退款", "收款", "消费"
    };

    /** 明显不是商户的界面词 / 渠道词 */
    private static final String[] MERCHANT_NOISE = {
            "微信支付", "支付宝", "支付成功", "付款成功", "交易成功", "支付完成", "付款完成",
            "账单详情", "交易详情", "支付详情", "付款详情", "订单详情",
            "交易单号", "商户单号", "订单号", "支付时间", "付款时间", "交易时间", "创建时间",
            "支付方式", "付款方式", "收款方", "商户全称", "商户名称", "当前状态", "账单分类",
            "收单机构", "收单", "订单详情", "账单服务",
            "原价", "优惠", "实付", "应付", "金额", "合计", "小计", "抵扣", "折扣", "立减",
            "零钱", "零钱通", "零线", "余额", "银行卡", "信用卡", "储蓄卡", "花呗", "借呗",
            "中国移动", "中国联通", "中国电信", "WLAN", "Wi-Fi", "蓝牙", "个人热点",
            "上午", "下午", "晚上", "昨天", "今天", "详情", "完成", "成功", "返回", "关闭",
            // 截图底部的免责声明/提示语，最容易被当成店名（真机实测「请勿向他人泄露」）
            // 「泄」按单字匹配：OCR 会把「泄露」读成「泄霞/泄漏」，整词匹配会漏
            "请勿", "勿", "泄", "他人", "客服", "疑问", "联系", "本服务", "仅供参考", "截图", "识别", "提示"
    };

    /** 「商户全称」「收款方」这类标签单独一行、值在下一行的排版 */
    private static final Pattern MERCHANT_LABEL_ONLY =
            Pattern.compile("^(?:收款方|收款单位|商户全称|商户名称|付款给|转账给)\\s*[:：]?$");

    /**
     * ML Kit 中文模型常把简体字吐成繁体（实测「商户全称」被识别为「商戶全称」），
     * 只统一标签/噪声词判定用到的常见字形，值本身不替换。
     */
    private static String normalizeVariants(String s) {
        if (s == null) {
            return "";
        }
        return s.replace('戶', '户').replace('稱', '称').replace('銀', '银')
                .replace('餘', '余').replace('賬', '账').replace('單', '单')
                .replace('號', '号').replace('時', '时').replace('間', '间')
                .replace('額', '额').replace('寶', '宝').replace('錢', '钱')
                .replace('務', '务').replace('詳', '详');
    }

    /** 明确标签优先：标签与值同行，或标签单独一行、值在下一行 */
    private static String labeledMerchant(String text) {
        String norm = normalizeVariants(text);
        Matcher m = Pattern.compile("(?:收款方|收款单位|商户全称|商户名称|付款给|转账给)\\s*[:：]?\\s*([^\\r\\n]{2,24})")
                .matcher(norm);
        while (m.find()) {
            String value = stripTrailingAmount(m.group(1).trim())
                    .replaceAll("^[·•\\-—\\s]+", "")
                    .replaceAll("[·•\\-—\\s]+$", "");
            if (value.length() >= 2 && !containsAny(value, MERCHANT_NOISE)
                    && MerchantExtractor.isUsable(value)) {
                return value;
            }
        }
        String[] lines = norm.split("\\r?\\n");
        for (int i = 0; i + 1 < lines.length; i++) {
            if (!MERCHANT_LABEL_ONLY.matcher(lines[i].trim()).matches()) {
                continue;
            }
            String next = lines[i + 1].trim();
            if (next.length() >= 2 && next.length() <= 24
                    && !containsAny(next, MERCHANT_NOISE)
                    && !next.matches(".*[¥￥].*")
                    && !next.matches(".*\\d{1,2}:\\d{2}.*")
                    && MerchantExtractor.isUsable(next)) {
                return next;
            }
        }
        return null;
    }

    public ParsedTxn parse(String text, long capturedAt) {
        ParsedTxn txn = new ParsedTxn();
        txn.pkg = PKG;
        txn.sourceName = SOURCE_NAME;
        txn.billSource = Bill.SOURCE_SCREENSHOT;
        txn.title = "截图记账";
        txn.text = text == null ? "" : text.trim();
        txn.txnTime = capturedAt;

        String all = txn.text;
        if (!looksLikePayment(all)) {
            txn.confidence = 0;
            txn.addEvidence("不是支付截图");
            return txn;
        }

        // 微信「你已收款，资金已存入零钱」是收款结果页，不是账单详情；
        // 它没有订单号，金额和收款时间都在固定行里，单独解析。
        if (TransferReceiptParser.looksLike(all)) {
            ParsedTxn receipt = TransferReceiptParser.parse(all, capturedAt);
            if (receipt != null && receipt.ok()) {
                return receipt;
            }
        }

        // 账单详情页有「订单金额/商家折扣/红包广告/顶部记账浮层」，
        // 通用金额/商户规则会被带偏，单独走版面解析。
        if (BillDetailParser.looksLike(all)) {
            ParsedTxn bill = BillDetailParser.parse(all, capturedAt);
            if (bill != null && bill.ok()) {
                return bill;
            }
        }

        // 1. 金额：截图里的 ¥ 是强信号，优先取实付/付款金额标签；
        //    没有货币符号的账单详情页，再按「独立一行的小数金额」兜底
        AmountParser.Result amount = AmountParser.parse(all);
        if (!amount.ok()) {
            amount = detailAmount(all);
            if (amount.ok()) {
                txn.addEvidence("按账单详情页的独立金额行识别");
            }
        }
        txn.amountFen = amount.fen;
        txn.amountRaw = amount.raw;
        if (!amount.ok()) {
            txn.confidence = 0;
            txn.addEvidence("未提取到金额");
            return txn;
        }

        // 2. 交易性质与收支方向
        txn.kind = TxnKind.detectKind(all);
        txn.type = TxnKind.detectType(all, txn.kind);

        // 3. 商户：明确字段（商户全称/收款方）优先，其次账单详情里的独立商户行，
        //    最后取页面里最像商户的一行
        String merchant = labeledMerchant(all);
        if (merchant == null) {
            merchant = merchantLine(all);
        }
        if (merchant == null) {
            merchant = MerchantExtractor.extract(null, all);
        }
        if (merchant == null) {
            merchant = looseMerchant(all);
        }
        if (merchant != null) {
            merchant = MerchantExtractor.stripChannel(merchant);
            merchant = normalizeMerchant(merchant);
        }
        txn.merchant = MerchantExtractor.isUsable(merchant) ? merchant : null;

        // 4. 订单号 / 截图里带的支付时间
        txn.orderNo = findOrderNo(all);
        long timeInShot = findTime(all);
        if (timeInShot > 0) {
            txn.txnTime = timeInShot;
            txn.addEvidence("截图里有支付时间");
        }

        // 5. 置信度
        txn.confidence = score(txn, amount, all);
        return txn;
    }

    public static boolean looksLikePayment(String text) {
        if (text == null || text.trim().isEmpty()) {
            return false;
        }
        // 通知中心/本应用设置页的截图也常带「支付」「截图记账」等词，
        // 但它们不是支付凭证；不先排除会把它们记成一条「未提取到金额」的失败。
        if (isSystemOrAppScreen(text)) {
            return false;
        }
        for (String word : PAY_HINT_WORDS) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    /** 系统通知中心、本应用自动记账页等界面截图，不是支付页面 */
    public static boolean isSystemOrAppScreen(String text) {
        if (text == null) {
            return false;
        }
        String compact = text.replaceAll("\\s+", "");
        if (compact.contains("截图记账开启") || compact.contains("支付后截屏")) {
            return true;
        }
        if (compact.contains("通知中心")
                && (compact.contains("截图记账") || compact.contains("自动记账"))) {
            return true;
        }
        return compact.contains("截图自动记账")
                && (compact.contains("相册权限") || compact.contains("最近识别"));
    }

    private int score(ParsedTxn txn, AmountParser.Result amount, String all) {
        int score = 100;

        boolean strongPay = false;
        for (String word : STRONG_PAY_WORDS) {
            if (word.length() > 1 && all.contains(word)) {
                strongPay = true;
                break;
            }
        }
        if (!strongPay) {
            // 「向XX便利店付款23元」中间没有固定字，单独补一条正则
            strongPay = Pattern.compile("向.{1,24}付款").matcher(all).find();
        }
        if (!strongPay) {
            score -= 22;
            txn.addEvidence("缺少明确的支付成功字样");
        }

        if (!amount.labeled) {
            // 截图里的 ¥ / 元 已经足够可靠，比通知正文里光秃秃的数字强。
            // 账单详情页默认就是人民币：没有币种符号不再重罚，只提示按人民币记账。
            boolean hasCurrency = all.contains("¥") || all.contains("￥") || all.contains("元");
            if (!hasCurrency) {
                if (isBillDetail(all)) {
                    score -= 2;
                    txn.addEvidence("未标币种，按人民币记账");
                } else {
                    score -= 12;
                    txn.addEvidence("金额没有货币符号");
                }
            } else {
                score -= 2;
            }
        }
        if (amount.suspicious) {
            score -= 15;
            txn.addEvidence("截图含多个金额，取值存疑");
        }

        boolean needsMerchant = txn.kind == Bill.KIND_NORMAL || txn.kind == Bill.KIND_REFUND;
        if (txn.merchant == null) {
            score -= needsMerchant ? 30 : 5;
            txn.addEvidence("未识别到商户");
        }
        if (txn.orderNo == null) {
            score -= 6;
            txn.addEvidence("截图未识别到订单号");
        } else {
            score += 5;
            txn.addEvidence("有订单号");
        }
        // 完整的「账单详情」页：有状态、支付时间、订单号字段，金额和商户都在，
        // 即使 OCR 没读出订单号，也比普通聊天/相册截图可靠得多。
        if (all.contains("当前状态") && all.contains("支付时间")
                && (all.contains("交易单号") || all.contains("商户单号"))) {
            score += 6;
            txn.addEvidence("账单详情字段完整");
        }
        if (all.length() > 300) {
            // 长截图里可能同时有「支付成功」和另一笔账单摘要，不能太自信
            score -= 5;
            txn.addEvidence("截图文字较长，可能含多笔");
        }

        if (score > 100) {
            score = 100;
        }
        return Math.max(score, 0);
    }

    /**
     * 账单详情页兜底：优先取整行只有金额的那一行，支持负号（支出）。
     * 整行匹配不到时，再退到「前后都不是字母/数字的小数」，兼容 OCR 把金额与图标/文字粘在一起。
     * 只接受带 1~2 位小数的金额，订单号/年份/时间不会命中。
     */
    private static AmountParser.Result detailAmount(String text) {
        AmountParser.Result result = new AmountParser.Result();
        if (text == null || text.isEmpty()) {
            return result;
        }

        Matcher m = DETAIL_AMOUNT.matcher(text);
        long first = 0;
        String firstRaw = "";
        int count = 0;
        while (m.find()) {
            long fen = detailFen(m.group(2));
            if (fen <= 0) {
                continue;
            }
            count++;
            if (first == 0) {
                first = fen;
                firstRaw = m.group(2).trim();
            }
        }
        if (first > 0) {
            result.fen = first;
            result.raw = firstRaw;
            result.labeled = false;
            result.candidates = count;
            result.suspicious = count > 1;
            return result;
        }

        // 整行匹配失败：只在详情页语境下宽松找，避免普通聊天截图里的数字被误当金额
        if (!isBillDetail(text)) {
            return result;
        }
        Matcher loose = DETAIL_AMOUNT_LOOSE.matcher(text);
        long bestFen = 0;
        String bestRaw = "";
        int looseCount = 0;
        while (loose.find()) {
            if (insideDateOrTime(text, loose.start(2), loose.end(2))) {
                continue;
            }
            long fen = detailFen(loose.group(2));
            if (fen <= 0) {
                continue;
            }
            looseCount++;
            // 详情页通常只有一个大金额；有多个小数时取绝对值最大的，避免取了优惠/手续费的零头
            if (fen > bestFen) {
                bestFen = fen;
                bestRaw = loose.group(2).trim();
            }
        }
        if (bestFen > 0) {
            result.fen = bestFen;
            result.raw = bestRaw;
            result.labeled = false;
            result.candidates = looseCount;
            result.suspicious = looseCount > 1;
        }
        return result;
    }

    private static long detailFen(String number) {
        if (number == null) {
            return 0;
        }
        return AmountParser.toFen(number.replace('．', '.')
                .replaceAll("\\s+", "")
                .trim());
    }

    /** 金额前后紧挨着日期/时间的分隔符时，这个小数多半是 2026.12 / 01:37.36 的一部分 */
    private static boolean insideDateOrTime(String text, int start, int end) {
        char before = start > 0 ? text.charAt(start - 1) : 0;
        char after = end < text.length() ? text.charAt(end) : 0;
        return before == ':' || before == '：' || before == '/' || before == '.'
                || after == ':' || after == '：' || after == '/' || after == '.';
    }

    private static boolean isBillDetail(String text) {
        return text != null
                && text.contains("当前状态")
                && text.contains("支付时间")
                && (text.contains("交易单号") || text.contains("商户单号"));
    }

    private static String findOrderNo(String text) {        if (text == null || text.isEmpty()) {
            return null;
        }
        // OCR 有时会在数字中间插空格，先去空白再匹配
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

    /** 找到截图里的支付时间；没找到返回 0，调用方继续用截图捕获时间 */
    private static long findTime(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        // 全角冒号在部分 ROM 的 OCR 结果里会出现，先归一再匹配
        Matcher m = TIME_PATTERN.matcher(text.replace('：', ':'));
        if (!m.find()) {
            return 0;
        }
        String raw = m.group(1)
                .replace("年", "-")
                .replace("月", "-")
                .replace("日", "")
                .replace("/", "-")
                .replaceAll("\\s+", " ")
                .trim();
        String[] formats = raw.length() > 16
                ? new String[]{"yyyy-M-d HH:mm:ss", "yyyy-M-d H:mm:ss"}
                : new String[]{"yyyy-M-d HH:mm", "yyyy-M-d H:mm"};
        for (String fmt : formats) {
            try {
                Date d = new SimpleDateFormat(fmt, Locale.CHINA).parse(raw);
                if (d != null) {
                    long t = d.getTime();
                    // 截图可能是以前存的，偏差超过 365 天就不采信
                    if (Math.abs(t - System.currentTimeMillis()) < 365L * 24 * 3600 * 1000) {
                        return t;
                    }
                }
            } catch (ParseException ignored) {
                // 换下一个格式
            }
        }
        return 0;
    }

    /** 常见 OCR 错字修正：抖音的「音」很容易被识别成「者/单/首」 */
    private static String normalizeMerchant(String merchant) {
        if (merchant == null) {
            return null;
        }
        // OCR 有时会在汉字之间插空格，先压掉再判断抖音错字；其他商户保留原样
        String compact = merchant.replaceAll("[\\s\\u00A0\\u3000]+", "");
        if (compact.length() > 2 && compact.charAt(0) == '抖'
                && compact.contains("电商商家") && !compact.startsWith("抖音")) {
            return "抖音" + compact.substring(2);
        }
        return merchant.trim();
    }

    /**
     * 账单详情页的「商户」独立行：整行以商家/门店结尾，且不是字段名。
     * 放在 MerchantExtractor 前面，避免「商家」被当成字段名后把下一行「零钱」取成商户。
     */
    private static String merchantLine(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        Matcher m = MERCHANT_LINE.matcher(text);
        while (m.find()) {
            String line = stripMerchantLabel(stripTrailingAmount(m.group(1).trim()));
            if (!containsAny(normalizeVariants(line), MERCHANT_NOISE) && MerchantExtractor.isUsable(line)) {
                return line;
            }
        }
        return null;
    }

    /** 「商户全称 抖音电商商家」→「抖音电商商家」 */
    private static String stripMerchantLabel(String line) {
        if (line == null) {
            return null;
        }
        return line.replaceFirst(
                "^(?:商户全称|商户名称|商家名称|收款方|收款人)\\s*[:：]?\\s*", "").trim();
    }

    /** OCR 有时把金额和商户粘在同一行：「抖音电商商家 -13.80」 */
    private static String stripTrailingAmount(String line) {
        if (line == null) {
            return null;
        }
        return line.replaceAll(
                "\\s*[¥￥]?\\s*[-−—–－一]?\\s*\\d{1,7}(?:,\\d{3})*[.．]\\d{1,2}\\s*元?\\s*$",
                "").trim();
    }

    /**
     * 页面里没有「付款给 X」时，取最像商户的一行。
     * 微信/支付宝的支付结果页通常把商户名放在金额上方，是页面里最干净的一行。
     */
    private static String looseMerchant(String text) {
        String[] lines = text.split("\\r?\\n");
        for (String raw : lines) {
            String line = raw.trim()
                    .replaceAll("^[·•\\-—\\s]+", "")
                    .replaceAll("[·•\\-—\\s]+$", "");
            if (line.length() < 2 || line.length() > 24) {
                continue;
            }
            if (containsAny(normalizeVariants(line), MERCHANT_NOISE)) {
                continue;
            }
            // 字段名不是商户：OCR 常见「商户单号」「商户全称」「商家名称」
            if (line.contains("单号") || line.contains("编号")
                    || line.contains("全称") || line.contains("名称")) {
                continue;
            }
            // 时间 / 日期 / 金额 / 订单号 / 状态栏数字
            if (line.matches(".*\\d{1,2}:\\d{2}.*")
                    || line.matches(".*\\d{4}[-/年].*")
                    || line.matches(".*[¥￥]\\s*\\d.*")
                    || line.matches("^[-−—–－一]?\\s*\\d+([.,]\\d+)?\\s*元?$")
                    || line.matches("^[0-9]{1,2}[A-Za-z]?$")
                    || line.matches("^[A-Za-z0-9]{8,}$")) {
                continue;
            }
            if (line.contains("支付") || line.contains("付款") || line.contains("交易")
                    || line.contains("账单") || line.contains("转账") || line.contains("退款")
                    || line.contains("收款") || line.contains("详情")) {
                continue;
            }
            return line;
        }
        return null;
    }

    private static boolean containsAny(String text, String[] words) {
        for (String word : words) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }
}
