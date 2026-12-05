package com.example.myapplication.util;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 金额工具：对外都是「分」，只在显示时转成元。
 */
public class MoneyUtil {

    private MoneyUtil() {
    }

    /** 2500 -> "25.00" */
    public static String fen2yuan(long fen) {
        return BigDecimal.valueOf(fen)
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                .toPlainString();
    }

    /** 2500 -> "¥25.00" */
    public static String format(long fen) {
        return "¥" + fen2yuan(fen);
    }

    /** 2500, 支出 -> "-¥25.00"；收入 -> "+¥25.00" */
    public static String formatWithSign(long fen, int type) {
        return (type == 0 ? "-" : "+") + format(fen);
    }

    /** "25.5" -> 2550，非法输入返回 -1 */
    public static long yuan2fen(String text) {
        if (text == null) {
            return -1;
        }
        String s = text.trim();
        if (s.isEmpty()) {
            return -1;
        }
        try {
            BigDecimal value = new BigDecimal(s);
            if (value.signum() <= 0) {
                return -1;
            }
            return value.multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP)
                    .longValueExact();
        } catch (Exception e) {
            return -1;
        }
    }
}
