package com.jzteam.ledger.util;

import com.jzteam.ledger.db.Bill;

import java.util.List;
import java.util.Locale;

/**
 * 账单导出：生成 CSV 文本。
 * 两个关键点：开头写 UTF-8 BOM（否则 Excel 打开中文乱码），金额按「元」保留两位。
 */
public final class CsvExporter {

    private CsvExporter() {
    }

    public static String build(List<Bill> bills) {
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("日期,类型,分类,金额(元),备注\n");
        for (Bill b : bills) {
            sb.append(escape(b.date)).append(',')
                    .append(b.type == Bill.TYPE_EXPENSE ? "支出" : "收入").append(',')
                    .append(escape(b.category)).append(',')
                    .append(String.format(Locale.US, "%.2f", b.amount / 100.0)).append(',')
                    .append(escape(b.note == null ? "" : b.note)).append('\n');
        }
        return sb.toString();
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return '"' + value.replace("\"", "\"\"") + '"';
        }
        return value;
    }
}
