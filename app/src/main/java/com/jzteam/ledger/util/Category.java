package com.jzteam.ledger.util;

import com.jzteam.ledger.R;

/**
 * 分类常量：名称、矢量图标、颜色一一对应，颜色从固定色板取，不做随机。
 */
public class Category {

    public static final String[] EXPENSE_NAMES = {
            "餐饮", "交通", "购物", "学习", "娱乐", "医疗", "房租", "其他"
    };
    public static final String[] EXPENSE_EMOJI = {
            "🍚", "🚌", "🛍", "📚", "🎮", "💊", "🏠", "📦"
    };

    public static final String[] INCOME_NAMES = {
            "兼职工资", "红包", "奖金", "理财", "其他"
    };
    public static final String[] INCOME_EMOJI = {
            "💼", "🧧", "🏆", "📈", "📦"
    };

    /** 与 colors.xml 中的 cat_1 ~ cat_8 保持一致 */
    public static final int[] COLORS = {
            0xFFEF8A7B, 0xFF6FA8DC, 0xFFF2A93B, 0xFF7BC47F,
            0xFFB58BD8, 0xFFE57373, 0xFF4DB6AC, 0xFFA0A0A0
    };

    /** 支出 8 类对应的矢量图标，与 EXPENSE_NAMES 顺序一致 */
    public static final int[] EXPENSE_ICONS = {
            R.drawable.ic_cat_food, R.drawable.ic_cat_transport, R.drawable.ic_cat_shopping,
            R.drawable.ic_cat_study, R.drawable.ic_cat_fun, R.drawable.ic_cat_medical,
            R.drawable.ic_cat_home, R.drawable.ic_cat_other
    };

    /** 收入 5 类对应的矢量图标，与 INCOME_NAMES 顺序一致 */
    public static final int[] INCOME_ICONS = {
            R.drawable.ic_cat_work, R.drawable.ic_cat_gift, R.drawable.ic_cat_award,
            R.drawable.ic_cat_invest, R.drawable.ic_cat_other
    };

    private Category() {
    }

    public static String[] namesOf(int type) {
        return type == 0 ? EXPENSE_NAMES : INCOME_NAMES;
    }

    public static String emojiOf(int type, String category) {
        String[] names = namesOf(type);
        String[] emojis = type == 0 ? EXPENSE_EMOJI : INCOME_EMOJI;
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(category)) {
                return emojis[i];
            }
        }
        return "📦";
    }

    /** 分类图标（矢量），找不到就回落到「其他」 */
    public static int iconOf(int type, String category) {
        String[] names = namesOf(type);
        int[] icons = type == 0 ? EXPENSE_ICONS : INCOME_ICONS;
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(category)) {
                return icons[i];
            }
        }
        return R.drawable.ic_cat_other;
    }

    public static int colorOf(int type, String category) {
        String[] names = namesOf(type);
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(category)) {
                return COLORS[i % COLORS.length];
            }
        }
        return COLORS[COLORS.length - 1];
    }

    public static int indexOf(int type, String category) {
        String[] names = namesOf(type);
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(category)) {
                return i;
            }
        }
        return 0;
    }
}
