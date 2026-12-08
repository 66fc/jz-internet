package com.jzteam.ledger;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.util.Prefs;
import com.jzteam.ledger.util.SecureTokenStore;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * 真机/模拟器上的账号隔离冒烟测试：
 * 账号 A、B 各自有账单和预算，退出/登录切换后不能互相看到；
 * 云端令牌落盘必须是 Keystore 密文。
 */
@RunWith(AndroidJUnit4.class)
public class LocalAccountIsolationInstrumentedTest {

    private static final String PASSWORD = "Qa12345678";

    private final Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final String suffix = String.valueOf(System.currentTimeMillis());

    @After
    public void logout() {
        new Prefs(app).logout();
    }

    @Test
    public void localAccountsDoNotShareBillsBudgetsOrPlainToken() {
        Prefs prefs = new Prefs(app);
        prefs.logout();

        String accountA = "deviceA" + suffix;
        String accountB = "deviceB" + suffix;

        assertEquals(Prefs.Result.OK, prefs.register(accountA, PASSWORD));
        // 登录/注册会切换数据文件；实际 App 由新 Activity 重新 new Prefs，这里同样重建，
        // 避免测试拿到注册前的 guest 数据文件。
        Prefs prefsA = new Prefs(app);
        BillDao daoA = new BillDao(app);
        Bill a = new Bill(Bill.TYPE_EXPENSE, "餐饮", 1234L,
                "2026-12-08", "A-only-" + suffix, System.currentTimeMillis());
        assertTrue(daoA.insert(a) > 0);
        prefsA.setBudget("2026-12", 12345L);

        prefsA.logout();
        assertEquals(Prefs.Result.OK, prefsA.register(accountB, PASSWORD));
        Prefs prefsB = new Prefs(app);
        BillDao daoB = new BillDao(app);
        assertEquals("B 首次登录不能看到 A 的账单", 0, daoB.queryAll().size());
        assertEquals("B 首次登录不能看到 A 的预算", 0L, prefsB.getBudget("2026-12"));

        Bill b = new Bill(Bill.TYPE_EXPENSE, "交通", 5678L,
                "2026-12-08", "B-only-" + suffix, System.currentTimeMillis());
        assertTrue(daoB.insert(b) > 0);
        prefsB.setBudget("2026-12", 6789L);
        assertEquals(1, daoB.queryAll().size());

        prefsB.logout();
        assertEquals(Prefs.Result.OK, prefsB.login(accountA, PASSWORD));
        Prefs prefsA2 = new Prefs(app);
        BillDao daoA2 = new BillDao(app);
        List<Bill> aBills = daoA2.queryAll();
        assertEquals("A 重新登录应只看到自己的 1 条账单", 1, aBills.size());
        assertEquals("A-only-" + suffix, aBills.get(0).note);
        assertEquals(12345L, prefsA2.getBudget("2026-12"));
        assertFalse("A 的账本里不能出现 B 的账单",
                aBills.get(0).note.startsWith("B-only-"));
    }

    @Test
    public void cloudTokenIsEncryptedAtRest() {
        String token = "device-token-" + suffix;
        String encrypted = SecureTokenStore.encrypt(app, token);
        assertNotNull("Android 14 上 Keystore 应可用", encrypted);
        assertTrue("落盘令牌应带加密前缀", encrypted.startsWith("v1:"));
        assertFalse("密文不能包含明文", encrypted.contains(token));
        assertEquals(token, SecureTokenStore.decrypt(app, encrypted));

        Prefs prefs = new Prefs(app);
        prefs.logout();
        String tokenUser = "tokenUser" + suffix;
        assertEquals(Prefs.Result.OK, prefs.register(tokenUser, PASSWORD));
        prefs.saveCloudSession(987654321L, tokenUser, token,
                System.currentTimeMillis() + 86400000L);
        String raw = app.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
                .getString("cloud_token", "");
        assertTrue("Prefs 落盘的 cloud_token 必须是密文", raw.startsWith("v1:"));
        assertEquals(token, prefs.getCloudToken());
    }
}
