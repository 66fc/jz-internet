package com.jzteam.ledger.service;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkRequest;
import android.util.Log;

import com.jzteam.ledger.net.AuthClient;
import com.jzteam.ledger.net.SyncClient;
import com.jzteam.ledger.util.Prefs;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 前台心跳：让管理后台能看到用户最近一次活跃的出口 IP。
 *
 * <p>只在 App 有 Activity 可见时运行，每 60 秒调一次 {@code POST /api/presence}。
 * 服务端按 90 秒窗口判断在线——比心跳多 30 秒，避免网络抖动导致状态闪烁。
 * App 退到后台/被杀掉后心跳自然停止，服务端会把状态改成离线。
 */
public final class PresenceReporter {

    private static final String TAG = "PresenceReporter";
    private static final long INTERVAL_SECONDS = 60L;

    private static Context appContext;
    private static ScheduledExecutorService executor;
    private static ScheduledFuture<?> future;
    private static ConnectivityManager.NetworkCallback networkCallback;

    private PresenceReporter() {
    }

    public static synchronized void start(Context context) {
        if (context == null) {
            return;
        }
        appContext = context.getApplicationContext();
        Prefs prefs = new Prefs(appContext);
        if (!prefs.hasValidCloudToken()) {
            stop();
            return;
        }

        ensureExecutor();
        if (future == null || future.isCancelled() || future.isDone()) {
            future = executor.scheduleWithFixedDelay(
                    () -> send(appContext), 0L, INTERVAL_SECONDS, TimeUnit.SECONDS);
        }
        registerNetworkCallback();
    }

    public static synchronized void stop() {
        if (future != null) {
            future.cancel(false);
            future = null;
        }
        if (executor != null) {
            executor.shutdown();
            executor = null;
        }
        unregisterNetworkCallback();
        appContext = null;
    }

    /** 回到前台或切换网络时立即补报一次，不必等下一个 60 秒 */
    public static void reportNow(Context context) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext();
        if (!new Prefs(app).hasValidCloudToken()) {
            return;
        }
        ScheduledExecutorService current;
        synchronized (PresenceReporter.class) {
            appContext = app;
            ensureExecutor();
            current = executor;
        }
        try {
            current.execute(() -> send(app));
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // App 恰好退到后台把线程池关了，这一次补报丢掉即可
        }
    }

    private static void ensureExecutor() {
        if (executor == null || executor.isShutdown()) {
            executor = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "presence-heartbeat");
                t.setDaemon(true);
                return t;
            });
        }
    }

    private static void registerNetworkCallback() {
        if (networkCallback != null || appContext == null) {
            return;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return;
            }
            NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    // 从 Wi-Fi 切到流量、或移动网络换出口时，尽快把新 IP 带上去
                    reportNow(appContext);
                }
            };
            cm.registerNetworkCallback(request, networkCallback);
        } catch (RuntimeException e) {
            Log.w(TAG, "注册网络变化监听失败", e);
            networkCallback = null;
        }
    }

    private static void unregisterNetworkCallback() {
        if (networkCallback == null || appContext == null) {
            networkCallback = null;
            return;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                cm.unregisterNetworkCallback(networkCallback);
            }
        } catch (RuntimeException ignored) {
            // 服务已经销毁时系统可能先一步解绑，忽略即可
        } finally {
            networkCallback = null;
        }
    }

    private static void send(Context context) {
        Prefs prefs = new Prefs(context);
        if (!prefs.hasValidCloudToken()) {
            stop();
            return;
        }
        String token = prefs.getCloudToken();
        try {
            new SyncClient(AuthClient.DEFAULT_BASE_URL).presence(token);
        } catch (SyncClient.SyncException e) {
            if (e.isUnauthorized()) {
                // 令牌失效就停止，等用户重新登录后再恢复；不要把本地令牌删掉，
                // 同步模块会按自己的逻辑提示用户登录。
                stop();
            } else {
                Log.d(TAG, "心跳失败: " + e.getMessage());
            }
        }
    }
}
