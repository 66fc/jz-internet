package com.jzteam.ledger.auto;

import android.content.Context;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.DbHelper;
import com.jzteam.ledger.util.Prefs;

import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 通知 → 事件留痕 → 解析 → 入账 的唯一入口。
 * <p>
 * 服务层只管把通知字段读出来，剩下的判断全在这里，保证「同一套逻辑」被
 * 前台服务、测试、以后的补录工具共用。
 */
public class NotifyRouter {

    private final NotifyEventStore events;
    private final AutoPoster poster;
    private final DedupeGate dedupe;
    private final Context context;
    private final List<NotificationParser> parsers = new ArrayList<>();

    public NotifyRouter(Context context) {
        this.context = context.getApplicationContext();
        this.events = new NotifyEventStore(this.context);
        this.poster = new AutoPoster(this.context);
        this.dedupe = new DedupeGate();
        // 新增渠道只需在这里注册一个适配器，其余流程不用改
        parsers.add(new WechatParser());
        parsers.add(new AlipayParser());
        parsers.add(new UnionpayParser());
    }

    /**
     * 采集层用的包名白名单。
     * <p>
     * 做成静态方法是为了让监听服务在<b>读正文之前</b>就能判定要不要处理：
     * 未授权的来源连 title/text 都不提取，而不是「先读出来再丢掉」。
     */
    public static boolean supportsPackage(String pkg) {
        return WechatParser.PKG.equals(pkg)
                || AlipayParser.PKG.equals(pkg)
                || UnionpayParser.PKG.equals(pkg);
    }

    /** 处理结果，供服务层决定要不要弹提醒 */
    public static class Result {
        /** 重复通知（同 key + 同内容），已丢弃 */
        public boolean duplicate;
        /** 不像支付交易，已丢弃 */
        public boolean dropped;
        /** 解析出的交易；解析失败时为 null */
        public ParsedTxn txn;
        /** DbHelper.NE_STATE_* */
        public int state;
        public String reason;
        public String billUuid;

        boolean shouldNotify() {
            return !duplicate && !dropped && state == DbHelper.NE_STATE_PENDING;
        }
    }

    public boolean supports(String pkg) {
        return parserFor(pkg) != null;
    }

    private NotificationParser parserFor(String pkg) {
        if (pkg == null) {
            return null;
        }
        for (NotificationParser parser : parsers) {
            if (parser.packageName().equals(pkg)) {
                return parser;
            }
        }
        return null;
    }

    /**
     * 主流程。
     *
     * @param pkg       来源包名
     * @param notifKey  StatusBarNotification.getKey()
     * @param title     通知标题
     * @param text      通知正文（服务层已把多个字段拼好）
     * @param postedAt  通知到达时间
     */
    public Result handle(String pkg, String notifKey, String title, String text, long postedAt) {
        Result result = new Result();
        NotificationParser parser = parserFor(pkg);
        if (parser == null) {
            result.dropped = true;
            return result;
        }
        String safeTitle = title == null ? "" : title.trim();
        String safeText = text == null ? "" : text.trim();
        String key = notifKey == null ? "" : notifKey;
        String finger = fingerprint(safeTitle, safeText);

        // 先取「同一个通知 key 上一次的处理结果」：系统更新同一条通知时 key 不变，
        // 这时不能再记一笔。必须在插入本次事件之前查，否则查到的就是刚插入的这条。
        NotifyEventStore.Event prev = events.latestByKey(key);

        // 落事件再解析：解析失败也要留痕，否则用户只会看到「没反应」。
        // 入库的 title/text 先脱敏：订单号、手机号、卡号留在库里没有任何诊断价值，
        // 却会随备份/导出扩散；解析仍然用原文，否则金额与商户规则会被星号打断。
        long eventId = events.insert(pkg, key, finger,
                TextMasker.mask(safeTitle), TextMasker.mask(safeText),
                0, Bill.KIND_NORMAL, 0, postedAt, postedAt,
                0, null, null);
        if (eventId <= 0) {
            // 唯一索引拦下 = 系统重发了同一条通知，直接丢弃，不再重复入账/提醒
            result.duplicate = true;
            // 返回一个明确的状态，调用方不必再靠「state==0 且 duplicate」去猜
            result.state = DbHelper.NE_STATE_DROPPED;
            return result;
        }

        String all = safeTitle + " " + safeText;
        if (!TxnKind.looksLikeTransaction(all)) {
            events.finish(eventId, DbHelper.NE_STATE_DROPPED, null, "不是交易类通知");
            result.dropped = true;
            return result;
        }

        ParsedTxn txn = parser.parse(safeTitle, safeText, postedAt);
        txn.notifKey = key;
        if (!txn.ok()) {
            events.finish(eventId, DbHelper.NE_STATE_FAILED, null,
                    txn.evidenceText().isEmpty() ? "未提取到金额" : txn.evidenceText());
            result.state = DbHelper.NE_STATE_FAILED;
            result.reason = "未提取到金额";
            return result;
        }
        // 回填解析结果：同一 key 的后续通知要靠这里的金额判断「是不是同一笔」
        events.updateParsed(eventId, txn.amountFen, txn.kind, txn.confidence, txn.txnTime);

        // 同一个通知 key 且金额未变 → 同一条通知被系统更新（加了时间/补充说明），复用已有账单。
        // 金额变了说明是另一笔，继续走正常入账流程，不能被这条规则吞掉。
        if (prev != null && prev.billUuid != null && prev.amountFen > 0
                && prev.amountFen == txn.amountFen) {
            events.finish(eventId, DbHelper.NE_STATE_POSTED, prev.billUuid, "同一通知内容更新，复用已有账单");
            result.txn = txn;
            result.state = DbHelper.NE_STATE_POSTED;
            result.billUuid = prev.billUuid;
            return result;
        }

        // 第二、三层去重：短窗口（时间缺失）+ 指纹窗口。
        // 放在候选匹配之前，避免两条一模一样的推送各自生成一条待确认。
        DedupeGate.Decision gate = dedupe.check(txn, scope());
        if (gate.duplicate) {
            events.finish(eventId, DbHelper.NE_STATE_DROPPED, null, "重复通知：" + gate.reason);
            result.duplicate = true;
            result.dropped = true;
            result.reason = gate.reason;
            return result;
        }

        AutoPoster.Result posted = poster.post(txn);
        events.finish(eventId, posted.state, posted.billUuid, posted.reason);
        // 真正落了一笔账才通知界面：解析失败 / 丢弃的不用刷
        if (posted.billUuid != null) {
            BillEvents.notifyChanged();
        }

        result.txn = txn;
        result.state = posted.state;
        result.billUuid = posted.billUuid;
        result.reason = posted.reason;
        return result;
    }

    /**
     * 当前账号作用域：参与去重指纹，避免切换账号后的第一笔同名同额交易被误判重复。
     * 取不到账号（未登录/首次启动）时返回空串，等价于不区分账号。
     */
    private String scope() {
        try {
            String name = new Prefs(context).getUsername();
            return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        } catch (RuntimeException e) {
            return "";
        }
    }

    /**
     * 内容指纹：标题 + 正文。
     * 同一条通知内容不变时指纹不变；「同一条支付通知被系统更新了内容」（比如加了时间戳）
     * 指纹会变，从而被当成新事件——这是想要的行为，因为内容变了通常意味着信息更全了。
     */
    private static String fingerprint(String title, String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest((title + "|" + text).getBytes(Charset.forName("UTF-8")));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8 && i < digest.length; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            // 摘要算法不可用（理论上不会发生）：退化成内容的 hash，仍能区分不同内容
            return Integer.toHexString((title + "|" + text).hashCode());
        }
    }
}
