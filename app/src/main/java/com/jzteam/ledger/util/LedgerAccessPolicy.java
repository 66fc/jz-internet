package com.jzteam.ledger.util;

/**
 * 本地账本访问策略：一台设备只允许首次绑定它的云账号打开同一份账本。
 *
 * <p>这里故意不处理“按账号分库”，而是把跨账号访问直接挡在界面之外。
 * 现有本地库是单账本结构，若只拦同步，B 登录后仍能看到并修改 A 的账单，
 * 所以必须在进入主界面前就做判断。
 *
 * <p>离线登录没有 cloud uid：只有首次绑定账号的用户名可以继续打开，
 * 避免断网后把机主锁死在登录页。
 */
public final class LedgerAccessPolicy {

    private LedgerAccessPolicy() {
    }

    public static boolean canAccess(long ownerUid, String ownerName,
                                    long currentUid, String currentUsername) {
        if (ownerUid <= 0L) {
            return true; // 还没有绑定过云账号，允许本地使用
        }
        if (currentUid == ownerUid) {
            return true;
        }
        return currentUid <= 0L
                && ownerName != null && !ownerName.isEmpty()
                && currentUsername != null
                && ownerName.equalsIgnoreCase(currentUsername.trim());
    }
}
