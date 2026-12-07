package com.jzteam.ledger.service;

import android.app.NotificationManager;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.MediaStore;
import android.util.Log;

import com.jzteam.ledger.R;
import com.jzteam.ledger.db.DbHelper;
import com.jzteam.ledger.screenshot.ScreenshotProcessor;
import com.jzteam.ledger.screenshot.ScreenshotRouter;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * 截图监听器。
 * <p>
 * 不再用前台服务：常驻通知对用户是噪音，Android 8+ 又必须为前台服务挂一条通知，
 * 两者无法同时满足。这里把 ContentObserver 挂在系统已经绑定的
 * {@link PayNotificationService}（NotificationListenerService）上——它本来就要常驻，
 * 不需要额外通知。通知监听未授权时截图监听也不会工作，设置页会明确提示。
 * <p>
 * 只监听截图（按文件名/路径包含 screenshot / 截屏 / 截图 过滤），不是扫描整本相册；
 * 识别全部在设备上完成，不上传图片或文字。
 */
public final class ScreenshotWatcher {

    private static final String TAG = "ScreenshotWatcher";

    /** 启动时回看最近 1 小时：用户常常先截图、过一会儿才打开开关或升级版本 */
    private static final long RECENT_WINDOW_MS = 60 * 60 * 1000L;
    private static final int MAX_BATCH = 50;
    /** 单次扫描最多翻 10 页（500 行），防止一次涌入大量图片时卡住主线程 */
    private static final int MAX_PAGES = 10;

    private static final Object LOCK = new Object();
    private static HandlerThread observerThread;
    private static Handler observerHandler;
    private static ContentObserver observer;
    private static ExecutorService worker;
    private static long lastMaxId = -1L;
    private static boolean legacyNotificationCleared;

    private ScreenshotWatcher() {
    }

    /** 开关打开后调用；重复调用不会注册第二个观察者 */
    public static void start(Context context) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        clearLegacyNotification(app);
        final Prefs prefs = new Prefs(app);
        final long savedCursor = prefs.getScreenshotLastMaxId();
        synchronized (LOCK) {
            if (!prefs.isScreenshotEnabled()) {
                return;
            }
            if (observer != null) {
                return;
            }
            observerThread = new HandlerThread("screenshot-observer");
            observerThread.start();
            observerHandler = new Handler(observerThread.getLooper());
            worker = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "screenshot-ocr");
                // 截图是用户刚拍完就等结果的短任务，用普通优先级；
                // 降成 BACKGROUND 会在后台任务多时被明显拖慢。
                t.setPriority(Thread.NORM_PRIORITY);
                return t;
            });
            observer = new ContentObserver(observerHandler) {
                @Override
                public void onChange(boolean selfChange) {
                    onChange(selfChange, null);
                }

                @Override
                public void onChange(boolean selfChange, Uri uri) {
                    final ExecutorService current = worker;
                    if (current != null) {
                        try {
                            current.execute(() -> scanNew(app));
                        } catch (RejectedExecutionException ignored) {
                            // 开关刚关闭，观察者正在注销
                        }
                    }
                }
            };
            try {
                app.getContentResolver().registerContentObserver(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, observer);
            } catch (RuntimeException e) {
                Log.w(TAG, "注册截图监听失败", e);
                stop(app);
                return;
            }
            lastMaxId = savedCursor;
            worker.execute(() -> resumeOrInit(app, savedCursor));
        }
    }

    /** 开关关闭、服务销毁时调用 */
    public static void stop(Context context) {
        Context app = context == null ? null : context.getApplicationContext();
        synchronized (LOCK) {
            if (observer != null && app != null) {
                try {
                    app.getContentResolver().unregisterContentObserver(observer);
                } catch (Exception ignored) {
                    // 注册可能已经失效，不影响退出
                }
            }
            observer = null;
            if (observerThread != null) {
                observerThread.quitSafely();
                observerThread = null;
                observerHandler = null;
            }
            if (worker != null) {
                worker.shutdownNow();
                worker = null;
            }
            lastMaxId = -1L;
        }
    }

    /** 开关状态变化或通知监听重连时同步一次 */
    public static void sync(Context context) {
        if (context == null) {
            return;
        }
        if (new Prefs(context).isScreenshotEnabled()) {
            start(context);
        } else {
            stop(context);
        }
    }

    // ==================== 相册扫描 ====================

    /** 旧版前台服务留下的常驻通知与渠道：升级后主动清掉，避免用户还看到「截图记账已开启」 */
    private static void clearLegacyNotification(Context ctx) {
        if (legacyNotificationCleared) {
            return;
        }
        legacyNotificationCleared = true;
        try {
            NotificationManager manager = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager == null) {
                return;
            }
            manager.cancel(2001);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.deleteNotificationChannel("screenshot_watch");
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "清理旧版截图通知失败", e);
        }
    }

    private static void resumeOrInit(Context ctx, long savedCursor) {
        long currentMax = queryMaxId(ctx);
        // 相册重建/清空后 ID 可能变小，这时旧游标不可信，重新补扫最近一小时。
        if (savedCursor < 0 || (currentMax > 0 && currentMax < savedCursor)) {
            synchronized (LOCK) {
                lastMaxId = -1L;
            }
            initAndScanRecent(ctx);
            return;
        }
        synchronized (LOCK) {
            lastMaxId = savedCursor;
        }
        scanNew(ctx);
    }

    private static void initAndScanRecent(Context ctx) {
        long cutoff = System.currentTimeMillis() - RECENT_WINDOW_MS;
        scanSinceDate(ctx, cutoff);
        // 不要在这里直接把游标跳到「当前最大 ID」：如果分页上限先到了，
        // 中间还没扫的截图会被永久跳过。游标只跟随实际扫过的行。
        persistCursor(ctx);
    }

    private static void scanNew(Context ctx) {
        long after;
        synchronized (LOCK) {
            after = lastMaxId;
        }
        if (after < 0) {
            initAndScanRecent(ctx);
            return;
        }
        scanAfterId(ctx, after);
    }

    private static void scanSinceDate(Context ctx, long cutoffMillis) {
        String[] projection = projection();
        long cursor = 0L;
        // 分页扫：一次涌入的图片可能超过 MAX_BATCH，只查一页会把游标越过未扫描的行
        for (int page = 0; page < MAX_PAGES; page++) {
            String selection = MediaStore.Images.Media.DATE_ADDED + ">=? AND "
                    + MediaStore.Images.Media._ID + ">?";
            String[] args = {String.valueOf(cutoffMillis / 1000L), String.valueOf(cursor)};
            int rows = queryAndProcess(ctx, projection, selection, args,
                    MediaStore.Images.Media._ID + " ASC", MAX_BATCH);
            synchronized (LOCK) {
                cursor = Math.max(cursor, lastMaxId);
            }
            persistCursor(ctx);
            if (rows < MAX_BATCH) {
                return;
            }
        }
    }

    private static void scanAfterId(Context ctx, long afterId) {
        String[] projection = projection();
        long cursor = afterId;
        long cutoff = System.currentTimeMillis() - RECENT_WINDOW_MS;
        for (int page = 0; page < MAX_PAGES; page++) {
            // 服务停了很久再打开时，只补最近一小时，避免把几个月的截图全部 OCR。
            String selection = MediaStore.Images.Media._ID + ">? AND "
                    + MediaStore.Images.Media.DATE_ADDED + ">=?";
            String[] args = {String.valueOf(cursor), String.valueOf(cutoff / 1000L)};
            int rows = queryAndProcess(ctx, projection, selection, args,
                    MediaStore.Images.Media._ID + " ASC", MAX_BATCH);
            synchronized (LOCK) {
                cursor = Math.max(cursor, lastMaxId);
            }
            persistCursor(ctx);
            if (rows < MAX_BATCH) {
                return;
            }
        }
    }

    private static int queryAndProcess(Context ctx, String[] projection, String selection,
                                       String[] args, String order, int limit) {
        ContentResolver resolver = ctx.getContentResolver();
        int seen = 0;
        try (Cursor c = resolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection, selection, args, order)) {
            if (c == null) {
                return 0;
            }
            int idCol = c.getColumnIndex(MediaStore.Images.Media._ID);
            int nameCol = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME);
            int relCol = c.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH);
            int dataCol = c.getColumnIndex(MediaStore.Images.Media.DATA);
            int addedCol = c.getColumnIndex(MediaStore.Images.Media.DATE_ADDED);
            int takenCol = c.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN);
            while (c.moveToNext() && seen < limit) {
                seen++;
                long id = c.getLong(idCol);
                synchronized (LOCK) {
                    lastMaxId = Math.max(lastMaxId, id);
                }
                String name = nameCol >= 0 ? c.getString(nameCol) : null;
                String path = relCol >= 0 ? c.getString(relCol) : null;
                if (path == null && dataCol >= 0) {
                    path = c.getString(dataCol);
                }
                if (!isScreenshot(name, path)) {
                    continue;
                }
                long taken = takenCol >= 0 ? c.getLong(takenCol) : 0L;
                long added = addedCol >= 0 ? c.getLong(addedCol) * 1000L : 0L;
                long capturedAt = taken > 0 ? taken : (added > 0 ? added : System.currentTimeMillis());
                Uri uri = Uri.withAppendedPath(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, String.valueOf(id));
                process(ctx, uri, capturedAt);
            }
        } catch (SecurityException e) {
            Log.w(TAG, "没有相册权限，停止截图监听", e);
            stop(ctx);
        } catch (Exception e) {
            Log.w(TAG, "查询截图失败", e);
        }
        return seen;
    }

    private static long queryMaxId(Context ctx) {
        try (Cursor c = ctx.getContentResolver().query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Images.Media._ID},
                null, null, MediaStore.Images.Media._ID + " DESC")) {
            return c != null && c.moveToFirst() ? c.getLong(0) : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static void persistCursor(Context ctx) {
        long cursor;
        synchronized (LOCK) {
            cursor = lastMaxId;
        }
        if (cursor >= 0) {
            new Prefs(ctx).setScreenshotLastMaxId(cursor);
        }
    }

    /** 不同 ROM 的截图目录/文件名不一样，按常见特征过滤，避免识别聊天截图 */
    private static boolean isScreenshot(String name, String path) {
        String value = ((name == null ? "" : name) + " " + (path == null ? "" : path))
                .toLowerCase(Locale.ROOT);
        return value.contains("screenshot") || value.contains("screencap")
                || value.contains("截屏") || value.contains("截图") || value.contains("屏幕截图");
    }

    private static String[] projection() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return new String[]{
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.RELATIVE_PATH,
                    MediaStore.Images.Media.DATE_ADDED,
                    MediaStore.Images.Media.DATE_TAKEN
            };
        }
        return new String[]{
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATA,
                MediaStore.Images.Media.DATE_ADDED,
                MediaStore.Images.Media.DATE_TAKEN
        };
    }

    private static void process(Context ctx, Uri uri, long capturedAt) {
        try {
            ScreenshotRouter.Result result = ScreenshotProcessor.processBlocking(ctx, uri, capturedAt);
            notifyResult(ctx, result);
        } catch (Exception e) {
            Log.w(TAG, "处理截图失败", e);
        }
    }

    private static void notifyResult(Context ctx, ScreenshotRouter.Result result) {
        if (result == null || !result.shouldNotify() || result.txn == null) {
            return;
        }
        // 和通知账单复用的那一笔不再提醒：用户已经收到过通知侧的结果
        if (result.reason != null && result.reason.contains("复用")) {
            return;
        }
        String amount = MoneyUtil.format(result.txn.amountFen);
        String merchant = result.txn.merchant == null
                ? (result.reason == null ? "" : result.reason)
                : result.txn.merchant;
        if (result.state == DbHelper.NE_STATE_POSTED) {
            PayNotificationService.showNotification(ctx,
                    ctx.getString(R.string.screenshot_posted_title, amount),
                    ctx.getString(R.string.screenshot_posted_text, merchant),
                    R.drawable.ic_row_notify, false);
        } else if (result.state == DbHelper.NE_STATE_PENDING) {
            PayNotificationService.showNotification(ctx,
                    ctx.getString(R.string.screenshot_pending_title, amount),
                    ctx.getString(R.string.screenshot_pending_text, merchant),
                    R.drawable.ic_row_notify, true);
        }
    }
}
