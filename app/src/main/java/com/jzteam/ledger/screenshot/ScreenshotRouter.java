package com.jzteam.ledger.screenshot;

import android.content.Context;

import com.jzteam.ledger.auto.AutoPoster;
import com.jzteam.ledger.auto.BillEvents;
import com.jzteam.ledger.auto.NotifyEventStore;
import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.DbHelper;

/**
 * 截图 → 事件留痕 → 解析 → 入账。
 * <p>
 * 和 {@link com.jzteam.ledger.auto.NotifyRouter} 平行的入口，复用同一套
 * {@link AutoPoster} 入账逻辑与 {@link NotifyEventStore} 事件表；
 * 区别是来源固定为截图、去重键用图片内容 SHA-256，同一张截图重复扫描不会重复记账。
 */
public class ScreenshotRouter {

    public static final String PKG = ScreenshotPayParser.PKG;
    /** 截图里的支付时间与截图拍摄时间相差超过这个范围，就不自动入账 */
    private static final long MAX_CAPTURE_SKEW_MS = 60 * 60_000L;

    private final NotifyEventStore events;
    private final AutoPoster poster;

    public ScreenshotRouter(Context context) {
        this.events = new NotifyEventStore(context);
        this.poster = new AutoPoster(context);
    }

    public static class Result {
        public boolean duplicate;
        public boolean dropped;
        public boolean failed;
        public ParsedTxn txn;
        /** DbHelper.NE_STATE_* */
        public int state;
        public String reason;
        public String billUuid;
        public String imageKey;
        /** OCR 原文，便于调试与手动补录 */
        public String ocrText;

        public boolean shouldNotify() {
            return !duplicate && !dropped && !failed
                    && (state == DbHelper.NE_STATE_POSTED || state == DbHelper.NE_STATE_PENDING);
        }
    }

    /**
     * @param imageKey 图片内容 SHA-256（同图重复扫描时用来去重）
     * @param ocrText  本机 OCR 原文
     */
    public Result handle(String imageKey, String ocrText, long capturedAt) {
        Result result = new Result();
        result.imageKey = imageKey;
        result.ocrText = ocrText == null ? "" : ocrText;

        String key = "screenshot:" + (imageKey == null ? "" : imageKey);
        String text = result.ocrText;
        long now = System.currentTimeMillis();

        // 先落事件再解析：OCR/解析失败也要留痕，用户才能知道「为什么没记上」
        long eventId = events.insert(PKG, key, imageKey, "截图记账", text,
                0, Bill.KIND_NORMAL, 0, now, capturedAt,
                0, null, null);
        if (eventId <= 0) {
            result.duplicate = true;
            result.state = DbHelper.NE_STATE_DROPPED;
            return result;
        }

        if (!ScreenshotPayParser.looksLikePayment(text)) {
            events.finish(eventId, DbHelper.NE_STATE_DROPPED, null, "不是支付截图");
            result.dropped = true;
            return result;
        }

        ScreenshotPayParser parser = new ScreenshotPayParser();
        ParsedTxn txn = parser.parse(text, capturedAt);
        txn.notifKey = key;
        if (!txn.ok()) {
            events.finish(eventId, DbHelper.NE_STATE_FAILED, null,
                    txn.evidenceText().isEmpty() ? "未提取到金额" : txn.evidenceText());
            result.failed = true;
            result.state = DbHelper.NE_STATE_FAILED;
            result.reason = "未提取到金额";
            return result;
        }

        // 截的是旧的支付页（比如翻历史账单再截图）时，不能当成刚发生的消费自动入账；
        // 把置信度压到门槛以下，让它进待确认，用户看一眼就能判断。
        long skew = 0;
        if (txn.txnTime > 0 && capturedAt > 0) {
            skew = Math.abs(capturedAt - txn.txnTime);
            if (skew > MAX_CAPTURE_SKEW_MS) {
                txn.confidence = Math.min(txn.confidence, 50);
                txn.addEvidence("截图与支付时间相差 "
                        + Math.max(1, skew / 60_000L) + " 分钟");
            }
        }

        events.updateParsed(eventId, txn.amountFen, txn.kind, txn.confidence, txn.txnTime);
        AutoPoster.Result posted = poster.post(txn);
        // 待确认原因说清楚：不是「识别不出来」，而是截图里的支付时间太久远，
        // 系统为避免把历史账当新消费，主动压到待确认。
        if (skew > MAX_CAPTURE_SKEW_MS && posted.state == DbHelper.NE_STATE_PENDING) {
            posted.reason = "截图与支付时间相差 "
                    + Math.max(1, skew / 60_000L) + " 分钟，已放待确认";
        }
        events.finish(eventId, posted.state, posted.billUuid, posted.reason);
        if (posted.billUuid != null) {
            BillEvents.notifyChanged();
        }

        result.txn = txn;
        result.state = posted.state;
        result.reason = posted.reason;
        result.billUuid = posted.billUuid;
        return result;
    }

    /** OCR / 解码失败也落一条事件，状态页才能解释「截图没有变成账单」 */
    public Result recordFailure(String imageKey, String reason, long capturedAt) {
        Result result = new Result();
        result.imageKey = imageKey;
        result.failed = true;
        result.state = DbHelper.NE_STATE_FAILED;
        result.reason = reason == null || reason.isEmpty() ? "截图识别失败" : reason;
        String key = "screenshot:" + (imageKey == null ? "" : imageKey);
        long eventId = events.insert(PKG, key, imageKey, "截图记账", "",
                0, Bill.KIND_NORMAL, 0, System.currentTimeMillis(), capturedAt,
                0, null, null);
        if (eventId > 0) {
            events.finish(eventId, DbHelper.NE_STATE_FAILED, null, result.reason);
        }
        return result;
    }
}
