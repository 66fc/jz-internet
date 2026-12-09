package com.jzteam.ledger.recon;

import java.util.Locale;

/**
 * 商户名相似度。
 * <p>
 * 对账第二轮要靠它把「星巴克(肇庆敏捷城店)」和「星巴克」认成同一家：
 * 通知里的商户是微信/支付宝按模板截出来的简称，账单里的商户是完整工商名，
 * 两者很少逐字相等，但对账不能因此判成两笔。
 * <p>
 * 规则与提示词一致：
 * <ol>
 *   <li>全角转半角、去空白、转小写；</li>
 *   <li>去掉常见后缀：有限公司 / 有限责任公司 / 分店 / 旗舰店 /（xx店）；</li>
 *   <li>一方包含另一方且长度 ≥ 2 → 0.8；</li>
 *   <li>否则用归一化编辑距离（1 - 距离/较长长度）。</li>
 * </ol>
 */
public final class MerchantSimilarity {

    private MerchantSimilarity() {
    }

    /** 常见工商后缀，去掉后更容易比中 */
    private static final String[] SUFFIXES = {
            "有限责任公司", "股份有限公司", "有限公司", "分公司", "分店", "旗舰店", "专卖店",
            "连锁店", "门店", "店", "商行", "商贸", "科技", "餐饮管理", "餐饮"
    };

    /** 括号里的门店信息：全角/半角都处理 */
    private static final String BRACKET = "[（(][^）)]*[）)]";

    /**
     * @return 0..1 的相似度；任一方为空返回 0
     */
    public static double of(String a, String b) {
        String x = normalize(a);
        String y = normalize(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0d;
        }
        if (x.equals(y)) {
            return 1d;
        }
        // 包含关系：中文商户名只要互相包含，基本就是同一家
        if (x.length() >= 2 && y.length() >= 2 && (x.contains(y) || y.contains(x))) {
            return 0.8d;
        }
        int distance = editDistance(x, y);
        int longest = Math.max(x.length(), y.length());
        return Math.max(0d, 1d - (double) distance / longest);
    }

    /** 归一化：全角→半角、去空白与标点、去括号门店、去工商后缀、小写 */
    static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String s = toHalfWidth(raw).toLowerCase(Locale.ROOT);
        s = s.replaceAll(BRACKET, "");
        s = s.replaceAll("[\\s\\p{Punct}，。、；：！？“”‘’（）【】《》]", "");
        boolean changed = true;
        while (changed) {
            changed = false;
            for (String suffix : SUFFIXES) {
                if (s.length() > suffix.length() && s.endsWith(suffix)) {
                    s = s.substring(0, s.length() - suffix.length());
                    changed = true;
                }
            }
        }
        return s;
    }

    /** 全角字符转半角；中文标点单独处理 */
    private static String toHalfWidth(String raw) {
        char[] chars = raw.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            if (chars[i] == 0x3000) {
                chars[i] = ' ';
            } else if (chars[i] > 0xFF00 && chars[i] < 0xFF5F) {
                chars[i] = (char) (chars[i] - 0xFEE0);
            }
        }
        return new String(chars);
    }

    /** 标准 Levenshtein，两行滚动数组，长度都是几十个字符，不需要更复杂的算法 */
    static int editDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= b.length(); j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[b.length()];
    }
}
