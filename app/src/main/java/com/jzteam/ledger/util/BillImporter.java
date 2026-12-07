package com.jzteam.ledger.util;

import android.util.Xml;

import com.jzteam.ledger.db.Bill;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 账单导入：把支付宝 / 微信导出的 CSV 或 xlsx 解析成 Bill。
 *
 * 三个现实问题：
 * 1. 支付宝导出的 CSV 常为 GBK，微信为 UTF-8：先严格 UTF-8 解码，失败再退 GBK。
 * 2. 两边列名不同：用表头关键字定位列，而不是写死下标。
 * 3. 微信新版账单发的是 xlsx（Excel 工作簿，本质是个 zip 包着一堆 XML），
 *    这里不引 Apache POI —— 它在 Android 上要 java.awt，还平白多几 MB，
 *    自己解包读 sharedStrings.xml + sheet1.xml 就够解析这种规整表格。
 */
public final class BillImporter {

    private BillImporter() {
    }

    public static class Result {
        public String source = "未识别";
        public final List<Bill> bills = new ArrayList<>();
        /** 文件覆盖的日期区间（含被判为重复的行）：对账要按这个区间找「通知有、账单无」 */
        public String dateFrom;
        public String dateTo;
        public int duplicates;
        public int skipped;
        /** 银行流水里自己转自己/充值提现，避免重复计入收支 */
        public int internalTransfers;
        /** PDF 没有文字层、行格式不匹配等失败原因，供界面提示 */
        public String error;
        public int expenseCount;
        public int incomeCount;
        public long expenseSum;
        public long incomeSum;
    }

    private static final String[][] EXPENSE_RULES = {
            {"餐饮", "餐", "饭", "外卖", "咖啡", "奶茶", "早餐", "食堂", "小吃", "烧烤", "火锅", "面", "饮",
                    "肯德基", "kfc", "麦当劳", "汉堡", "披萨", "必胜客", "星巴克", "瑞幸", "蜜雪",
                    "麻辣烫", "香锅", "米线", "螺蛳粉", "饺", "包子", "粥", "烧鸭", "烤鸭", "炸鸡",
                    "膳食", "桃李", "美食"},
            {"交通", "地铁", "公交", "打车", "出租", "滴滴", "高铁", "火车", "机票", "机场", "加油", "停车", "单车",
                    "骑行", "乘车", "一卡通", "交通卡", "高德", "哈啰", "青桔", "车费", "车票"},
            {"购物", "超市", "商场", "淘宝", "天猫", "京东", "拼多多", "便利店", "服装", "服饰", "日用", "百货", "数码",
                    "电商", "抖音", "快手", "唯品会", "苏宁", "书店"},
            {"学习", "书", "课程", "培训", "学费", "文具", "教育", "考试", "学院", "学校"},
            {"娱乐", "电影", "游戏", "视频", "会员", "ktv", "演出", "门票", "旅游"},
            {"医疗", "药", "医院", "诊所", "体检", "挂号", "口腔"},
            {"房租", "房租", "物业", "水费", "电费", "燃气", "宽带", "话费", "网费", "联通", "移动", "电信"}
    };

    private static final String[][] INCOME_RULES = {
            {"兼职工资", "工资", "薪", "兼职", "劳务", "实习"},
            {"红包", "红包", "转账"},
            {"奖金", "奖金", "奖", "补贴"},
            {"理财", "理财", "利息", "基金", "收益", "分红"}
    };

    /** 银行流水行：日期 时间 摘要 交易金额 本次余额 其余列 */
    private static final Pattern BANK_ROW_START =
            Pattern.compile("^\\d{8}\\s+\\d{6}\\s+.+$");
    private static final Pattern BANK_ROW = Pattern.compile(
            "^(\\d{8})\\s+(\\d{6})\\s+(\\S+)\\s+([+-]?\\d[\\d,]*\\.\\d{2})\\s+"
                    + "([+-]?\\d[\\d,]*\\.\\d{2})\\s*(.*)$");
    /** 日志号：农行常见 I228309673，也可能是 0000000001 或 -- */
    private static final Pattern BANK_LOG = Pattern.compile(
            "(?:^|\\s)(--|[A-Z0-9]{6,})(?=\\s|$)");
    private static final String[] BANK_CHANNELS = {
            "电子商务", "超级网银", "零钱通提现", "个人活期结息", "手机银行", "柜面"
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
        return parseRows(parseCsv(text), existingExtIds, new Result());
    }

    /** PDF 文件头：%PDF */
    public static boolean isPdf(byte[] data) {
        return data != null && data.length >= 4
                && data[0] == 0x25 && data[1] == 0x50
                && data[2] == 0x44 && data[3] == 0x46;
    }

    /**
     * 银行流水 PDF 抽出的文字 → 账单。
     *
     * <p>银行导出格式和支付宝/微信完全不同：没有表头列、没有「收/支」字段，
     * 一笔交易在 PDF 里会跨多行（对手信息和附言会换行）。这里先按「日期 + 时间」
     * 把行聚成交易块，再用交易金额的正负判断收支，日志号做去重。
     */
    public static Result parseBankText(String text, Set<String> existingExtIds) {
        Result result = new Result();
        result.source = detectBankSource(text);
        if (text == null || text.trim().isEmpty()) {
            result.error = "pdf_empty";
            return result;
        }

        List<String> lines = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }

        List<List<String>> blocks = new ArrayList<>();
        List<String> current = null;
        for (String line : lines) {
            if (BANK_ROW_START.matcher(line).matches()) {
                current = new ArrayList<>();
                blocks.add(current);
            }
            if (current != null) {
                current.add(line);
            }
        }

        Set<String> seen = new HashSet<>();
        if (existingExtIds != null) {
            seen.addAll(existingExtIds);
        }
        for (List<String> block : blocks) {
            String joined = joinCompact(block);
            Matcher m = BANK_ROW.matcher(joined);
            if (!m.matches()) {
                result.skipped++;
                continue;
            }

            String date = bankDate(m.group(1));
            String time = m.group(2);
            String summary = m.group(3).trim();
            String amountRaw = m.group(4).replace(",", "");
            String balanceRaw = m.group(5).replace(",", "");
            String rest = m.group(6).trim();
            long signedFen = toFen(amountRaw);
            if (date == null || signedFen == 0) {
                result.skipped++;
                continue;
            }

            String party = "";
            String logId = null;
            String tail = rest;
            Matcher lm = BANK_LOG.matcher(rest);
            if (lm.find()) {
                party = rest.substring(0, lm.start()).trim();
                logId = lm.group(1);
                tail = rest.substring(lm.end()).trim();
            }

            String channel = "";
            String memo = tail;
            for (String known : BANK_CHANNELS) {
                if (tail.startsWith(known)) {
                    channel = known;
                    memo = tail.substring(known.length()).trim();
                    break;
                }
            }
            if (channel.isEmpty()) {
                for (String known : BANK_CHANNELS) {
                    int index = tail.indexOf(known);
                    if (index >= 0) {
                        channel = known;
                        memo = (tail.substring(0, index) + " "
                                + tail.substring(index + known.length())).trim();
                        break;
                    }
                }
            }

            if (isInternalBankTransfer(summary, channel, memo)) {
                result.internalTransfers++;
                continue;
            }

            String extId = bankExtId(logId, date, time, amountRaw, balanceRaw, party, memo);
            if (seen.contains(extId)) {
                result.duplicates++;
                continue;
            }
            seen.add(extId);

            boolean expense = signedFen < 0;
            if (result.dateFrom == null || date.compareTo(result.dateFrom) < 0) {
                result.dateFrom = date;
            }
            if (result.dateTo == null || date.compareTo(result.dateTo) > 0) {
                result.dateTo = date;
            }

            Bill bill = new Bill();
            bill.type = expense ? Bill.TYPE_EXPENSE : Bill.TYPE_INCOME;
            bill.category = mapBankCategory(bill.type, summary, party, memo);
            bill.amount = Math.abs(signedFen);
            bill.date = date;
            bill.note = buildNote(party, memo.isEmpty() ? summary : memo);
            bill.merchant = party.isEmpty() ? summary : party;
            bill.createdAt = System.currentTimeMillis();
            bill.extId = extId;
            bill.source = Bill.SOURCE_IMPORT;
            result.bills.add(bill);

            if (expense) {
                result.expenseCount++;
                result.expenseSum += bill.amount;
            } else {
                result.incomeCount++;
                result.incomeSum += bill.amount;
            }
        }

        if (result.bills.isEmpty() && result.error == null) {
            result.error = "no_bank_rows";
        }
        return result;
    }

    private static String detectBankSource(String text) {
        if (text == null) {
            return "银行流水";
        }
        if (text.contains("中国农业银行")) {
            return "农业银行流水";
        }
        if (text.contains("中国工商银行")) {
            return "工商银行流水";
        }
        if (text.contains("中国建设银行")) {
            return "建设银行流水";
        }
        if (text.contains("中国银行")) {
            return "中国银行流水";
        }
        if (text.contains("招商银行")) {
            return "招商银行流水";
        }
        return "银行流水";
    }

    private static String bankDate(String raw) {
        if (raw == null || !raw.matches("\\d{8}")) {
            return null;
        }
        return raw.substring(0, 4) + "-" + raw.substring(4, 6) + "-" + raw.substring(6);
    }

    private static String bankExtId(String logId, String date, String time,
                                    String amount, String balance, String party, String memo) {
        if (logId != null && !"--".equals(logId)) {
            // 前缀避免和支付宝/微信的交易单号撞车；同一份流水重复导入仍然稳定
            return "BANK:" + logId;
        }
        String seed = date + "|" + time + "|" + amount + "|" + balance + "|" + party + "|" + memo;
        return "BANK:" + UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isInternalBankTransfer(String summary, String channel, String memo) {
        String all = (summary + " " + channel + " " + memo).replaceAll("\\s+", "");
        if (all.contains("微信零钱充值") || all.contains("零钱充值账户")) {
            return true;
        }
        return ("代付".equals(summary) || "银联入账".equals(summary))
                && (all.contains("零钱提现") || all.contains("零钱通提现"));
    }

    private static String mapBankCategory(int type, String summary, String party, String memo) {
        if (type == Bill.TYPE_INCOME) {
            if (summary.contains("结息") || summary.contains("利息")) {
                return "理财";
            }
            if (summary.contains("转存") || summary.contains("转账")) {
                return party.contains("学院") || party.contains("学校") || party.contains("大学")
                        ? "兼职工资" : "其他";
            }
        }
        if (type == Bill.TYPE_EXPENSE && summary.contains("转账")) {
            return "其他";
        }
        return mapCategory(type, summary + " " + party + " " + memo);
    }

    private static String joinCompact(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(line);
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    /** 行数据 → Bill：CSV 和 xlsx 共用这一段，表头识别和分类映射只写一次 */
    private static Result parseRows(List<List<String>> rows, Set<String> existingExtIds,
                                    Result result) {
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
            // 微信把「充值 / 提现 / 零钱通存取 / 信用卡还款」这类记成「/」，属于中性交易：
            // 既不是支出也不是收入。不拦掉的话，一笔 1500 元的提现会被算成消费
            if (typeText.isEmpty() || "/".equals(typeText) || typeText.contains("不计")) {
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
            if (result.dateFrom == null || date.compareTo(result.dateFrom) < 0) {
                result.dateFrom = date;
            }
            if (result.dateTo == null || date.compareTo(result.dateTo) > 0) {
                result.dateTo = date;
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
            // 交易对方单独存一份商户：对账要靠它区分「同额同日的两笔不同消费」，
            // 备注里掺了商品名，拿来比对会把两笔不同的账认成同一笔
            bill.merchant = party == null || party.trim().isEmpty() ? null : party.trim();
            bill.createdAt = System.currentTimeMillis();
            bill.extId = extId;
            // 来源标记为导入：对账时靠它区分「通知记的」和「账单补的」
            bill.source = Bill.SOURCE_IMPORT;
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

    // ---------------- xlsx（微信新版账单） ----------------

    /** xlsx 本质是 zip 包，前 4 字节固定是 PK\x03\x04 */
    public static boolean isXlsx(byte[] data) {
        return data != null && data.length > 4
                && data[0] == 0x50 && data[1] == 0x4B
                && (data[2] == 0x03 || data[2] == 0x05)
                && (data[3] == 0x04 || data[3] == 0x06);
    }

    /**
     * 解析 xlsx：解包 → 读 sharedStrings.xml 的文本表 → 读第一张工作表的行。
     *
     * <p>只覆盖「一个 sheet、规整行列」的账单文件；合并单元格、公式、多 sheet
     * 这些不在支持范围，遇到就当普通文本读，最多是缺几格。
     */
    public static Result parseXlsx(byte[] data, Set<String> existingExtIds) {
        Result result = new Result();
        List<String> shared = new ArrayList<>();
        byte[] sheetXml = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if ("xl/sharedStrings.xml".equals(name)) {
                    shared = readSharedStrings(readEntry(zip));
                } else if (sheetXml == null && name.startsWith("xl/worksheets/sheet")
                        && name.endsWith(".xml")) {
                    sheetXml = readEntry(zip);
                }
            }
        } catch (Exception e) {
            return result;
        }
        if (sheetXml == null) {
            return result;
        }
        return parseRows(readSheet(sheetXml, shared), existingExtIds, result);
    }

    private static byte[] readEntry(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    /** sharedStrings.xml：每个 &lt;si&gt; 是一段文本，单元格 t="s" 时用下标取 */
    private static List<String> readSharedStrings(byte[] xml) {
        List<String> list = new ArrayList<>();
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(new ByteArrayInputStream(xml), "UTF-8");
            StringBuilder cur = null;
            int ev;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String n = p.getName();
                    if ("si".equals(n)) {
                        cur = new StringBuilder();
                    } else if ("t".equals(n) && cur != null) {
                        cur.append(p.nextText());
                    }
                } else if (ev == XmlPullParser.END_TAG && "si".equals(p.getName())) {
                    list.add(cur == null ? "" : cur.toString());
                    cur = null;
                }
            }
        } catch (Exception ignored) {
            // 读不出来就当没有共享字符串，后面单元格显示为空
        }
        return list;
    }

    /** sheet1.xml：&lt;row&gt; 里一串 &lt;c&gt;，r 属性是列号（A1/C7），可能跳列要补空 */
    private static List<List<String>> readSheet(byte[] xml, List<String> shared) {
        List<List<String>> rows = new ArrayList<>();
        try {
            XmlPullParser p = Xml.newPullParser();
            p.setInput(new ByteArrayInputStream(xml), "UTF-8");
            List<String> row = null;
            StringBuilder cell = null;
            String cellType = null;
            int col = 0;
            int ev;
            while ((ev = p.next()) != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    String n = p.getName();
                    if ("row".equals(n)) {
                        row = new ArrayList<>();
                        col = 0;
                    } else if ("c".equals(n) && row != null) {
                        cellType = p.getAttributeValue(null, "t");
                        int idx = columnIndex(p.getAttributeValue(null, "r"));
                        if (idx >= 0) {
                            col = idx;
                        }
                        cell = new StringBuilder();
                    } else if (("v".equals(n) || "t".equals(n)) && cell != null) {
                        cell.append(p.nextText());
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    String n = p.getName();
                    if ("c".equals(n) && row != null && cell != null) {
                        while (row.size() < col) {
                            row.add("");
                        }
                        row.add(cellValue(cellType, cell.toString(), shared));
                        col++;
                        cell = null;
                        cellType = null;
                    } else if ("row".equals(n) && row != null) {
                        if (!(row.size() == 1 && row.get(0).isEmpty())) {
                            rows.add(row);
                        }
                        row = null;
                    }
                }
            }
        } catch (Exception ignored) {
            // 中途失败就保留已经读到的行
        }
        return rows;
    }

    /** "C12" → 2；取不到列号返回 -1，调用方按顺序继续 */
    private static int columnIndex(String ref) {
        if (ref == null || ref.isEmpty()) {
            return -1;
        }
        int n = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                n = n * 26 + (c - 'A' + 1);
            } else if (c >= 'a' && c <= 'z') {
                n = n * 26 + (c - 'a' + 1);
            } else {
                break;
            }
        }
        return n == 0 ? -1 : n - 1;
    }

    /** t="s" 是共享字符串下标；str/inlineStr/数字/布尔直接用原文 */
    private static String cellValue(String type, String raw, List<String> shared) {
        if (type == null || type.isEmpty()) {
            return raw == null ? "" : raw.trim();
        }
        if ("s".equals(type)) {
            try {
                int idx = Integer.parseInt(raw.trim());
                return idx >= 0 && idx < shared.size() ? shared.get(idx) : "";
            } catch (NumberFormatException e) {
                return "";
            }
        }
        return raw == null ? "" : raw.trim();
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

    private static int findHeader(List<List<String>> rows, Result result) {
        // 微信真实账单前面有十几行说明（标题、昵称、时间范围、笔数统计、4 条注释），
        // 表头在第 16~18 行左右；只扫前 12 行会直接判成「不是账单」。
        // 扫到 60 行足够覆盖支付宝/微信的正常头部，又不会被超长明细拖慢。
        for (int i = 0; i < Math.min(rows.size(), 60); i++) {
            String joined = joinRow(rows.get(i));
            // 两家账单都有「收/支」列，只凭它会把支付宝认成微信。
            // 区分只能靠「表头独有的列」：微信有「交易单号/商户单号」，支付宝有「商家订单号/交易分类」。
            // 切忌用「微信支付账单」「支付宝」这类标题词——文件第一行就是标题，
            // 把标题当表头会让整份文件解析出 0 行（金额列根本不存在）。
            if (!joined.contains("金额")) {
                continue;
            }
            boolean wechat = joined.contains("交易单号") || joined.contains("商户单号");
            boolean alipay = joined.contains("商家订单号") || joined.contains("交易分类");
            if (wechat && !alipay) {
                result.source = "微信支付";
                return i;
            }
            if (alipay && !wechat) {
                result.source = "支付宝";
                return i;
            }
            if (joined.contains("收/支")) {
                // 兜底：两家之外的同类表格，至少还能当账单解析
                result.source = "账单文件";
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

    /** 支持 2026-12-05 12:00:00 / 2026/12/5 / 2026年12月5日 / Excel 日期序列号 */
    private static String normalizeDate(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String trimmed = raw.trim();
        // Excel 会把日期存成 1900 基准的序列号（2026 年约 46000）。
        // 账单文件里时间列通常是文本，但用 Excel 另存过的文件会变成这种数字。
        if (trimmed.matches("\\d{4,6}(\\.\\d+)?")) {
            try {
                double serial = Double.parseDouble(trimmed);
                if (serial > 20000 && serial < 80000) {
                    long ms = Math.round((serial - 25569d) * 86400000d);
                    java.text.SimpleDateFormat f =
                            new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
                    f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                    return f.format(new java.util.Date(ms));
                }
            } catch (NumberFormatException ignored) {
                // 落到下面的文本解析
            }
        }
        String s = trimmed.replace("年", "-").replace("月", "-").replace("日", "")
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
