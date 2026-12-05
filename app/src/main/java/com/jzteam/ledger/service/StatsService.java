package com.jzteam.ledger.service;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import com.jzteam.ledger.stats.MonthStats;
import com.jzteam.ledger.stats.StatsCalculator;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.Notifications;

/**
 * 月度统计的 started service。
 * <p>
 * 为什么是 started 而不是 bound：
 * 1）调用方（首页菜单）只要「派活」，不需要服务返回结果、也不需要和服务保持连接，发完就能走；
 * 2）started service 的生命周期由 startService / stopSelf 控制，做完自己停，不需要管理连接数；
 * 3）bound service 适合「Activity 一直在用、要 IPC 拿返回值」的场景，这里返回的是持久化结果，
 *    SharedPreferences 已经承担了「结果交付」，再用 binder 就是多余的复杂度。
 * <p>
 * 线程：Service 的 onStartCommand 跑在主线程，数据库 SUM 再快也不能压在主线程上，
 * 所以用 HandlerThread 串行跑，查完回到主线程 stopSelf。
 * <p>
 * Android 8.0 限制：应用在后台时 startService 会抛 IllegalStateException（或直接被拒），
 * 因此这里用 startForegroundService 启动，并在 onStartCommand 里 5 秒内 startForeground，
 * 让系统把这次执行当成「用户可见的前台任务」——这也是本项目的进阶项。
 * <p>
 * 返回值是 {@code START_NOT_STICKY}（不是 STICKY）：统计是一次性任务，结果已经落到
 * SharedPreferences，系统被杀后替我们重建重跑没有意义，反而可能重复发通知。
 */
public class StatsService extends Service {

    private static final String TAG = "StatsService";

    /** 手动触发统计 */
    public static final String ACTION_RUN = "com.jzteam.ledger.action.RUN_STATS";
    /** 统计完成后的应用内广播（页面收到后刷新那张卡片） */
    public static final String ACTION_STATS_UPDATED =
            "com.jzteam.ledger.action.STATS_UPDATED";
    /** 可选参数：指定统计哪个月（默认当月） */
    public static final String EXTRA_YM = "extra_ym";

    private HandlerThread workerThread;
    private Handler worker;
    private Handler main;
    private boolean inForeground;

    /** 首页菜单「立即统计」调用：统计当月 */
    public static void start(Context context) {
        start(context, DateUtil.currentMonth());
    }

    public static void start(Context context, String ym) {
        Intent intent = new Intent(context, StatsService.class);
        intent.setAction(ACTION_RUN);
        intent.putExtra(EXTRA_YM, ym);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // 8.0 起必须用前台服务的方式启动，否则后台会被系统拦住
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception e) {
            // Android 12+ 在后台/配额耗尽时会在这里抛 ForegroundServiceStartNotAllowedException，
            // 不能让调用方（Activity）跟着崩；本次统计放弃，靠 JobScheduler 的月度任务兜底
            Log.e(TAG, "启动统计服务失败", e);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("stats-worker");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        main = new Handler(Looper.getMainLooper());
        Notifications.ensureChannels(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // intent 可能为 null（系统按 START_STICKY 重建时会这样回调），
        // 但本服务返回的是 START_NOT_STICKY，实际不会被重建；这里仍兜底用当月，
        // 防御的是「某些 ROM 行为不一致」或未来改成 STICKY 的情况
        String ym = DateUtil.currentMonth();
        if (intent != null && intent.getStringExtra(EXTRA_YM) != null) {
            ym = intent.getStringExtra(EXTRA_YM);
        }
        final String targetYm = ym;

        // 必须在 5 秒内 startForeground，否则系统直接 ANR / 杀进程；
        // Android 12 起后台启动前台服务可能被拒，这里吞掉异常继续跑（统计很快就结束）
        try {
            startForeground(Notifications.ID_STATS, Notifications.buildStatsNotification(this, targetYm));
            inForeground = true;
        } catch (Exception e) {
            // 已经被 startForegroundService 拉起却没能进前台：继续跑并在稍后 stopSelf，
            // 系统会按「没有及时 startForeground」抛 RemoteServiceException，所以这里直接收尾。
            inForeground = false;
            Log.e(TAG, "startForeground 失败，停止本次统计", e);
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        final int startIdSnapshot = startId;
        Handler workerRef = worker;
        if (workerRef == null) {
            // 极端情况下服务已被销毁，直接收尾，不留半截状态
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        workerRef.post(() -> runStats(targetYm, startIdSnapshot));
        // 一次性统计任务：结果已落 SharedPreferences，不需要系统被杀后替我们重建重跑
        return START_NOT_STICKY;
    }

    /** 子线程：查库 + 落盘 + 广播 */
    private void runStats(String ym, int startId) {
        // 先拿局部引用：onDestroy 会把字段置空，收尾时不能依赖字段还活着
        final Handler mainRef = main;
        try {
            MonthStats stats = StatsCalculator.computeAndSave(this, ym);
            // 只记月份，不记金额：logcat 里任何应用都能读，
            // 把收支金额打出来等于把账单数据公开到日志里
            Log.i(TAG, "统计完成 " + stats.ym + "（金额不落日志）");

            Intent done = new Intent(ACTION_STATS_UPDATED).setPackage(getPackageName());
            done.putExtra(EXTRA_YM, stats.ym);
            sendBroadcast(done);
        } catch (Exception e) {
            Log.e(TAG, "统计失败", e);
        } finally {
            if (mainRef != null) {
                mainRef.post(() -> finish(startId));
            }
        }
    }

    /** 回到主线程收尾：撤掉通知 + 停服务（startId 保证多次触发不会互相踩） */
    private void finish(int startId) {
        if (inForeground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } else {
                stopForeground(true);
            }
            inForeground = false;
        }
        stopSelf(startId);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        // 清理：线程必须退出，否则 HandlerThread 会泄漏
        if (workerThread != null) {
            workerThread.quitSafely();
            workerThread = null;
        }
        worker = null;
        main = null;
        Log.i(TAG, "onDestroy 清理完成");
    }

    /** started service 不提供 binder，返回 null 即可 */
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
