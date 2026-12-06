package com.jzteam.ledger.auto;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.util.Category;

import java.util.Locale;

/**
 * 商户 / 关键词 → 分类。
 * <p>
 * 分类体系沿用应用现有的 8 个支出类与 5 个收入类，不做新体系：需求里的「外卖 / 超市 /
 * 便利店 / 话费水电 / 视频会员 / 音乐会员 / 教育 / 人际往来」都映射到已有分类上
 * （外卖→餐饮、超市便利店→购物、话费水电→房租、影视音乐会员→娱乐、教育→学习、
 * 人际往来→红包）。这样用户已有的分类、统计口径和历史账单完全不受影响。
 * <p>
 * 匹配优先级：精确商户规则（DB）> 商户别名（DB，见 MerchantRules）> 关键词 > 其他。
 * 本类只负责「关键词」这一层，DB 规则由 {@link MerchantRules} 处理。
 */
public final class CategoryRules {

    private CategoryRules() {
    }

    public static final String OTHER = "其他";

    /** 支出关键词 → 现有分类。顺序即优先级，越靠前越具体 */
    private static final String[][] EXPENSE_RULES = {
            // 餐饮（含外卖）
            {"餐饮", "美团", "饿了么", "外卖", "餐", "饭", "咖啡", "奶茶", "饮品", "早点", "早餐",
                    "食堂", "小吃", "烧烤", "火锅", "面馆", "米线", "螺蛳粉", "饺子", "包子",
                    "肯德基", "kfc", "麦当劳", "汉堡", "披萨", "必胜客", "星巴克", "瑞幸", "蜜雪",
                    "喜茶", "奈雪", "茶百道", "美食", "海底捞", "呷哺", "西贝", "老乡鸡", "沙县",
                    "兰州拉面", "真功夫", "华莱士", "塔斯汀", "库迪", "古茗", "霸王茶姬",
                    "吉野家", "九毛九", "自助餐", "快餐"},
            // 交通
            {"交通", "滴滴", "出租车", "打车", "公交", "地铁", "高铁", "12306", "火车", "机票",
                    "加油", "中石化", "中石油", "停车", "单车", "哈啰", "青桔", "美团单车",
                    "车费", "过路费", "etc"},
            // 购物（含超市 / 便利店）
            {"购物", "淘宝", "天猫", "京东", "拼多多", "唯品会", "苏宁", "抖音", "快手",
                    "超市", "便利店", "7-11", "711", "全家", "罗森", "便利蜂", "沃尔玛",
                    "永辉", "盒马", "大润发", "华润万家", "名创优品", "优衣库", "商场", "百货",
                    "服饰", "日用", "数码", "书店", "小米", "apple", "苹果"},
            // 学习（含教育）
            {"学习", "课程", "学费", "培训", "教育", "文具", "考试", "学校", "学院", "大学",
                    "得到", "樊登", "新东方", "网课", "书籍"},
            // 娱乐（含视频会员 / 音乐会员）
            {"娱乐", "电影", "影院", "游戏", "steam", "腾讯视频", "爱奇艺", "优酷", "芒果tv",
                    "bilibili", "哔哩哔哩", "网易云音乐", "qq音乐", "酷狗", "会员", "ktv",
                    "演出", "门票", "旅游", "景区", "密室", "剧本杀"},
            // 医疗
            {"医疗", "药", "医院", "诊所", "体检", "挂号", "口腔", "门诊", "牙科", "眼科"},
            // 房租水电（含话费 / 宽带）
            {"房租", "物业", "水费", "电费", "燃气", "取暖", "宽带", "话费", "流量",
                    "中国移动", "中国联通", "中国电信", "网费", "水电"}
    };

    /** 收入关键词 → 现有收入分类 */
    private static final String[][] INCOME_RULES = {
            {"兼职工资", "工资", "薪", "兼职", "劳务", "实习", "报酬"},
            {"红包", "红包", "转账", "礼金"},
            {"奖金", "奖金", "奖", "补贴", "报销"},
            {"理财", "理财", "利息", "基金", "收益", "分红", "余额宝"}
    };

    /**
     * 关键词分类。
     *
     * @param type     收支类型
     * @param merchant 商户名，可为 null（会与正文一起参与匹配）
     * @param text     其余上下文（通知正文 / 商品说明）
     */
    public static String categoryOf(int type, String merchant, String text) {
        StringBuilder sb = new StringBuilder();
        if (merchant != null) {
            sb.append(merchant).append(' ');
        }
        if (text != null) {
            sb.append(text);
        }
        String haystack = sb.toString().toLowerCase(Locale.ROOT);
        if (haystack.trim().isEmpty()) {
            return OTHER;
        }
        String[][] rules = type == Bill.TYPE_EXPENSE ? EXPENSE_RULES : INCOME_RULES;
        for (String[] rule : rules) {
            for (int i = 1; i < rule.length; i++) {
                if (haystack.contains(rule[i])) {
                    return rule[0];
                }
            }
        }
        return OTHER;
    }

    /**
     * 特殊交易性质的默认分类。
     * 退款沿用原交易分类由调用方传入；转账与红包归到「人际往来」对应的红包类，
     * 收款归「其他」（收款方信息通常不足以判断行业）。
     */
    public static String categoryForKind(int kind) {
        switch (kind) {
            case Bill.KIND_REDPACKET:
                return "红包";
            case Bill.KIND_TRANSFER:
                return "红包";
            case Bill.KIND_COLLECTION:
                return OTHER;
            default:
                return null;
        }
    }

    /** 该分类名是否在现有分类体系内（退款继承原分类时用，避免写入已删除的自定义分类） */
    public static boolean isKnownCategory(int type, String category) {
        if (category == null || category.isEmpty()) {
            return false;
        }
        for (String name : Category.namesOf(type)) {
            if (name.equals(category)) {
                return true;
            }
        }
        return false;
    }
}
