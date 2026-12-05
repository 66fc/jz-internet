package com.jzteam.ledger.util;

import android.content.Context;

import com.jzteam.ledger.R;

/**
 * 日期的「展示格式化」。
 * <p>
 * 刻意和 {@link DateUtil} 分开：
 * <ul>
 *   <li>{@code DateUtil} 是不依赖 Android 的纯逻辑（月份换算、解析），
 *       可以直接跑 JUnit 单测；</li>
 *   <li>这里要读 {@code strings.xml} 里的格式串，必须拿 Context，
 *       放进 {@code DateUtil} 会把整个类拖成不可测。</li>
 * </ul>
 * 以前「年月日」是写死在 Java 里的，换语言要改代码；现在全部走资源。
 */
public final class DateFormat {

    private DateFormat() {
    }

    /** 2026-12 -> 2026年12月 */
    public static String month(Context context, String ym) {
        if (ym == null || ym.length() < 7) {
            return "";
        }
        return context.getString(R.string.date_month,
                DateUtil.parseYear(ym), DateUtil.parseMonth(ym));
    }

    /** 2026-12-05 -> 12月05日；输入不合法时原样返回 */
    public static String day(Context context, String day) {
        if (day == null || day.length() < 10) {
            return day == null ? "" : day;
        }
        int month = parseInt(day.substring(5, 7), -1);
        int date = parseInt(day.substring(8, 10), -1);
        if (month < 0 || date < 0) {
            // 脏数据（比如 "2026-xx-05"）不要拼出 "00月00日"，原样给上层处理
            return day;
        }
        return context.getString(R.string.date_month_day, month, date);
    }

    /** 2026-12 -> 12月（图表横轴用） */
    public static String shortMonth(Context context, String ym) {
        return context.getString(R.string.date_short_month, DateUtil.parseMonth(ym));
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
