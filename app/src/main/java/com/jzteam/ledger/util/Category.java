package com.jzteam.ledger.util;

import com.jzteam.ledger.R;
import com.jzteam.ledger.db.Bill;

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

    /**
     * 金库调性色板：低饱和土色系（铜金 / 驼棕 / 陶红 / 橄榄 / 赭石 / 紫褐 / 青灰 / 铁灰）。
     * 旧的 8 色是高明度彩虹（蓝、紫、青），放在黑金与羊皮纸上像「贴纸」，与整体割裂。
     * 这里保持 8 色仍可两两区分，但全部压进同一条暖土色带，金色做领色而非唯一色。
     */
    public static final int[] COLORS = {
            0xFFB8863B, 0xFF8E6B4A, 0xFF9A4B3F, 0xFF5C6E5A,
            0xFFA2623A, 0xFF6B4A5A, 0xFF4F6D68, 0xFF6E6A60
    };

    /** 支出 8 类对应的矢量图标，与 EXPENSE_NAMES 顺序一致 */
    public static final int[] EXPENSE_ICONS = {
            R.drawable.lux_cat_food, R.drawable.lux_cat_transport, R.drawable.lux_cat_shopping,
            R.drawable.lux_cat_study, R.drawable.lux_cat_fun, R.drawable.lux_cat_medical,
            R.drawable.lux_cat_home, R.drawable.lux_cat_other
    };

    /** 收入 5 类对应的矢量图标，与 INCOME_NAMES 顺序一致 */
    public static final int[] INCOME_ICONS = {
            R.drawable.lux_cat_salary, R.drawable.lux_cat_gift, R.drawable.lux_cat_award,
            R.drawable.lux_cat_invest, R.drawable.lux_cat_other
    };

    /**
     * 「记一笔」专用的写实手办图标，与 EXPENSE_NAMES / INCOME_NAMES 顺序一致。
     * <p>
     * 手办是彩色位图，不能跟着线稿一起 tint，所以单独一套；
     * 分类管理页、账单列表仍走上面的矢量金线轨，两轨不会互相污染。
     */
    public static final int[] EXPENSE_3D_ICONS = {
            R.drawable.lux_cat_food, R.drawable.lux_cat_transport,
            R.drawable.lux_cat_shopping, R.drawable.lux_cat_study,
            R.drawable.lux_cat_fun, R.drawable.lux_cat_medical,
            R.drawable.lux_cat_home, R.drawable.lux_cat_other
    };

    public static final int[] INCOME_3D_ICONS = {
            R.drawable.lux_cat_salary, R.drawable.lux_cat_gift,
            R.drawable.lux_cat_award, R.drawable.lux_cat_invest,
            R.drawable.lux_cat_other
    };

    /** 「其他」展开的细分分类：名字与图标一一对应，顺序不能乱 */
    public static final String[] MORE_NAMES = {
            "早餐", "外卖", "打车", "停车", "话费", "网费", "水电", "服饰",
            "数码", "健身", "电影", "宠物", "快递", "礼物", "维修", "理发"
    };

    /** 顶奢 3D 细分图标：18K 金 + 黑珐琅 + 碎钻，与主分类同一族 */
    public static final int[] MORE_ICONS = {
            R.drawable.lux_more_coffee, R.drawable.lux_more_restaurant,
            R.drawable.lux_more_taxi, R.drawable.lux_more_parking,
            R.drawable.lux_more_phone, R.drawable.lux_more_wifi,
            R.drawable.lux_more_energy, R.drawable.lux_more_dress,
            R.drawable.lux_more_laptop, R.drawable.lux_more_fitness,
            R.drawable.lux_more_movie, R.drawable.lux_more_pet,
            R.drawable.lux_more_parcel, R.drawable.lux_more_gift,
            R.drawable.lux_more_repair, R.drawable.lux_more_scissors
    };

    private Category() {
    }

    /**
     * 自定义分类的不可变快照。
     * <p>
     * 原来是两个可变的 static List，{@code refresh()} 直接 clear + addAll，
     * 后台统计线程与 UI 线程同时读写会撞上「清空到一半被读」的竞态
     * （读到残缺的分类数组，图标/颜色回落成「其他」）。
     * <p>
     * 改成「构造新快照 → 整体替换引用」：读线程拿到的引用要么是旧的完整快照，
     * 要么是新的完整快照，不存在中间态。配合 volatile 保证可见性。
     */
    private static volatile java.util.List<String> customExpense = java.util.Collections.emptyList();
    private static volatile java.util.List<String> customIncome = java.util.Collections.emptyList();

    /** 内置+自定义的合并结果缓存：namesOf/iconOf/colorOf 每行都要调，缓存后不再每次拼数组 */
    private static volatile String[] mergedExpense = EXPENSE_NAMES.clone();
    private static volatile String[] mergedIncome = INCOME_NAMES.clone();

    /** 是否是「其他」弹层里的细分分类：这些名字只用于记账，不占主分类格 */
    public static boolean isMore(String name) {
        if (name == null) {
            return false;
        }
        for (String s : MORE_NAMES) {
            if (s.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 清洗自定义分类：内置名、细分名、重名一律剔掉。
     * <p>
     * 早期版本把「其他」里点过的细分（外卖、停车…）也写进了自定义列表，
     * 结果主分类格末尾长出一排和弹层重复的格子。这里在读入时顺手抹掉，
     * 只有真的被改过才回写，避免每次启动都做一次无意义的写入。
     */
    private static java.util.List<String> sanitize(int type, java.util.List<String> raw) {
        String[] base = type == Bill.TYPE_EXPENSE ? EXPENSE_NAMES : INCOME_NAMES;
        java.util.List<String> clean = new java.util.ArrayList<>(raw.size());
        for (String name : raw) {
            if (name == null || name.isEmpty() || isMore(name)) {
                continue;
            }
            boolean dup = false;
            for (String b : base) {
                if (b.equals(name)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) {
                for (String c : clean) {
                    if (c.equals(name)) {
                        dup = true;
                        break;
                    }
                }
            }
            if (!dup) {
                clean.add(name);
            }
        }
        return clean;
    }

    /** 从本地设置读取自定义分类，界面层在 onCreate / 分类有改动时调用 */
    public static synchronized void refresh(android.content.Context context) {
        Prefs prefs = new Prefs(context);
        java.util.List<String> rawExpense = prefs.getCustomCategories(Bill.TYPE_EXPENSE);
        java.util.List<String> rawIncome = prefs.getCustomCategories(Bill.TYPE_INCOME);
        java.util.List<String> expense = java.util.Collections.unmodifiableList(
                sanitize(Bill.TYPE_EXPENSE, rawExpense));
        java.util.List<String> income = java.util.Collections.unmodifiableList(
                sanitize(Bill.TYPE_INCOME, rawIncome));
        if (expense.size() != rawExpense.size()) {
            prefs.setCustomCategories(Bill.TYPE_EXPENSE, expense);
        }
        if (income.size() != rawIncome.size()) {
            prefs.setCustomCategories(Bill.TYPE_INCOME, income);
        }
        // 先备好合并结果再换引用，避免「快照换了但合并数组还没重建」的窗口
        String[] mergedExp = merge(EXPENSE_NAMES, expense);
        String[] mergedInc = merge(INCOME_NAMES, income);
        customExpense = expense;
        customIncome = income;
        mergedExpense = mergedExp;
        mergedIncome = mergedInc;
    }

    private static String[] merge(String[] base, java.util.List<String> custom) {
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

    public static java.util.List<String> customOf(int type) {
        // 返回可变副本：调用方（分类管理页）会直接改这个列表
        return new java.util.ArrayList<>(type == Bill.TYPE_EXPENSE ? customExpense : customIncome);
    }

    /** 内置分类数量，用于判断某条是否可编辑 */
    public static int builtInCount(int type) {
        return (type == Bill.TYPE_EXPENSE ? EXPENSE_NAMES : INCOME_NAMES).length;
    }

    public static boolean isBuiltIn(int type, String name) {
        for (String s : (type == Bill.TYPE_EXPENSE ? EXPENSE_NAMES : INCOME_NAMES)) {
            if (s.equals(name)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 内置 + 自定义，顺序固定：先内置后自定义。
     * <p>
     * 返回的是缓存数组的克隆：调用方可能持有并修改它，不能把缓存本体给出去。
     * 之所以还要克隆，是因为合并结果只在 refresh 时变一次，
     * 相比原来「每次调用都重新拼一个数组」已经省掉了绝大部分分配。
     */
    public static String[] namesOf(int type) {
        return (type == Bill.TYPE_EXPENSE ? mergedExpense : mergedIncome).clone();
    }

    public static String emojiOf(int type, String category) {
        String[] names = type == Bill.TYPE_EXPENSE ? mergedExpense : mergedIncome;
        String[] emojis = type == Bill.TYPE_EXPENSE ? EXPENSE_EMOJI : INCOME_EMOJI;
        for (int i = 0; i < names.length && i < emojis.length; i++) {
            if (names[i].equals(category)) {
                return emojis[i];
            }
        }
        return "📦";
    }

    /** 分类图标（矢量），找不到就回落到「其他」 */
    public static int iconOf(int type, String category) {
        String[] names = type == Bill.TYPE_EXPENSE ? mergedExpense : mergedIncome;
        int[] icons = type == Bill.TYPE_EXPENSE ? EXPENSE_ICONS : INCOME_ICONS;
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
        return R.drawable.lux_cat_other;
    }

    /** 手办图标；自定义分类没有手办，返回 0 表示回落矢量图标 */
    public static int icon3dOf(int type, String category) {
        String[] names = type == Bill.TYPE_EXPENSE ? EXPENSE_NAMES : INCOME_NAMES;
        int[] icons = type == Bill.TYPE_EXPENSE ? EXPENSE_3D_ICONS : INCOME_3D_ICONS;
        for (int i = 0; i < names.length && i < icons.length; i++) {
            if (names[i].equals(category)) {
                return icons[i];
            }
        }
        return 0;
    }

    public static int colorOf(int type, String category) {
        String[] names = type == Bill.TYPE_EXPENSE ? mergedExpense : mergedIncome;
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(category)) {
                return COLORS[i % COLORS.length];
            }
        }
        // 未知分类（含自定义）用名字散列固定到色板上，避免全挤成灰色。
        // 不能用 Math.abs：Math.abs(Integer.MIN_VALUE) 仍是负数，取模会得到负下标直接崩。
        // & 0x7FFFFFFF 才是安全的「取绝对值」写法。
        return COLORS[(category.hashCode() & 0x7FFFFFFF) % COLORS.length];
    }

    public static int indexOf(int type, String category) {
        String[] names = type == Bill.TYPE_EXPENSE ? mergedExpense : mergedIncome;
        for (int i = 0; i < names.length; i++) {
            if (names[i].equals(category)) {
                return i;
            }
        }
        return -1;
    }
}
