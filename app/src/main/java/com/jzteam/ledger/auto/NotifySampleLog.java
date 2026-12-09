package com.jzteam.ledger.auto;

import android.app.Notification;
import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 通知样本采集（仅调试用）。
 * <p>
 * 存在的唯一理由：微信 / 支付宝真实推送的字段结构，模拟器上推不出来。解析器的正则和
 * 置信度阈值都是照「以为的结构」写的，真机上字段名、正文归属、换行方式稍有不同就会
 * 大面积掉进待确认。与其猜测，不如让用户在真机上抓一条回来比对。
 * </p>
 * <p>
 * 隐私边界（与自动记账模块的整体要求一致）：
 * </p>
 * <ul>
 *   <li>默认<b>关闭</b>，必须在「自动记账」页手动打开；</li>
 *   <li>只记录微信 / 支付宝 / 云闪付三个包的通知，其它应用一条都不碰；</li>
 *   <li>只写本应用私有目录 {@code getExternalFilesDir}，不联网、不上传、不写 logcat；</li>
 *   <li>文件随卸载删除，页面提供一键清空；</li>
 *   <li>release 包不启用（调用点由 {@code BuildConfig.DEBUG} 门控）。</li>
 * </ul>
 * <p>
 * 样本里一定含支付金额与商户名，属于用户隐私。导出后请及时删除，别贴进公开 issue。
 * </p>
 */
public final class NotifySampleLog {

    private static final String TAG = "NotifySample";
    private static final String DIR = "notify-samples";
    private static final String FILE = "samples.log";
    /** 超过这个体积就整份重来：样本只需要最近几十条，无限追加只会变成隐私垃圾堆 */
    private static final long MAX_BYTES = 256 * 1024L;

    private NotifySampleLog() {
    }

    /** 样本文件；外部存储不可用时退回内部私有目录 */
    public static File file(Context ctx) {
        File base = ctx.getExternalFilesDir(null);
        if (base == null) {
            base = ctx.getFilesDir();
        }
        File dir = new File(base, DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            Log.w(TAG, "样本目录创建失败");
        }
        return new File(dir, FILE);
    }

    public static long size(Context ctx) {
        File f = file(ctx);
        return f.exists() ? f.length() : 0L;
    }

    /** 清空样本：用户随时可以抹掉，不需要二次确认之外的任何流程 */
    public static void clear(Context ctx) {
        File f = file(ctx);
        if (f.exists() && !f.delete()) {
            Log.w(TAG, "样本删除失败");
        }
    }

    /** 已记录条数；文件很小（上限 256KB），直接在调用线程读即可 */
    public static int count(Context ctx) {
        File f = file(ctx);
        if (!f.exists()) {
            return 0;
        }
        int n = 0;
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(f), Charset.forName("UTF-8")));
            String line;
            while ((line = reader.readLine()) != null) {
                // 每条样本以 "# 时间 包名" 开头，用这个前缀计数最省事
                if (line.startsWith("# ")) {
                    n++;
                }
            }
        } catch (IOException e) {
            return n;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                    // 只读文件，关不掉不影响结果
                }
            }
        }
        return n;
    }

    /**
     * 追加一条样本。只在 {@code BuildConfig.DEBUG} 且用户打开了开关时被调用。
     *
     * @param title 已提取的标题（与解析器看到的完全一致，便于对照）
     * @param body  已拼接的正文
     */
    public static synchronized void record(Context ctx, String pkg, String title, String body,
                                           Notification n) {
        if (n == null) {
            return;
        }
        File f = file(ctx);
        if (f.exists() && f.length() > MAX_BYTES) {
            // 静默轮转：不提示用户，日志类数据丢了就丢了
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        String entry = format(pkg, title, body, n);
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(f, true);
            out.write(entry.getBytes(Charset.forName("UTF-8")));
            out.flush();
        } catch (IOException e) {
            Log.w(TAG, "样本写入失败: " + e.getClass().getSimpleName());
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                    // 关不掉也没什么可做的
                }
            }
        }
    }

    private static String format(String pkg, String title, String body, Notification n) {
        StringBuilder sb = new StringBuilder();
        String when = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
                .format(new Date(System.currentTimeMillis()));
        sb.append("# ").append(when).append(' ').append(pkg).append('\n');
        sb.append("title: ").append(title).append('\n');
        sb.append("body:  ").append(body).append('\n');
        sb.append("flags: 0x").append(Integer.toHexString(n.flags)).append('\n');
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && n.getChannelId() != null) {
            sb.append("channel: ").append(n.getChannelId()).append('\n');
        }
        Bundle extras = n.extras;
        if (extras == null) {
            sb.append("extras: (null)\n\n");
            return sb.toString();
        }
        // 只挑「文本类」字段：Bitmap / PendingIntent / Action 之类与解析无关，
        // 打出来既吵又可能带图片数据
        List<String> keys = new ArrayList<>();
        for (String k : extras.keySet()) {
            Object v = extras.get(k);
            if (v instanceof CharSequence || v instanceof CharSequence[]
                    || v instanceof Parcelable[]) {
                keys.add(k);
            }
        }
        // 排序 + 短名在前，方便两份样本直接 diff
        Collections.sort(keys);
        sb.append("extras:\n");
        for (String k : keys) {
            // extras 里同样可能有订单号/手机号；样本是给人看的调试材料，
            // 结构化信息保留，标识类字段统一过脱敏，避免样本文件本身成为隐私副本
            sb.append("  ").append(k).append(" = ")
                    .append(TextMasker.mask(stringify(extras.get(k)))).append('\n');
        }
        sb.append('\n');
        return sb.toString();
    }

    private static String stringify(Object v) {
        if (v instanceof CharSequence) {
            return quote(v.toString());
        }
        if (v instanceof CharSequence[]) {
            StringBuilder sb = new StringBuilder("[");
            CharSequence[] arr = (CharSequence[]) v;
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                sb.append(quote(arr[i] == null ? "null" : arr[i].toString()));
            }
            return sb.append(']').toString();
        }
        if (v instanceof Parcelable[]) {
            StringBuilder sb = new StringBuilder("[");
            Parcelable[] arr = (Parcelable[]) v;
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) {
                    sb.append(", ");
                }
                if (arr[i] instanceof Bundle) {
                    // MessagingStyle 的消息体：只挑文本字段，形状就是解析器读到的形状
                    Bundle b = (Bundle) arr[i];
                    sb.append('{');
                    boolean first = true;
                    for (String key : b.keySet()) {
                        Object val = b.get(key);
                        if (!(val instanceof CharSequence)) {
                            continue;
                        }
                        if (!first) {
                            sb.append(", ");
                        }
                        first = false;
                        sb.append(key).append('=').append(quote(val.toString()));
                    }
                    sb.append('}');
                } else {
                    sb.append(arr[i] == null ? "null" : arr[i].getClass().getSimpleName());
                }
            }
            return sb.append(']').toString();
        }
        return String.valueOf(v);
    }

    /** 加引号并显式标出换行，否则样本里看不到「正文是不是多行的」这件事 */
    private static String quote(String s) {
        String escaped = s.replace("\r", "\\r").replace("\n", "\\n");
        return '"' + escaped + '"';
    }
}
