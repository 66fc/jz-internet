package com.jzteam.ledger.util;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 日期工具：全项目统一用 yyyy-MM 表示「月份」，yyyy-MM-dd 表示「某天」。
 * 月份切换只改这两个字符串，所有查询都带年月参数，不依赖任何全局状态。
 */
public class DateUtil {

    // SimpleDateFormat 不是线程安全的：原来用静态实例，一旦有人从子线程调用（统计/导出线程）
    // 就会算出错日期。用 ThreadLocal 每个线程一个实例，既安全又不用每次 new。
    private static final ThreadLocal<SimpleDateFormat> DAY = new ThreadLocal<SimpleDateFormat>() {
        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        }
    };
    private static final ThreadLocal<SimpleDateFormat> MONTH = new ThreadLocal<SimpleDateFormat>() {
        @Override
        protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("yyyy-MM", Locale.CHINA);
        }
    };

    private DateUtil() {
    }

    public static String today() {
        return DAY.get().format(new Date());
    }

    public static String currentMonth() {
        return MONTH.get().format(new Date());
    }

    /** 从 yyyy-MM-dd 取出 yyyy-MM */
    public static String monthOf(String day) {
        if (day == null || day.length() < 7) {
            return currentMonth();
        }
        return day.substring(0, 7);
    }

    /** 在 yyyy-MM 上加减月份，delta 可为负 */
    public static String shiftMonth(String ym, int delta) {
        Calendar c = Calendar.getInstance();
        c.set(parseYear(ym), parseMonth(ym) - 1, 1);
        c.add(Calendar.MONTH, delta);
        return MONTH.get().format(c.getTime());
    }

    /** 在 yyyy-MM-dd 上加减天数，delta 可为负 */
    public static String shiftDay(String day, int delta) {
        Calendar c = Calendar.getInstance();
        c.set(parseYear(day), parseMonth(day) - 1, parseDay(day), 0, 0, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.add(Calendar.DAY_OF_MONTH, delta);
        return DAY.get().format(c.getTime());
    }

    /**
     * 展示用的格式化挪到了 {@link DateFormat}（要读 strings.xml，得有 Context）。
     * 这里只保留纯逻辑，保证本类不依赖 Android、能直接跑 JUnit。
     */

    public static int parseYear(String ym) {
        try {
            return Integer.parseInt(ym.substring(0, 4));
        } catch (Exception e) {
            return Calendar.getInstance().get(Calendar.YEAR);
        }
    }

    public static int parseMonth(String ym) {
        try {
            return Integer.parseInt(ym.substring(5, 7));
        } catch (Exception e) {
            return Calendar.getInstance().get(Calendar.MONTH) + 1;
        }
    }

    public static int parseDay(String day) {
        try {
            return Integer.parseInt(day.substring(8, 10));
        } catch (Exception e) {
            return Calendar.getInstance().get(Calendar.DAY_OF_MONTH);
        }
    }
}
