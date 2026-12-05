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
            0xFFC97C6A, 0xFF6E93B8, 0xFFD9A55B, 0xFF6FA07A,
            0xFF9C8BB5, 0xFFC27070, 0xFF5E9C97, 0xFF9AA09A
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

    /** 「其他」展开的细分分类：名字与图标一一对应，顺序不能乱 */
    public static final String[] MORE_NAMES = {
            "早餐", "外卖", "打车", "停车", "话费", "网费", "水电", "服饰",
            "数码", "健身", "电影", "宠物", "快递", "礼物", "维修", "理发"
    };

    public static final int[] MORE_ICONS = {
            R.drawable.ic_more_coffee, R.drawable.ic_more_restaurant,
            R.drawable.ic_more_local_taxi, R.drawable.ic_more_local_parking,
            R.drawable.ic_more_smartphone, R.drawable.ic_more_wifi,
            R.drawable.ic_more_bolt, R.drawable.ic_more_checkroom,
            R.drawable.ic_more_laptop, R.drawable.ic_more_fitness_center,
            R.drawable.ic_more_movie, R.drawable.ic_more_pets,
            R.drawable.ic_more_inventory_2, R.drawable.ic_more_card_giftcard,
            R.drawable.ic_more_handyman, R.drawable.ic_more_content_cut
    };

    private Category() {
    }

    private static final java.util.List<String> CUSTOM_EXPENSE = new java.util.ArrayList<>();
    private static final java.util.List<String> CUSTOM_INCOME = new java.util.ArrayList<>();

    /** 从本地设置读取自定义分类，界面层在 onCreate 时调用一次即可 */
    public static void refresh(android.content.Context context) {
        Prefs prefs = new Prefs(context);
        CUSTOM_EXPENSE.clear();
        CUSTOM_EXPENSE.addAll(prefs.getCustomCategories(0));
        CUSTOM_INCOME.clear();
        CUSTOM_INCOME.addAll(prefs.getCustomCategories(1));
    }

    public static java.util.List<String> customOf(int type) {
        return new java.util.ArrayList<>(type == 0 ? CUSTOM_EXPENSE : CUSTOM_INCOME);
    }

    /** 内置分类数量，用于判断某条是否可编辑 */
    public static int builtInCount(int type) {
        return (type == 0 ? EXPENSE_NAMES : INCOME_NAMES).length;
    }

    public static boolean isBuiltIn(int type, String name) {
        for (String s : (type == 0 ? EXPENSE_NAMES : INCOME_NAMES)) {
            if (s.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** 内置 + 自定义，顺序固定：先内置后自定义 */
    public static String[] namesOf(int type) {
        String[] base = type == 0 ? EXPENSE_NAMES : INCOME_NAMES;
        java.util.List<String> custom = type == 0 ? CUSTOM_EXPENSE : CUSTOM_INCOME;
        if (custom.isEmpty()) {
            return base.clone();
        }
        String[] out = new String[base.length + custom.size()];
        System.arraycopy(base, 0, out, 0, base.length);
        for (int i = 0; i < custom.size(); i++) {
            out[base.length + i] = custom.get(i);
        }
        return out;
    }

    public static String emojiOf(int type, String category) {
        String[] names = namesOf(type);
        String[] emojis = type == 0 ? EXPENSE_EMOJI : INCOME_EMOJI;
        for (int i = 0; i < names.length && i < emojis.length; i++) {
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
        for (int i = 0; i < names.length && i < icons.length; i++) {
            if (names[i].equals(category)) {
                return icons[i];
            }
        }
        // 「其他」展开的细分分类自带图标
        for (int i = 0; i < MORE_NAMES.length; i++) {
            if (MORE_NAMES[i].equals(category)) {
                return MORE_ICONS[i];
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
        // 未知分类（含自定义）用名字散列固定到色板上，避免全挤成灰色
        return COLORS[Math.abs(category.hashCode()) % COLORS.length];
    }

    public static int indexOf(int type, String category) {
        String[] names = namesOf(type);
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(category)) {
                return i;
            }
        }
        return -1;
    }
}
