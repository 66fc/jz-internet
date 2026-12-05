package com.jzteam.ledger.util;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 轻量后台执行器：数据库读写统一走这里，避免在主线程查库。
 * <p>
 * 单线程执行保证顺序（先写后读不会读到旧值），结果再回主线程更新 UI。
 * 页面在使用结果前要自己判断是否还存活（isAdded / isFinishing），避免回调到已销毁的界面。
 */
public final class DbExecutor {

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "db-io");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private DbExecutor() {
    }

    /** 在后台线程执行数据库操作 */
    public static void io(Runnable task) {
        IO.execute(task);
    }

    /** 回到主线程更新 UI */
    public static void main(Runnable task) {
        MAIN.post(task);
    }
}
