package com.jzteam.ledger.screenshot;

import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.db.Bill;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 微信「你已收款，资金已存入零钱」收款结果页。
 * <p>
 * 这类页面没有订单号，也没有「当前状态」，但金额是带 ¥ 的独立行，
 * 并且有「转账时间 / 收款时间」。通用解析会把它当成普通支付页，
 * 金额取到状态栏或零钱通广告，性质也判成支出；这里单独按版面取。
 */
final class TransferReceiptParser {

    private TransferReceiptParser() {
    }

    private static final Pattern AMOUNT_LINE = Pattern.compile(
            "^\\s*[¥￥]\\s*(\\d{1,7}(?:,\\d{3})*[.．]\\d{1,2})\\s*$");

    private static final Pattern AMOUNT_ANY = Pattern.compile(
            "[¥￥]\\s*(\\d{1,7}(?:,\\d{3})*[.．]\\d{1,2})");

    private static final Pattern DATE_TIME = Pattern.compile(
            "(\\d{4})\\s*年\\s*(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*日\\s*"
                    + "(\\d{1,2})\\s*[:：]\\s*(\\d{2})(?:\\s*[:：]\\s*(\\d{2}))?");

    static boolean looksLike(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String n = normalize(text);
        boolean received = n.contains("你已收款")
                || n.contains("资金已存入零钱")
                || (n.contains("收款") && n.contains("存入零钱"));
        return received && (n.contains("转账时间") || n.contains("收款时间"));
    }

    /**
     * ML Kit 对这类手写体截图会把「已收款 / 收款时间 / 资金」认成形近字，
     * 例如「你乙收部，資全し存入零钱」「收壽时间」。只归一化用于判定的短语，
     * 不替换金额和日期数字。
     */
    private static String normalize(String text) {
        return text.replace("你乙收部", "你已收款")
                .replace("收部", "收款")
                .replace("收壽", "收款")
                .replace("收寿", "收款")
                .replace("資", "资")
                .replace("资全し", "资金已")
                .replace("资全", "资金");
    }

    static ParsedTxn parse(String text, long capturedAt) {
        ParsedTxn txn = new ParsedTxn();
        txn.pkg = ScreenshotPayParser.PKG;
        txn.sourceName = ScreenshotPayParser.SOURCE_NAME;
        txn.billSource = Bill.SOURCE_SCREENSHOT;
        txn.title = "收款到账";
        txn.text = text == null ? "" : text.trim();
        String norm = normalize(txn.text);

        long fen = extractAmount(txn.text);
        if (fen <= 0) {
            txn.confidence = 0;
            txn.addEvidence("不是收款截图");
            return txn;
        }
        txn.amountFen = fen;
        txn.amountRaw = "¥" + (fen / 100.0);

        txn.kind = Bill.KIND_COLLECTION;
        txn.type = Bill.TYPE_INCOME;

        // 收款页只显示「你已收款」，不显示付款人；用渠道名兜底，避免账单空白。
        txn.merchant = norm.contains("支付宝") ? "支付宝收款" : "微信收款";
        txn.addEvidence("识别到收款到账");
        txn.addEvidence("金额带 ¥");
        if (norm.contains("资金已存入零钱")) {
            txn.addEvidence("资金已存入零钱");
        }

        long time = findReceiveTime(norm);
        txn.txnTime = time > 0 ? time : capturedAt;
        txn.confidence = 95;
        return txn;
    }

    private static long extractAmount(String text) {
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            Matcher m = AMOUNT_LINE.matcher(line);
            if (m.find()) {
                return toFen(m.group(1));
            }
        }
        Matcher m = AMOUNT_ANY.matcher(text);
        return m.find() ? toFen(m.group(1)) : 0;
    }

    private static long toFen(String raw) {
        try {
            return Math.round(Double.parseDouble(raw.replace(",", "").replace('．', '.')) * 100);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static long findReceiveTime(String text) {
        String[] lines = text.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].contains("收款时间")) {
                continue;
            }
            // 常见是「收款时间」一行，日期时间在下一行；也有 OCR 粘成一行。
            for (int j = i; j <= i + 1 && j < lines.length; j++) {
                long time = parseDateTime(lines[j]);
                if (time > 0) {
                    return time;
                }
            }
        }
        return 0;
    }

    private static long parseDateTime(String raw) {
        Matcher m = DATE_TIME.matcher(raw);
        if (!m.find()) {
            return 0;
        }
        try {
            Calendar c = Calendar.getInstance();
            c.clear();
            c.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1,
                    Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)),
                    Integer.parseInt(m.group(5)), m.group(6) == null ? 0 : Integer.parseInt(m.group(6)));
            return c.getTimeInMillis();
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
