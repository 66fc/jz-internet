package com.jzteam.ledger.export;

import android.content.Context;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.util.Log;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.jzteam.ledger.R;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.util.MoneyUtil;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 把当月账单导出成 CSV，并交给系统分享。
 * <p>
 * 三个技术点：
 * 1）文件位置：`getExternalFilesDir(DIRECTORY_DOCUMENTS)`，属于应用专属目录，
 *    不需要 WRITE_EXTERNAL_STORAGE，也符合 Android 10 起的分区存储；别用 getExternalStorageDirectory()。
 * 2）分享必须走 FileProvider：Android 7.0+ 把 file:// 交给别的应用会抛 FileUriExposedException，
 *    FileProvider 把文件包装成 content:// URI 并临时授权读权限。
 * 3）Excel 打开中文乱码：UTF-8 前面补一个 BOM（EF BB BF），Excel 才认编码。
 */
public final class CsvExporter {

    /** 与 AndroidManifest 里 provider 的 authorities 保持一致 */
    public static final String AUTHORITY_SUFFIX = ".fileprovider";
    private static final String TAG = "CsvExporter";

    private CsvExporter() {
    }

    /**
     * 导出某月账单到 CSV。
     * 耗时操作（查库 + 写文件），调用方必须放在子线程。
     *
     * @return 导出成功返回文件；该月没有任何账单时返回 null（不生成空文件）
     */
    public static File export(Context context, String ym) throws IOException {
        String csv = buildCsv(context, ym);
        if (countLines(csv) <= 1) {
            return null; // 只有表头 = 没有数据
        }

        File dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        if (dir == null) {
            // 外置存储不可用时退回内部目录，功能不至于失败
            dir = new File(context.getFilesDir(), "documents");
        }
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建导出目录: " + dir);
        }

        File file = new File(dir, "bills-" + ym + ".csv");
        // BOM 已由 buildCsv 统一写入，这里不要再手写一遍（会变成双 BOM）
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(csv.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
        return file;
    }

    /** 拼 CSV 文本：表头 + 支出/收入合并按日期倒序 */
    static String buildCsv(Context context, String ym) {
        BillDao dao = new BillDao(context);
        List<Bill> bills = new ArrayList<>();
        bills.addAll(dao.queryByMonth(ym, Bill.TYPE_EXPENSE));
        bills.addAll(dao.queryByMonth(ym, Bill.TYPE_INCOME));
        Collections.sort(bills, (a, b) -> {
            int byDate = b.date.compareTo(a.date);
            return byDate != 0 ? byDate : Long.compare(b.createdAt, a.createdAt);
        });
        return buildCsv(context, bills);
    }

    /**
     * 把给定账单拼成 CSV 文本（带 BOM）。
     * <p>
     * 「导出全部」也走这里，和按月导出共用同一套表头、金额格式化与 CSV 注入防护，
     * 不再各写一份——之前 {@code util.CsvExporter} 那份没有注入防护且金额走浮点，
     * 导致同一个 App 两条导出路径安全水位不一致。
     *
     * @param bills 调用方自己查好的账单；耗时操作，调用方必须放在子线程
     */
    public static String buildCsv(Context context, List<Bill> bills) {
        StringBuilder sb = new StringBuilder();
        // BOM：Excel 靠它识别 UTF-8，否则中文乱码
        sb.append('\uFEFF');
        sb.append(context.getString(R.string.csv_header)).append('\n');
        for (Bill bill : bills) {
            sb.append(escape(bill.date)).append(',')
                    .append(escape(bill.isExpense()
                            ? context.getString(R.string.csv_type_expense)
                            : context.getString(R.string.csv_type_income))).append(',')
                    .append(escape(bill.category)).append(',')
                    // 金额按「元」输出两位小数，和页面显示一致
                    .append(MoneyUtil.fen2yuan(bill.amount)).append(',')
                    .append(escape(bill.note == null ? "" : bill.note)).append('\n');
        }
        return sb.toString();
    }

    /** 统计行数：表头 + N 条账单，用来判断「本月是不是真的没数据」 */
    private static int countLines(String text) {
        int lines = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    /**
     * CSV 转义：备注里可能有逗号、引号、换行。
     * 规则：含特殊字符时整体加双引号，内部的双引号翻倍。
     */
    static String escape(String raw) {
        if (raw == null) {
            return "";
        }
        // CSV 注入防护：以 = + - @ 制表符 开头的单元格会被 Excel/WPS 当公式执行，
        // 备注是用户可控内容，统一在前面加单引号强制按文本处理。
        String safe = raw;
        if (!safe.isEmpty()) {
            char first = safe.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@'
                    || first == '\t' || first == '\r') {
                safe = "'" + safe;
            }
        }
        boolean needQuote = safe.contains(",") || safe.contains("\"")
                || safe.contains("\n") || safe.contains("\r");
        if (!needQuote) {
            return safe;
        }
        return '"' + safe.replace("\"", "\"\"") + '"';
    }

    /** 文件 → content:// URI（必须与 manifest 的 authority 一致） */
    public static Uri uriOf(Context context, File file) {
        String authority = context.getPackageName() + AUTHORITY_SUFFIX;
        return FileProvider.getUriForFile(context, authority, file);
    }
    /** 拉起系统分享面板（微信/邮件/网盘都可以接） */
    public static void share(Context context, String ym, File file) {
        try {
            Uri uri = uriOf(context, file);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/csv");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            // 部分接收方（微信等）只从 ClipData 里取 URI，缺了会说「无法读取文件」
            send.setClipData(ClipData.newRawUri("", uri));
            send.putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.csv_share_subject, ym));
            send.putExtra(Intent.EXTRA_TEXT, context.getString(R.string.csv_share_text, ym));
            // 临时把读权限授给接收方，否则对方打不开 content://
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            Intent chooser = Intent.createChooser(send, context.getString(R.string.csv_share_title));
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(chooser);
        } catch (Exception e) {
            // getUriForFile 路径不匹配、设备上没有能接收的应用，都会在 UI 线程抛异常
            Log.e(TAG, "分享 CSV 失败", e);
            Toast.makeText(context, R.string.csv_share_failed, Toast.LENGTH_SHORT).show();
        }
    }
}
