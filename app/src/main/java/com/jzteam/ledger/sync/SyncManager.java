package com.jzteam.ledger.sync;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.db.GameDao;
import com.jzteam.ledger.net.AuthClient;
import com.jzteam.ledger.net.SyncClient;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.Prefs;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * 同步调度：把「什么时候同步」和「怎么同步」分开。
 *
 * <p>触发方式有三种，都汇到这里：
 * <ul>
 *   <li>{@link #requestSync()}：本地有改动（记一笔 / 改账 / 删账 / 导入 / 清空），
 *       1.5 秒内连续改几次只同步一次；</li>
 *   <li>{@link #syncIfStale()}：回到前台时按 5 分钟节流，避免来回切页面就打服务器；</li>
 *   <li>{@link #syncNow(Callback)}：用户在「我的」页点「立即同步」。</li>
 * </ul>
 *
 * <p>失败不弹窗、不打断记账：网络错误只写进 {@code Prefs} 的状态里，
 * 界面自己决定怎么显示。同一时刻只跑一个同步任务，跑的时候又有触发会记一个 pending，
 * 结束后补一次。
 */
public final class SyncManager {

    private static final String TAG = "SyncManager";

    /** 写操作后的合并窗口：连续记几笔只会同步一次 */
    private static final long DEBOUNCE_MS = 1500L;
    /** 回到前台的最小间隔：5 分钟内的切换不重复拉 */
    public static final long STALE_MS = 5 * 60 * 1000L;

    private static SyncManager instance;

    public static synchronized SyncManager get(Context context) {
        if (instance == null) {
            instance = new SyncManager(context.getApplicationContext());
        }
        return instance;
    }

    /** 同步结果，回调在主线程 */
    public static final class Result {
        public boolean ok;
        public int pushed;
        public int applied;
        public int deleted;
        /** 分类/预算/设置实际变化的条数 */
        public int configApplied;
        public boolean needRelogin;
        public String message = "";
    }

    public interface Callback {
        void onResult(Result result);
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());

    private boolean running;
    private boolean pending;
    private long lastAttemptAt;

    private final List<Callback> waiting = new ArrayList<>();
    /**
     * 常驻观察者（界面在 onResume 注册、onPause 注销）。
     * 自动同步是「用户没点任何按钮」时发生的，没有等待者，必须靠它把
     * 「云端拉回来几条」这件事告诉界面去刷新，否则要等下次切页面才能看到。
     */
    private final List<Callback> observers = new ArrayList<>();

    private final Runnable debounced = () -> sync(null);

    private SyncManager(Context app) {
        this.app = app;
    }

    /** 本地有改动（记账 / 改账 / 删账 / 导入 / 清空）后调用 */
    public void requestSync() {
        main.removeCallbacks(debounced);
        main.postDelayed(debounced, DEBOUNCE_MS);
    }

    /** 回到前台：距上次尝试超过 5 分钟才同步 */
    public void syncIfStale() {
        if (System.currentTimeMillis() - lastAttemptAt < STALE_MS) {
            return;
        }
        sync(null);
    }

    /** 手动同步（带回调） */
    public void syncNow(Callback callback) {
        sync(callback);
    }

    /** 注册常驻观察者：自动同步拉回新数据时通知界面刷新 */
    public void addObserver(Callback observer) {
        if (observer != null && !observers.contains(observer)) {
            observers.add(observer);
        }
    }

    public void removeObserver(Callback observer) {
        observers.remove(observer);
    }

    private void sync(Callback callback) {
        main.removeCallbacks(debounced);
        if (callback != null) {
            waiting.add(callback);
        }
        if (running) {
            // 已经有一次在跑：等它结束后再补一次，保证这期间的改动也会被推上去
            pending = true;
            return;
        }

        final Prefs prefs = new Prefs(app);
        if (!prefs.hasValidCloudToken()) {
            Result r = new Result();
            r.ok = false;
            r.needRelogin = true;
            r.message = "登录已过期，请重新登录";
            finish(r);
            return;
        }
        // 本地账本已按账号分库；这里仍校验当前账号与账本归属，
        // 防止旧库/异常路径把 A 的账单上传到 B 的云端。
        if (!prefs.claimOrVerifyLedgerOwner(prefs.getCloudUserId(), prefs.getUsername())) {
            Result r = new Result();
            r.ok = false;
            r.message = "当前本地账本已绑定其他云账号，已阻止同步以保护账单隐私。请切回原账号；如需迁移，请先导出后再导入目标账号。";
            finish(r);
            return;
        }

        running = true;
        lastAttemptAt = System.currentTimeMillis();
        final long beforeSync = System.currentTimeMillis();
        final String token = prefs.getCloudToken();
        final long since = prefs.getLastSync();
        final BillDao dao = new BillDao(app);
        final GameDao game = new GameDao(app);

        new Thread(() -> {
            Result r = new Result();
            try {
                SyncClient client = new SyncClient(AuthClient.DEFAULT_BASE_URL);
                SyncClient.SyncResult sr = client.sync(token, since, dao, prefs, game);
                r.pushed = sr.pushed;
                r.deleted = sr.deleted;
                r.applied = dao.applyRemote(sr.remoteBills, new HashSet<>(sr.pushedUuids),
                        new HashSet<>(sr.conflictUuids), beforeSync);
                r.configApplied = prefs.applyRemoteCategories(sr.remoteCategories)
                        + prefs.applyRemoteBudgets(sr.remoteBudgets)
                        + prefs.applyRemoteSettings(sr.remoteSettings);
                if (!sr.remoteCategories.isEmpty()) {
                    com.jzteam.ledger.util.Category.refresh(app);
                }
                if (!sr.remoteSettings.isEmpty()) {
                    com.jzteam.ledger.reminder.ReminderScheduler.applyFromPrefs(app);
                    // 月度统计开关也是同步设置，远端改成开/关后要跟着排期或取消 Job。
                    if (prefs.isMonthlyJobEnabled()) {
                        com.jzteam.ledger.service.StatsJobScheduler.scheduleMonthly(app);
                    } else {
                        com.jzteam.ledger.service.StatsJobScheduler.cancel(app);
                    }
                    // 截图开关同步到本机后，监听器也要跟着启停；没有权限时 start 内部会保持关闭。
                    if (prefs.isScreenshotEnabled()) {
                        com.jzteam.ledger.service.ScreenshotWatcher.start(app);
                    } else {
                        com.jzteam.ledger.service.ScreenshotWatcher.stop(app);
                    }
                    // 天气城市也走设置同步：别的设备换了城市，本机要重新取一次天气。
                    com.jzteam.ledger.net.WeatherFetcher.refresh(app);
                }
                // 游戏化三表：打卡日 / 徽章 / 挑战跟着云走，别的设备拿了徽章这台也要有。
                r.applied += game.applyRemoteStreakDays(sr.remoteStreakDays);
                r.applied += game.applyRemoteBadges(sr.remoteBadges);
                r.applied += game.applyRemoteChallenges(sr.remoteChallenges);
                // 只清本次真正推上去的那批；同步期间新改的行 updatedAt 更晚，留着脏标等下次
                dao.clearDirty(sr.pushedUuids, beforeSync);
                dao.clearTombstones(sr.tombstoneUuids);
                game.clearDirtyBefore(beforeSync);
                prefs.setLastSync(sr.serverTime);
                prefs.setLastSyncAt(System.currentTimeMillis());
                prefs.setLastSyncError("");
                r.ok = true;
            } catch (SyncClient.SyncException e) {
                r.ok = false;
                r.needRelogin = e.isUnauthorized();
                r.message = e.getMessage() == null ? "同步失败" : e.getMessage();
                if (!e.isUnauthorized()) {
                    // 网络错误只记状态，不打扰用户
                    prefs.setLastSyncError(r.message);
                }
                Log.w(TAG, "sync failed: " + r.message);
            } catch (Exception e) {
                r.ok = false;
                r.message = "同步失败：" + e;
                prefs.setLastSyncError(r.message);
                Log.e(TAG, "sync crashed", e);
            }
            finish(r);
        }, "ledger-sync").start();
    }

    /** 在主线程收尾：清运行标记、补一次待处理的同步、回调所有等待者 */
    private void finish(Result result) {
        main.post(() -> {
            running = false;
            List<Callback> list = new ArrayList<>(waiting);
            waiting.clear();
            for (Callback cb : list) {
                cb.onResult(result);
            }
            // 自动同步没有等待者，拉回了新数据要单独通知界面刷新
            if (result.ok && (result.applied > 0 || result.configApplied > 0)) {
                for (Callback observer : new ArrayList<>(observers)) {
                    observer.onResult(result);
                }
            }
            if (pending) {
                pending = false;
                sync(null);
            }
        });
    }
}
