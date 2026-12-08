package com.jzteam.ledger.recon;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 商户相似度的单元测试。
 * <p>
 * 这些字符串都取自真实账单/通知的写法差异：通知里是简称，账单里带工商后缀和门店括号。
 * 相似度定得太松会把两笔不同消费并成一笔，太紧会让对账永远补记重复，所以边界要写死。
 */
public class MerchantSimilarityTest {

    @Test
    public void identical_isOne() {
        assertEquals(1.0d, MerchantSimilarity.of("星巴克", "星巴克"), 0.0001);
    }

    /** 括号里的门店信息不影响判定 */
    @Test
    public void branchSuffix_ignored() {
        double sim = MerchantSimilarity.of("星巴克(肇庆敏捷城店)", "星巴克");
        assertTrue(sim >= 0.8d);
    }

    /** 工商后缀去掉后相同 */
    @Test
    public void companySuffix_ignored() {
        double sim = MerchantSimilarity.of("肇庆市敏捷城餐饮有限公司", "敏捷城餐饮");
        assertTrue("去后缀后应高度相似，实际=" + sim, sim >= 0.8d);
    }

    /** 包含关系直接给 0.8 */
    @Test
    public void containment_isEightTenths() {
        assertEquals(0.8d, MerchantSimilarity.of("全家便利店", "全家"), 0.0001);
    }

    /** 完全无关的商户必须低于门槛，否则宽松轮会乱配对 */
    @Test
    public void unrelated_isBelowThreshold() {
        double sim = MerchantSimilarity.of("星巴克", "中石化加油站");
        assertTrue("无关商户相似度必须 < 0.6，实际=" + sim, sim < MatchEngine.MIN_SIMILARITY);
    }

    /** 空值不抛异常 */
    @Test
    public void nullSafe() {
        assertEquals(0d, MerchantSimilarity.of(null, "星巴克"), 0.0001);
        assertEquals(0d, MerchantSimilarity.of("", ""), 0.0001);
    }

    /** 全角/半角与大小写差异要被归一化掉 */
    @Test
    public void fullWidthAndCase_normalized() {
        assertEquals(1.0d, MerchantSimilarity.of("ＳＴＡＲＢＵＣＫＳ", "starbucks"), 0.0001);
    }
}
