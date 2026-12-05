package com.jzteam.ledger.util;

import com.jzteam.ledger.db.Bill;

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

    /**
     * 2500 -> "¥25.00"；-2500 -> "-¥25.00"。
     * <p>
     * 负号放在货币符号前面（中文习惯），和 {@link #formatWithSign} 保持一致——
     * 之前这里是 "¥-25.00"，而 {@code formatWithSign} 是 "-¥25.00"，
     * 同一个页面上两种写法，用户会以为是 bug。首页「结余」为负时最明显。
     * <p>
     * 取绝对值不能写 {@code Math.abs(fen)}：{@code Math.abs(Long.MIN_VALUE)} 还是负数。
     */
    public static String format(long fen) {
        BigDecimal abs = BigDecimal.valueOf(fen).abs();
        return fen < 0 ? "-" + yuanWithSymbol(abs) : yuanWithSymbol(abs);
    }

    /**
     * 2500, 支出 -> "-¥25.00"；收入 -> "+¥25.00"。
     * <p>
     * 符号由「收支类型」决定，金额本身按绝对值处理：
     * 账单里 amount 恒为正数（方向存在 type 字段），所以不会出现 "--¥25.00"。
     */
    public static String formatWithSign(long fen, int type) {
        String sign = type == Bill.TYPE_EXPENSE ? "-" : "+";
        return sign + yuanWithSymbol(BigDecimal.valueOf(fen).abs());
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

    /** 绝对值金额 -> "¥25.00"（内部用，避免各处重复拼符号） */
    private static String yuanWithSymbol(BigDecimal absFen) {
        return "¥" + absFen.divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP).toPlainString();
    }
}
