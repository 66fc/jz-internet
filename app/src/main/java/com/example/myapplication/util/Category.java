package com.example.myapplication.util;

/**
 * 分类常量：名称、emoji、颜色一一对应，颜色从固定色板取，不做随机。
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
