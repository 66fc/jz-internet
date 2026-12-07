package com.jzteam.ledger.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.jzteam.ledger.db.Bill;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

/**
 * 账单导入解析的回归测试。
 * <p>
 * 覆盖三类容易出错的地方：
 * <ul>
 *   <li>金额换算：{@code longValue()} 截断小数 vs HALF_UP 四舍五入</li>
 *   <li>去重：已有单号必须跳过，同一次导入内的重复也要跳过</li>
 *   <li>CSV 解析：引号内的逗号/换行不能把行拆坏</li>
 * </ul>
 */
public class BillImporterTest {

    private static Set<String> none() {
        return new HashSet<>();
    }

    // ---------------- 小账本格式 ----------------

    private static final String LEDGER_CSV =
            "日期,类型,分类,金额(元),备注\n"
                    + "2026-12-01,支出,餐饮,25.50,午饭\n"
                    + "2026-12-02,收入,兼职工资,800.00,家教\n"
                    + "2026-12-03,支出,交通,6.00,地铁\n";

    @Test
    public void parse_识别小账本格式() {
        BillImporter.Result r = BillImporter.parse(LEDGER_CSV, none());
        assertEquals("小账本", r.source);
        assertEquals(3, r.bills.size());
        assertEquals(2, r.expenseCount);
        assertEquals(1, r.incomeCount);
    }

    @Test
    public void parse_金额转分正确() {
        BillImporter.Result r = BillImporter.parse(LEDGER_CSV, none());
        assertEquals(2550L, r.bills.get(0).amount);
        assertEquals(80000L, r.bills.get(1).amount);
        assertEquals(600L, r.bills.get(2).amount);
    }

    @Test
    public void parse_合计正确() {
        BillImporter.Result r = BillImporter.parse(LEDGER_CSV, none());
        assertEquals(2550L + 600L, r.expenseSum);
        assertEquals(80000L, r.incomeSum);
    }

    @Test
    public void parse_类型与日期正确() {
        BillImporter.Result r = BillImporter.parse(LEDGER_CSV, none());
        assertEquals(Bill.TYPE_EXPENSE, r.bills.get(0).type);
        assertEquals(Bill.TYPE_INCOME, r.bills.get(1).type);
        assertEquals("2026-12-01", r.bills.get(0).date);
    }

    // ---------------- 金额精度（关键） ----------------

    @Test
    public void parse_金额四舍五入而非截断() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,12.345,测试\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        // 12.345 元 = 1234.5 分 → HALF_UP 得 1235
        // 若用 longValue() 截断会得 1234，白丢 0.5 分
        assertEquals(1235L, r.bills.get(0).amount);
    }

    @Test
    public void parse_金额带货币符号与千分位() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,\"¥1,234.56\",测试\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(123456L, r.bills.get(0).amount);
    }

    @Test
    public void parse_金额为零或负数跳过() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,0,零\n"
                + "2026-12-02,支出,餐饮,-5,负\n"
                + "2026-12-03,支出,餐饮,10,正常\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
        assertEquals(2, r.skipped);
    }

    @Test
    public void parse_金额无法识别跳过() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,abc,乱码\n"
                + "2026-12-02,支出,餐饮,10,正常\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
        assertEquals(1, r.skipped);
    }

    // ---------------- 日期 ----------------

    @Test
    public void parse_多种日期格式() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,10,横杠\n"
                + "2026/12/02,支出,餐饮,10,斜杠\n"
                + "2026年12月3日,支出,餐饮,10,中文\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(3, r.bills.size());
        assertEquals("2026-12-01", r.bills.get(0).date);
        assertEquals("2026-12-02", r.bills.get(1).date);
        assertEquals("2026-12-03", r.bills.get(2).date);
    }

    @Test
    public void parse_非法日期跳过() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-13-01,支出,餐饮,10,月份越界\n"
                + "2026-12-32,支出,餐饮,10,日期越界\n"
                + "乱码,支出,餐饮,10,非日期\n"
                + "2026-12-01,支出,餐饮,10,正常\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
        assertEquals(3, r.skipped);
    }

    // ---------------- 去重 ----------------

    @Test
    public void parse_已有单号跳过() {
        String csv = "交易时间,收/支,金额(元),交易单号\n"
                + "2026-12-01 12:00:00,支出,25.00,ORDER001\n"
                + "2026-12-02 12:00:00,支出,30.00,ORDER002\n";
        Set<String> existing = new HashSet<>();
        existing.add("ORDER001");
        BillImporter.Result r = BillImporter.parse(csv, existing);
        assertEquals(1, r.bills.size());
        assertEquals(1, r.duplicates);
        assertEquals("ORDER002", r.bills.get(0).extId);
    }

    @Test
    public void parse_同一次导入内的重复也跳过() {
        String csv = "交易时间,收/支,金额(元),交易单号\n"
                + "2026-12-01 12:00:00,支出,25.00,ORDER001\n"
                + "2026-12-01 12:00:00,支出,25.00,ORDER001\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
        assertEquals(1, r.duplicates);
    }

    @Test
    public void parse_无单号不去重() {
        // 手记账单没有 ext_id，不该被当成重复丢掉
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,25.00,第一笔\n"
                + "2026-12-01,支出,餐饮,25.00,第二笔\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(2, r.bills.size());
        assertNull(r.bills.get(0).extId);
    }

    // ---------------- CSV 解析健壮性 ----------------

    @Test
    public void parse_引号内的逗号不拆列() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,25.00,\"午饭,加饮料\"\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
        assertTrue(r.bills.get(0).note.contains("午饭,加饮料"));
    }

    @Test
    public void parse_转义双引号() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,25.00,\"他说\"\"你好\"\"\"\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
        assertTrue(r.bills.get(0).note.contains("\""));
    }

    @Test
    public void parse_空行被忽略() {
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "\n"
                + "2026-12-01,支出,餐饮,25.00,正常\n"
                + "\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
    }

    @Test
    public void parse_CRLF换行() {
        String csv = "日期,类型,分类,金额(元),备注\r\n"
                + "2026-12-01,支出,餐饮,25.00,正常\r\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
    }

    // ---------------- 异常输入 ----------------

    @Test
    public void parse_空文本返回空结果() {
        BillImporter.Result r = BillImporter.parse("", none());
        assertTrue(r.bills.isEmpty());
        assertEquals("未识别", r.source);
    }

    @Test
    public void parse_没有表头返回空结果() {
        BillImporter.Result r = BillImporter.parse("随便一段文字\n没有表头", none());
        assertTrue(r.bills.isEmpty());
    }

    @Test
    public void parse_缺金额列返回空结果() {
        // 有日期但没金额列：无法折算，整批放弃
        String csv = "日期,类型,分类,备注\n2026-12-01,支出,餐饮,测试\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertTrue(r.bills.isEmpty());
    }

    @Test
    public void parse_不抛异常() {
        // 任何脏数据都不能让导入流程崩（否则用户点了没反应也没提示）
        String[] dirty = {"", "   ", "\n\n\n", "a,b,c", "日期", ",,,,,"};
        for (String text : dirty) {
            assertNotNull(BillImporter.parse(text, none()));
        }
    }

    // ---------------- 备注长度 ----------------

    @Test
    public void parse_备注不超过上限() {
        StringBuilder longNote = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            longNote.append('字');
        }
        String csv = "日期,类型,分类,金额(元),备注\n"
                + "2026-12-01,支出,餐饮,25.00," + longNote + "\n";
        BillImporter.Result r = BillImporter.parse(csv, none());
        assertEquals(1, r.bills.size());
        // 与记一笔页的 maxLength 保持一致，超长要截断而不是整条丢弃
        assertTrue("备注应被截断，实际长度 " + r.bills.get(0).note.length(),
                r.bills.get(0).note.length() <= 40);
    }

    // ---------------- 银行流水 PDF ----------------

    /** 农行 PDF 抽出的文字：一笔交易可能跨多行，日志号和渠道在金额后面 */
    private static final String ABC_TEXT =
            "中国农业银行账户活期交易明细清单\n"
                    + "交易日期 交易时间 交易摘要 交易金额 本次余额 对手信息 日 志 号 交易渠道 交易附言\n"
                    + "20261204 202826 抖音支付 -13.90 184.24 闪跃运动羽毛球 I228309673 电子商务 "
                    + "NA2026120400125841862628330100000闪跃运动羽毛球\n"
                    + "20261202 235255 代付 +600.00 798.63 刘畅 H275728590 电子商务 "
                    + "NG20261202022022968468218S0210401微信零钱提现财付通\n"
                    + "20251221 000000 结息 +0.08 7454.39 -- 0000000001 个人活期结息\n"
                    + "20251220 120000 财付通 -172.00 754.39 微信支付微信零钱\n"
                    + "充值账户 J123456789 电子商务 UA1202625188446917微信支付-微信零钱充值账户\n";

    @Test
    public void parseBankText_识别农行流水() {
        BillImporter.Result r = BillImporter.parseBankText(ABC_TEXT, none());
        assertEquals("农业银行流水", r.source);
        assertEquals(2, r.bills.size());
        assertEquals(1, r.expenseCount);
        assertEquals(1, r.incomeCount);
        assertEquals(2, r.internalTransfers);
        assertEquals(1390L, r.expenseSum);
        assertEquals(8L, r.incomeSum);
        assertEquals("2025-12-21", r.dateFrom);
        assertEquals("2026-12-04", r.dateTo);
    }

    @Test
    public void parseBankText_日志号做去重() {
        Set<String> existing = new HashSet<>();
        existing.add("BANK:I228309673");
        BillImporter.Result r = BillImporter.parseBankText(ABC_TEXT, existing);
        assertEquals(1, r.bills.size());
        assertEquals(1, r.duplicates);
    }

    @Test
    public void parseBankText_跳过零钱充值提现() {
        BillImporter.Result r = BillImporter.parseBankText(ABC_TEXT, none());
        assertEquals(2, r.internalTransfers);
        for (Bill bill : r.bills) {
            assertTrue("不应把零钱充值/提现记成收支",
                    !bill.merchant.contains("零钱") && !bill.note.contains("零钱"));
        }
    }

    @Test
    public void parseBankText_备注截断且带对手() {
        BillImporter.Result r = BillImporter.parseBankText(ABC_TEXT, none());
        Bill first = r.bills.get(0);
        assertEquals("闪跃运动羽毛球", first.merchant);
        assertTrue(first.note.startsWith("闪跃运动羽毛球"));
        assertTrue(first.note.length() <= 40);
    }

    @Test
    public void parseBankText_空文本给出原因() {
        BillImporter.Result r = BillImporter.parseBankText("", none());
        assertTrue(r.bills.isEmpty());
        assertEquals("pdf_empty", r.error);
    }

    @Test
    public void parseBankText_非流水不抛异常() {
        BillImporter.Result r = BillImporter.parseBankText("这只是一份普通 PDF\n没有交易行", none());
        assertTrue(r.bills.isEmpty());
        assertEquals("no_bank_rows", r.error);
    }

    // ---------------- 解码 ----------------

    @Test
    public void decode_UTF8正常() {
        String text = "日期,类型,分类,金额(元),备注\n2026-12-01,支出,餐饮,25.00,午饭\n";
        String decoded = BillImporter.decode(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(decoded.contains("餐饮"));
    }

    @Test
    public void decode_GBK回退() {
        // 支付宝导出常为 GBK
        byte[] gbk = "餐饮".getBytes(java.nio.charset.Charset.forName("GBK"));
        String decoded = BillImporter.decode(gbk);
        assertEquals("餐饮", decoded);
    }

    @Test
    public void decode_不抛异常() {
        // 非法字节序列也不能崩：最差退回 GBK 解出乱码，至少流程能继续
        byte[] garbage = {(byte) 0xFF, (byte) 0xFE, (byte) 0x00, (byte) 0x41};
        assertNotNull(BillImporter.decode(garbage));
    }
}
