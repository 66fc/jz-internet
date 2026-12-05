package com.jzteam.ledger.util;

import com.jzteam.ledger.db.Bill;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 账单导入：把支付宝 / 微信导出的 CSV 解析成 Bill。
 *
 * 两个现实问题：
 * 1. 支付宝导出的 CSV 常为 GBK，微信为 UTF-8：先严格 UTF-8 解码，失败再退 GBK。
 * 2. 两边列名不同：用表头关键字定位列，而不是写死下标。
 */
public final class BillImporter {

    private BillImporter() {
    }

    public static class Result {
        public String source = "未识别";
        public final List<Bill> bills = new ArrayList<>();
        public int duplicates;
        public int skipped;
        public int expenseCount;
        public int incomeCount;
        public long expenseSum;
        public long incomeSum;
    }

    private static final String[][] EXPENSE_RULES = {
            {"餐饮", "餐", "饭", "外卖", "咖啡", "奶茶", "早餐", "食堂", "小吃", "烧烤", "火锅", "面", "饮"},
            {"交通", "地铁", "公交", "打车", "出租", "滴滴", "高铁", "火车", "机票", "机场", "加油", "停车", "单车"},
            {"购物", "超市", "商场", "淘宝", "天猫", "京东", "拼多多", "便利店", "服装", "服饰", "日用", "百货", "数码"},
            {"学习", "书", "课程", "培训", "学费", "文具", "教育", "考试"},
            {"娱乐", "电影", "游戏", "视频", "会员", "ktv", "演出", "门票", "旅游"},
            {"医疗", "药", "医院", "诊所", "体检", "挂号", "口腔"},
            {"房租", "房租", "物业", "水费", "电费", "燃气", "宽带", "话费", "网费"}
    };

    private static final String[][] INCOME_RULES = {
            {"兼职工资", "工资", "薪", "兼职", "劳务", "实习"},
            {"红包", "红包", "转账"},
            {"奖金", "奖金", "奖", "补贴"},
            {"理财", "理财", "利息", "基金", "收益", "分红"}
    };

    /** UTF-8 严格解码，失败回退 GBK（支付宝导出格式） */
    public static String decode(byte[] data) {
        try {
            return Charset.forName("UTF-8").newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException e) {
            return new String(data, Charset.forName("GBK"));
        }
    }

    public static Result parse(String text, Set<String> existingExtIds) {
        Result result = new Result();
        List<List<String>> rows = parseCsv(text);
        if (rows.isEmpty()) {
            return result;
        }

        int headerIndex = findHeader(rows, result);
        if (headerIndex < 0) {
            return result;
        }

        List<String> header = rows.get(headerIndex);
        int iTime = indexOfAny(header, "交易时间", "交易创建时间", "创建时间", "日期", "时间");
        int iType = indexOfAny(header, "收/支", "收支", "类型");
        int iAmount = indexOfAny(header, "金额(元)", "金额（元）", "金额");
        int iParty = indexOfAny(header, "交易对方", "对方", "商户名称", "商户");
        int iGoods = indexOfAny(header, "商品说明", "商品", "备注");
        int iCat = indexOfAny(header, "交易分类", "分类");
        int iNo = indexOfAny(header, "交易单号", "交易订单号", "订单号", "商户单号");
        if (iTime < 0 || iAmount < 0) {
            return result;
        }

        Set<String> seen = new HashSet<>(existingExtIds);
        for (int i = headerIndex + 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row.size() <= iAmount) {
                continue;
            }
            String date = normalizeDate(cell(row, iTime));
            long fen = toFen(cell(row, iAmount));
            if (date == null || fen <= 0) {
                result.skipped++;
                continue;
            }

            String typeText = cell(row, iType);
            if (typeText.contains("不计")) {
                result.skipped++;
                continue;
            }
            boolean expense = !typeText.contains("收入");

            String party = cell(row, iParty);
            String goods = cell(row, iGoods);
            String extId = cell(row, iNo);
            if (extId.isEmpty()) {
                extId = null;
            }
            if (extId != null && seen.contains(extId)) {
                result.duplicates++;
                continue;
            }
            if (extId != null) {
                seen.add(extId);
            }

            Bill bill = new Bill();
            bill.type = expense ? Bill.TYPE_EXPENSE : Bill.TYPE_INCOME;
            bill.category = mapCategory(bill.type, cell(row, iCat) + " " + party + " " + goods);
            bill.amount = fen;
            bill.date = date;
            bill.note = buildNote(party, goods);
            bill.createdAt = System.currentTimeMillis();
            bill.extId = extId;
            result.bills.add(bill);

            if (expense) {
                result.expenseCount++;
                result.expenseSum += fen;
            } else {
                result.incomeCount++;
                result.incomeSum += fen;
            }
        }
        return result;
    }

    /**
     * 把一行单元格用逗号拼起来，供表头识别用。
     * <p>
     * 不用 {@code String.join}：那是 API 26 才有的方法，而本应用 minSdk 21，
     * 在 Android 5/6/7 真机上会 {@code NoSuchMethodError}。
     */
    private static String joinRow(List<String> cells) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(cells.get(i));
        }
        return sb.toString();
    }

    private static int findHeader(List<List<String>> rows, Result result) {        for (int i = 0; i < Math.min(rows.size(), 12); i++) {
            String joined = joinRow(rows.get(i));
            if (joined.contains("交易单号") || joined.contains("收/支")) {
                result.source = "微信支付";
                return i;
            }
            if (joined.contains("交易分类") && joined.contains("金额")) {
                result.source = "支付宝";
                return i;
            }
            if (joined.contains("日期") && joined.contains("分类") && joined.contains("金额")) {
                result.source = "小账本";
                return i;
            }
        }
        return -1;
    }

    private static String mapCategory(int type, String haystack) {
        String lower = haystack.toLowerCase(Locale.ROOT);
        String[][] rules = type == Bill.TYPE_EXPENSE ? EXPENSE_RULES : INCOME_RULES;
        for (String[] rule : rules) {
            for (int i = 1; i < rule.length; i++) {
                if (lower.contains(rule[i])) {
                    return rule[0];
                }
            }
        }
        return "其他";
    }

    /** 备注长度上限，和记一笔页的 android:maxLength 保持一致 */
    private static final int NOTE_MAX_LENGTH = 20;

    private static String buildNote(String party, String goods) {
        String note = party == null ? "" : party;
        if (!goods.isEmpty() && !goods.equals(note)) {
            note = note.isEmpty() ? goods : note + " · " + goods;
        }
        // 与手记统一为 20 字：原来导入截 40 字，导入的账单再进编辑页会被输入框截断，
        // 用户看到的是「莫名其妙少了半句」
        return note.length() > NOTE_MAX_LENGTH ? note.substring(0, NOTE_MAX_LENGTH) : note;
    }

    private static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                row.add(field.toString().trim());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(field.toString().trim());
                field.setLength(0);
                if (!(row.size() == 1 && row.get(0).isEmpty())) {
                    rows.add(row);
                }
                row = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString().trim());
            rows.add(row);
        }
        return rows;
    }

    private static String cell(List<String> row, int index) {
        if (index < 0 || index >= row.size()) {
            return "";
        }
        String value = row.get(index);
        return value == null ? "" : value.trim();
    }

    private static int indexOfAny(List<String> header, String... keys) {
        // 关键字优先：先找最精准的列名，避免「交易类型」抢走「收/支」的位置
        for (String key : keys) {
            for (int i = 0; i < header.size(); i++) {
                String name = header.get(i).replace(" ", "");
                if (name.contains(key)) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** 支持 2026-12-05 12:00:00 / 2026/12/5 / 2026年12月5日 */
    private static String normalizeDate(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String s = raw.replace("年", "-").replace("月", "-").replace("日", "")
                .replace("/", "-").replace(".", "-").trim();
        String[] parts = s.split("[-\\s]+");
        if (parts.length < 3) {
            return null;
        }
        try {
            int y = Integer.parseInt(parts[0]);
            int m = Integer.parseInt(parts[1]);
            int d = Integer.parseInt(parts[2]);
            if (y < 2000 || m < 1 || m > 12 || d < 1 || d > 31) {
                return null;
            }
            return String.format(Locale.CHINA, "%04d-%02d-%02d", y, m, d);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long toFen(String raw) {
        String s = raw.replace("¥", "").replace("￥", "").replace("元", "")
                .replace(",", "").replace(" ", "").trim();
        if (s.isEmpty() || "-".equals(s)) {
            return 0;
        }
        try {
            // 四舍五入到整分，并拒绝溢出：
            // longValue() 对小数是截断（12.345 元 → 1234 分，白丢 0.5 分），
            // 对超过 Long.MAX_VALUE 的值是静默回绕成负数，两种都会写进数据库
            return new BigDecimal(s).multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            // 解析不了或超出 long 范围：按「无法识别」处理，由调用方计入 skipped
            return 0;
        }
    }
}
