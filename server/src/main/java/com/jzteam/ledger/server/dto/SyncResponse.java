package com.jzteam.ledger.server.dto;

import java.util.ArrayList;
import java.util.List;

/** 同步响应：serverTime 客户端下次要作为 since 回传 */
public class SyncResponse {

    /** 服务端当前协议版本；老服务端不会返回，客户端按 1 处理 */
    public int protocolVersion = 2;

    public long serverTime;

    public List<BillDto> bills = new ArrayList<>();
    /** 服务端拒绝旧版本时返回当前权威版本，客户端必须应用该版本解决冲突。 */
    public List<BillDto> conflicts = new ArrayList<>();
    /** 仅包含服务端实际接受的账单 UUID；客户端只能据此清除 dirty。 */
    public List<String> acceptedBillUuids = new ArrayList<>();
    /** 新客户端的逐条状态；老客户端会忽略 */
    public List<BillSyncStatus> results = new ArrayList<>();
    public List<CategoryDto> categories = new ArrayList<>();
    public List<BudgetDto> budgets = new ArrayList<>();
    public List<SettingDto> settings = new ArrayList<>();

    // ---- v2.1 游戏化 ----
    public List<StreakDayDto> streakDays = new ArrayList<>();
    public List<BadgeDto> badges = new ArrayList<>();
    public List<ChallengeDto> challenges = new ArrayList<>();
}
