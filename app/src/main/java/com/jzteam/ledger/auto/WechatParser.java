package com.jzteam.ledger.auto;

/**
 * 微信支付通知适配器。
 * <p>
 * 微信的支付类通知主要长这样（真实文案，注意都没带 ¥）：
 * <ul>
 *   <li>「微信支付凭证」/ 正文「付款给星巴克 23.00元」</li>
 *   <li>「支付成功」/ 正文「向XX便利店付款23.00元」「已支付23.00元」</li>
 *   <li>「转账」/「已收款」「待收款」</li>
 *   <li>「红包」/「你收到一个红包」「红包已存入零钱」</li>
 *   <li>「退款」/「已原路退回23.00元」</li>
 * </ul>
 * 普通聊天、群消息、公众号推送也来自 com.tencent.mm，由 {@link TxnKind#looksLikeTransaction}
 * 在语义层过滤，不靠包名。
 */
public class WechatParser extends AbstractPaymentParser {

    public static final String PKG = "com.tencent.mm";

    @Override
    public String packageName() {
        return PKG;
    }

    @Override
    public String sourceName() {
        return "微信支付";
    }

    @Override
    protected String[] orderPatterns() {
        return new String[]{
                "(?:支付凭证号|交易单号|商户单号|订单号)\\s*[:：]?\\s*([A-Za-z0-9]{8,40})",
                "(?:转账单号|红包单号)\\s*[:：]?\\s*([A-Za-z0-9]{8,40})"
        };
    }

    /**
     * 微信的商户更常出现在「付款给 X」「向 X 付款」里；
     * 标题往往只有「微信支付凭证」这种渠道名，所以标题兜底要更严格。
     */
    @Override
    protected String merchantOf(String title, String text) {
        String merchant = MerchantExtractor.extract(null, text);
        if (merchant != null) {
            return merchant;
        }
        // 标题只有在明显不是渠道名时才用（如「星巴克-支付成功」这类模板）
        if (MerchantExtractor.isUsable(title)) {
            return title;
        }
        return null;
    }
}
