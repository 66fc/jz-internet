package com.jzteam.ledger.auto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.jzteam.ledger.db.Bill;

import org.junit.Test;

/**
 * 三层去重里第二、三层的单元测试。
 * <p>
 * 全是纯 JVM 用例：{@link DedupeGate} 不依赖 Context、数据库和真机通知，
 * 时间通过注入的 {@link DedupeGate.Clock} 推进，所以窗口边界可以精确验证，
 * 不必真的 sleep 10 秒/120 秒。
 */
public class DedupeGateTest {

    /** 可推进的假时钟 */
    private static final class FakeClock implements DedupeGate.Clock {
        long now = 1_800_000_000_000L;

        @Override
        public long now() {
            return now;
        }

        void advance(long ms) {
            now += ms;
        }
    }

    private static ParsedTxn txn(long amountFen, String merchant, long txnTime, boolean inferred) {
        ParsedTxn t = new ParsedTxn();
        t.pkg = WechatParser.PKG;
        t.type = Bill.TYPE_EXPENSE;
        t.kind = Bill.KIND_NORMAL;
        t.amountFen = amountFen;
        t.merchant = merchant;
        t.txnTime = txnTime;
        t.timeInferred = inferred;
        return t;
    }

    /** 同一通知被系统更新 3 次（内容一致、时间缺失），只能放行第一条 */
    @Test
    public void sameNotificationUpdatedThreeTimes_onlyFirstPasses() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 64, clock);
        ParsedTxn first = txn(2300, "星巴克", clock.now, true);

        assertFalse(gate.check(first).duplicate);
        clock.advance(200);
        assertTrue(gate.check(txn(2300, "星巴克", clock.now, true)).duplicate);
        clock.advance(300);
        assertTrue(gate.check(txn(2300, "星巴克", clock.now, true)).duplicate);
    }

    /** 内容相同但交易时间明确不同：是两笔真实消费，不能被合并 */
    @Test
    public void sameContentDifferentTime_isNotDuplicate() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 64, clock);

        long t1 = clock.now - 60_000;
        long t2 = clock.now - 30_000;
        assertFalse(gate.check(txn(2300, "便利店", t1, false)).duplicate);
        assertFalse(gate.check(txn(2300, "便利店", t2, false)).duplicate);
    }

    /** 时间缺失的连续两条：10 秒窗口内必须判重 */
    @Test
    public void nullTimeConsecutive_withinShortWindow_isDuplicate() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 64, clock);

        assertFalse(gate.check(txn(1500, "瑞幸", clock.now, true)).duplicate);
        clock.advance(9_999);
        assertTrue(gate.check(txn(1500, "瑞幸", clock.now, true)).duplicate);
    }

    /** 超出 10 秒窗口后，同样两条应各自入账（可能是真的买了两杯） */
    @Test
    public void nullTimeConsecutive_afterShortWindow_isAccepted() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 64, clock);

        assertFalse(gate.check(txn(1500, "瑞幸", clock.now, true)).duplicate);
        clock.advance(10_001);
        assertFalse(gate.check(txn(1500, "瑞幸", clock.now, true)).duplicate);
    }

    /** 指纹窗口 120 秒：窗口内重复、窗口外放行 */
    @Test
    public void fingerprintWindow_boundary() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 64, clock);
        long txnTime = clock.now - 5_000;

        assertFalse(gate.check(txn(8800, "京东", txnTime, false)).duplicate);
        clock.advance(119_000);
        assertTrue(gate.check(txn(8800, "京东", txnTime, false)).duplicate);
        // 超过 120 秒后指纹过期；同时「上一条指纹」仍在，需要再造一条不同的交易把 lastAccepted 顶掉
        clock.advance(2_000);
        assertFalse(gate.check(txn(9900, "京东", txnTime, false)).duplicate);
        assertFalse(gate.check(txn(8800, "京东", txnTime, false)).duplicate);
    }

    /** 切换账号：同样的交易在另一个账号下不能被上一个账号的指纹挡住 */
    @Test
    public void differentScope_isNotDuplicate() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 64, clock);
        ParsedTxn t = txn(2300, "星巴克", clock.now, true);

        assertFalse(gate.check(t, "alice").duplicate);
        assertFalse(gate.check(t, "bob").duplicate);
    }

    /** 容量上限：超过后淘汰最旧的，不能无限增长 */
    @Test
    public void capacity_isEnforced() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 8, clock);
        for (int i = 1; i <= 20; i++) {
            assertFalse(gate.check(txn(100 + i, "商户" + i, clock.now - i, false)).duplicate);
            clock.advance(1);
        }
        assertTrue(gate.fingerprintCount() <= 8);
    }

    /** reset 之后同一笔交易可以再次通过（退出登录场景） */
    @Test
    public void reset_clearsState() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 64, clock);
        ParsedTxn t = txn(2300, "星巴克", clock.now, true);

        assertFalse(gate.check(t).duplicate);
        assertTrue(gate.check(t).duplicate);
        gate.reset();
        assertEquals(0, gate.fingerprintCount());
        assertFalse(gate.check(t).duplicate);
    }

    /** 指纹必须区分金额与商户，否则不同交易会被误合并 */
    @Test
    public void fingerprint_distinguishesAmountAndMerchant() {
        FakeClock clock = new FakeClock();
        DedupeGate gate = new DedupeGate(10_000L, 120_000L, 64, clock);

        assertFalse(gate.check(txn(2300, "星巴克", clock.now, true)).duplicate);
        assertFalse(gate.check(txn(2400, "星巴克", clock.now, true)).duplicate);
        assertFalse(gate.check(txn(2300, "瑞幸", clock.now, true)).duplicate);
    }
}
