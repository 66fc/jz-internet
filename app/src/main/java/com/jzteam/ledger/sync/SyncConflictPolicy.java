package com.jzteam.ledger.sync;

/**
 * 同步落库的冲突判定。
 *
 * <p>关键点：服务端返回的冲突版本只能覆盖“本次同步开始前”的本地版本。
 * 如果用户在同步请求飞行期间又改了同一笔账单，本地 updatedAt 会晚于
 * beforeSync，这时必须保留本地 dirty 行，下次同步再推，否则会丢改动。
 */
public final class SyncConflictPolicy {

    private SyncConflictPolicy() {
    }

    public static boolean shouldApplyRemote(boolean localDirty, long localUpdatedAt,
                                            long remoteUpdatedAt, boolean authoritativeConflict,
                                            long beforeSync) {
        if (authoritativeConflict) {
            // 用严格小于：恰好等于同步开始时刻的修改也保留，宁可多推一次也不丢。
            return localUpdatedAt < beforeSync;
        }
        return !localDirty && remoteUpdatedAt > localUpdatedAt;
    }

    public static boolean shouldApplyRemoteDelete(boolean localDirty, long localUpdatedAt,
                                                  long remoteUpdatedAt, boolean authoritativeConflict,
                                                  long beforeSync) {
        if (authoritativeConflict) {
            return localUpdatedAt < beforeSync;
        }
        // 保留原行为：本地没有未推改动，或服务端墓碑不比本地旧，就删除。
        return !localDirty || remoteUpdatedAt >= localUpdatedAt;
    }
}
