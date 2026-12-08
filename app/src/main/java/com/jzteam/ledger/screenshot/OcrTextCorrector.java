package com.jzteam.ledger.screenshot;

import java.util.regex.Pattern;

/**
 * ML Kit 对手写体/深色截图的形近字纠正。
 * <p>
 * 只修支付截图里高频、且不会和金额/日期混淆的字段词；金额、时间、订单号一律不动。
 */
final class OcrTextCorrector {

    private OcrTextCorrector() {
    }

    /** 「收款」的款被认成專/専/舞/壽/寿/部/欺/欵 等形近字 */
    private static final Pattern RECEIVE_WORD =
            Pattern.compile("收\\s*[專専舞壽寿部欺欵]");

    /** 「已收款」整体，先于上面的单词替换，避免把「已」丢掉 */
    private static final Pattern RECEIVED_WORD =
            Pattern.compile("已\\s*收\\s*[專専舞壽寿部欺欵]");

    static String correct(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String value = text
                // 微信收款页里最常见的整句误识别
                .replace("你乙收部", "你已收款")
                .replace("你乙收款", "你已收款")
                // 「账单详情」被认成「翠单详情 / 帐单详情」
                .replace("翠单详情", "账单详情")
                .replace("帐单详情", "账单详情")
                // 支付宝账单详情里常见的形近字/繁体字
                .replace("支付时闻", "支付时间")
                .replace("甘部方式", "付款方式")
                .replace("订单全數", "订单金额")
                // 深色主题 + 手写体下，平台名和常见字段的高频误读
                .replace("料音电南南家", "抖音电商商家")
                .replace("料音电商商家", "抖音电商商家")
                .replace("抖首电商商家", "抖音电商商家")
                .replace("交易详精", "交易详情")
                .replace("清或区", "清城区")
                .replace("深度本索", "深度求索")
                .replace("海底撈火揚", "海底捞火锅")
                .replace("海底捞火揚", "海底捞火锅")
                .replace("撈", "捞")
                .replace("鍋", "锅")
                // 繁体字形
                .replace("資全し", "资金已")
                .replace("資全", "资金")
                .replace("資", "资")
                .replace("资全し", "资金已")
                .replace("资全", "资金");

        value = RECEIVED_WORD.matcher(value).replaceAll("已收款");
        value = RECEIVE_WORD.matcher(value).replaceAll("收款");
        return value;
    }
}
