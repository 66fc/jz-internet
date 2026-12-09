package com.jzteam.ledger.auto;

import android.content.Context;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.db.DbHelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 把解析结果落成账单。
 * <p>
 * 三条铁律：
 * <ol>
 *   <li><b>不确定就不写</b>：置信度不足、商户缺失、同金额候选多于一条，一律进待确认；</li>
 *   <li><b>同一笔交易只产生一条账单</b>：先按金额+商户+90 秒窗口找候选，唯一才复用；</li>
 *   <li><b>同金额的两笔真实消费不能被合并</b>：只有候选唯一时才复用，两条各自成为一笔。</li>
 * </ol>
 * 90 秒窗口只用于「找候选」，绝不是无条件的合并规则——这是原实现最容易出事的地方。
 */
public class AutoPoster {

    /** 自动入账的置信度门槛（数值集中在 {@link AutoConfig}，这里只做别名） */
    public static final int AUTO_THRESHOLD = AutoConfig.AUTO_POST_CONFIDENCE;
    /** 截图识别门槛更高：截图里没有订单号时，宁可让用户确认一次 */
    public static final int SCREENSHOT_AUTO_THRESHOLD = AutoConfig.SCREENSHOT_AUTO_CONFIDENCE;
    /** 候选匹配窗口：只用来找「可能是同一笔」的账单，不是合并依据 */
    public static final long MATCH_WINDOW_MS = AutoConfig.MATCH_WINDOW_MS;
    /** 通知与截图互相找候选时放宽到 2 分钟：用户截屏通常会比支付晚几秒到几十秒 */
    public static final long CROSS_SOURCE_WINDOW_MS = AutoConfig.CROSS_SOURCE_WINDOW_MS;
    /** 退款可以关联多久以内的原交易 */
    public static final long REFUND_MAX_AGE_MS = AutoConfig.REFUND_MAX_AGE_MS;
    /**
     * 退款页没有商户时的强时间约束：只认退款前 15 分钟内的同金额消费。
     * <p>
     * 微信退款详情页会保留原支付的「支付时间」，但 OCR 经常读不出商户；
     * 此时如果同金额的消费只有一笔且就发生在退款前，基本可以确定是原交易。
     * 超过这个窗口或同金额有多笔，一律进待确认，不能靠猜。
     */
    private static final long REFUND_NEAR_MS = 15L * 60 * 1000;

    private final BillDao dao;
    private final MerchantRules rules;
    private final Context context;

    public AutoPoster(Context context) {
        this.context = context.getApplicationContext();
        this.dao = new BillDao(context);
        this.rules = new MerchantRules(context);
    }

    /** 落库结果 */
    public static class Result {
        public int state;
        public String billUuid;
        public String reason;

        static Result of(int state, String billUuid, String reason) {
            Result r = new Result();
            r.state = state;
            r.billUuid = billUuid;
            r.reason = reason;
            return r;
        }
    }

    public Result post(ParsedTxn txn) {
        if (txn == null || !txn.ok()) {
            return Result.of(DbHelper.NE_STATE_FAILED, null, "未提取到金额");
        }
        if (txn.kind == Bill.KIND_REFUND) {
            return postRefund(txn);
        }
        // 订单号已经存在 → 同一笔交易的另一条通知（微信/支付宝都会重发），直接复用
        if (txn.orderNo != null) {
            Bill existing = dao.findByExtId(txn.orderNo);
            if (existing != null) {
                confirmIfPending(existing);
                return Result.of(DbHelper.NE_STATE_POSTED, existing.syncUuid, "订单号已存在，复用已有账单");
            }
        }

        List<Bill> candidates = normalCandidates(txn, MATCH_WINDOW_MS, false);
        Bill crossSource = singleCrossSourceCandidate(txn, candidates);
        if (crossSource != null) {
            confirmIfPending(crossSource);
            return Result.of(DbHelper.NE_STATE_POSTED, crossSource.syncUuid,
                    "与已有" + sourceLabel(crossSource.source) + "账单为同一笔，复用");
        }
        // 90 秒内没有候选时，再放宽到 2 分钟只找「另一种自动来源」：
        // 截图常常比支付通知晚几十秒，不能因此重复记一笔。
        if (candidates.isEmpty() && Bill.isAutoSource(txn.billSource)) {
            List<Bill> wider = normalCandidates(txn, CROSS_SOURCE_WINDOW_MS, true);
            crossSource = singleCrossSourceCandidate(txn, wider);
            if (crossSource != null) {
                confirmIfPending(crossSource);
                return Result.of(DbHelper.NE_STATE_POSTED, crossSource.syncUuid,
                        "与已有" + sourceLabel(crossSource.source) + "账单为同一笔，复用");
            }
        }
        // 有候选也不能直接合并：可能是同一笔的重发，也可能是同一分钟内的第二笔真实消费。
        // 两者在数据上无法区分（金额、商户、时间全都一样），按需求「歧义进待确认」处理。
        if (!candidates.isEmpty()) {
            Bill pending = save(txn, resolveCategory(txn), Bill.STATUS_PENDING);
            String reason = "附近有 " + candidates.size() + " 笔同金额交易";
            return Result.of(DbHelper.NE_STATE_PENDING, pending == null ? null : pending.syncUuid,
                    reason);
        }

        // 普通消费缺商户 = 不知道钱花给谁，必须人工确认；
        // 转账/红包/收款本来就没有商户，不该因为这点卡住自动入账。
        boolean needsMerchant = txn.kind == Bill.KIND_NORMAL || txn.kind == Bill.KIND_REFUND;
        int threshold = txn.billSource == Bill.SOURCE_SCREENSHOT
                ? SCREENSHOT_AUTO_THRESHOLD : AUTO_THRESHOLD;
        if (txn.confidence < threshold || (needsMerchant && txn.merchant == null)) {
            Bill pending = save(txn, resolveCategory(txn), Bill.STATUS_PENDING);
            return Result.of(DbHelper.NE_STATE_PENDING, pending == null ? null : pending.syncUuid,
                    txn.merchant == null ? "未识别到商户" : "置信度不足（" + txn.confidence + "）");
        }

        Bill bill = save(txn, resolveCategory(txn), Bill.STATUS_CONFIRMED);
        if (bill == null) {
            return Result.of(DbHelper.NE_STATE_FAILED, null, "写入账单失败");
        }
        return Result.of(DbHelper.NE_STATE_POSTED, bill.syncUuid, null);
    }

    /**
     * 退款：必须关联原交易，不能随意冲抵别的消费。
     * 原交易唯一 → 生成一条 kind=REFUND 的账单（金额记正数，统计时按负数抵消），
     * 并在原交易上累加已退金额，支持多次部分退款。
     */
    private Result postRefund(ParsedTxn txn) {
        // 已经记过同一笔退款（同原交易 + 同金额）就不再写
        List<Bill> existed = dao.findCandidates(txn.amountFen, txn.merchant, txn.txnTime, MATCH_WINDOW_MS);
        for (Bill b : existed) {
            if (b.kind == Bill.KIND_REFUND) {
                return Result.of(DbHelper.NE_STATE_POSTED, b.syncUuid, "重复退款通知，未重复入账");
            }
        }

        List<Bill> targets = dao.findRefundTargets(txn.merchant, txn.amountFen, txn.txnTime,
                REFUND_MAX_AGE_MS);
        // 商户对得上且只有一笔 → 直接关联。
        // 商户识别不出来（微信退款页常见）时不能直接拿 30 天内的同金额账单硬配，
        // 退回「退款前 15 分钟内、同金额、唯一」这条更强的时间约束。
        Bill origin = (targets.size() == 1 && txn.merchant != null) ? targets.get(0) : null;
        if (origin == null) {
            origin = singleNearbyRefundTarget(txn);
        }
        if (origin == null) {
            Bill pending = save(txn, CategoryRules.OTHER, Bill.STATUS_PENDING);
            String reason;
            if (targets.size() > 1) {
                reason = "有 " + targets.size() + " 笔可能原交易";
            } else if (txn.merchant == null) {
                reason = "退款未识别到商户，无法关联原交易";
            } else {
                reason = "未找到可关联的原交易";
            }
            return Result.of(DbHelper.NE_STATE_PENDING, pending == null ? null : pending.syncUuid,
                    reason);
        }

        Bill refund = save(txn, categoryOf(origin), Bill.STATUS_CONFIRMED);
        if (refund == null) {
            return Result.of(DbHelper.NE_STATE_FAILED, null, "写入退款账单失败");
        }
        refund.refundOf = origin.syncUuid;
        // 退款关联关系与累计退款额都要落库，否则统计对不上、界面上也看不出退的是哪一笔
        dao.addRefunded(origin.syncUuid, txn.amountFen);
        updateRefundLink(refund, origin.syncUuid);
        return Result.of(DbHelper.NE_STATE_POSTED, refund.syncUuid, "已关联原交易退款");
    }

    /**
     * 没有可靠商户时的退款关联：同金额、发生在退款前 15 分钟内、且只有一笔。
     * 微信退款页通常保留原支付的「支付时间」，所以这个窗口是可靠的；
     * 超过窗口或同金额有多笔就返回 null，让调用方进待确认。
     */
    private Bill singleNearbyRefundTarget(ParsedTxn txn) {
        List<Bill> candidates = dao.findRefundTargets(null, txn.amountFen, txn.txnTime,
                REFUND_NEAR_MS);
        long from = txn.txnTime - REFUND_NEAR_MS;
        long to = txn.txnTime + 60_000L;
        Bill only = null;
        for (Bill b : candidates) {
            long t = b.txnTime > 0 ? b.txnTime : b.createdAt;
            if (t < from || t > to) {
                continue;
            }
            if (only != null) {
                return null;
            }
            only = b;
        }
        return only;
    }

    private static String categoryOf(Bill origin) {
        return CategoryRules.isKnownCategory(Bill.TYPE_EXPENSE, origin.category)
                ? origin.category : CategoryRules.OTHER;
    }

    private void updateRefundLink(Bill refund, String originUuid) {
        android.content.ContentValues cv = new android.content.ContentValues();
        cv.put(DbHelper.COL_REFUND_OF, originUuid);
        cv.put(DbHelper.COL_UPDATED_AT, System.currentTimeMillis());
        cv.put(DbHelper.COL_DIRTY, 1);
        DbHelper.get(context).getWritableDatabase().update(DbHelper.TABLE_BILL, cv,
                DbHelper.COL_SYNC_UUID + "=?", new String[]{refund.syncUuid});
    }

    /**
     * 普通（非退款）候选：退款记录不参与「是不是同一笔消费」的判断。
     * <p>
     * 还必须同收支方向：一笔 100 元支出和一笔 100 元红包收入金额相同、时间相近，
     * 但它们绝不可能是同一笔，不先按方向过滤就会凭空造出「歧义」把自动入账卡住。
     * 转账/红包/收款这类特殊性质同理，性质不同就不能互为候选。
     */
    private List<Bill> normalCandidates(ParsedTxn txn, long windowMs, boolean allowNullMerchant) {
        List<Bill> all = dao.findCandidates(txn.amountFen, txn.merchant, txn.txnTime, windowMs,
                allowNullMerchant);
        List<Bill> list = new ArrayList<>();
        for (Bill b : all) {
            if (b.kind == Bill.KIND_REFUND || b.type != txn.type) {
                continue;
            }
            if (txn.kind != Bill.KIND_NORMAL && b.kind != txn.kind) {
                continue;
            }
            list.add(b);
        }
        return list;
    }

    /**
     * 候选里是否只有一条「另一种自动来源」的账单，可以安全复用。
     * <p>
     * 只在通知/截图两种来源之间合并：同一来源的重复推送仍然按歧义处理，
     * 手工账和导入账也不自动合并，避免把用户自己记的那笔吞掉。
     */
    private Bill singleCrossSourceCandidate(ParsedTxn txn, List<Bill> candidates) {
        if (candidates == null || candidates.size() != 1
                || !Bill.isAutoSource(txn.billSource)) {
            return null;
        }
        Bill b = candidates.get(0);
        if (!Bill.isAutoSource(b.source) || b.source == txn.billSource
                || b.kind != txn.kind) {
            return null;
        }
        long billTime = b.txnTime > 0 ? b.txnTime : b.createdAt;
        if (txn.txnTime > 0 && billTime > 0
                && Math.abs(billTime - txn.txnTime) > CROSS_SOURCE_WINDOW_MS) {
            return null;
        }
        return b;
    }

    private static String sourceLabel(int source) {
        return source == Bill.SOURCE_SCREENSHOT ? "截图" : "通知";
    }

    /** 候选是待确认的，说明用户还没处理；这次匹配成功就顺手确认掉 */
    private void confirmIfPending(Bill bill) {
        if (bill.status == Bill.STATUS_PENDING) {
            dao.updateStatus(bill.id, Bill.STATUS_CONFIRMED);
        }
    }

    /** 分类：商户规则（精确/别名）> 关键词 > 特殊性质默认分类 > 其他 */
    private String resolveCategory(ParsedTxn txn) {
        String byRule = rules.lookup(txn.type, txn.merchant);
        if (byRule != null) {
            txn.addEvidence("商户规则命中「" + byRule + "」");
            return byRule;
        }
        String byKind = CategoryRules.categoryForKind(txn.kind);
        if (byKind != null) {
            return byKind;
        }
        String byKeyword = CategoryRules.categoryOf(txn.type, txn.merchant, txn.text);
        if (!CategoryRules.OTHER.equals(byKeyword)) {
            txn.addEvidence("关键词命中「" + byKeyword + "」");
        }
        return byKeyword;
    }

    /** 写入账单；失败（唯一索引冲突等）返回 null，由上层记失败事件 */
    private Bill save(ParsedTxn txn, String category, int status) {
        Bill bill = new Bill();
        bill.type = txn.type;
        bill.kind = txn.kind;
        bill.category = category == null ? CategoryRules.OTHER : category;
        bill.amount = txn.amountFen;
        bill.txnTime = txn.txnTime > 0 ? txn.txnTime : System.currentTimeMillis();
        bill.date = dayOf(bill.txnTime);
        bill.note = noteOf(txn);
        bill.createdAt = System.currentTimeMillis();
        bill.source = txn.billSource;
        bill.merchant = txn.merchant;
        bill.status = status;
        bill.recon = Bill.RECON_NONE;
        bill.extId = txn.orderNo;
        try {
            long id = dao.insert(bill);
            if (id <= 0) {
                return null;
            }
            bill.id = id;
            return bill;
        } catch (RuntimeException e) {
            // ext_id 唯一索引冲突：极少数情况下订单号已被另一笔账单占用
            return null;
        }
    }

    /** 备注沿用「记一笔」的 20 字上限，避免编辑页把长备注截断 */
    private static final int NOTE_MAX = 20;

    private String noteOf(ParsedTxn txn) {
        String base = txn.merchant;
        if ((base == null || base.isEmpty()) && txn.billSource == Bill.SOURCE_SCREENSHOT) {
            base = "截图记账";
        }
        if (base == null || base.isEmpty()) {
            base = txn.text == null ? "" : txn.text;
        }
        String note = base.replaceAll("\\s+", " ").trim();
        return note.length() > NOTE_MAX ? note.substring(0, NOTE_MAX) : note;
    }

    /** yyyy-MM-dd，用交易时间而不是插入时间：跨零点的支付必须记在当天 */
    public static String dayOf(long millis) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(millis));
    }
}
