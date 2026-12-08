package com.jzteam.ledger.util;

/**
 * 本地账本访问策略：一台设备只允许首次绑定它的云账号打开同一份账本。
 *
 * <p>Phase 2 起本地已经按用户名分库，B 登录会打开自己的库；这个策略仍然保留，
 * 作为旧库/异常路径的最后一道兜底，防止旧单库被错误账号打开。
 * 离线登录没有 cloud uid：只有首次绑定账号的用户名可以继续打开，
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
