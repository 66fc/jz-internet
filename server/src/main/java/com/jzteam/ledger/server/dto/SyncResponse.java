package com.jzteam.ledger.server.dto;

import java.util.ArrayList;
import java.util.List;

/** 同步响应：serverTime 客户端下次要作为 since 回传 */
public class SyncResponse {

    public long serverTime;

    public List<BillDto> bills = new ArrayList<>();
    public List<CategoryDto> categories = new ArrayList<>();
    public List<BudgetDto> budgets = new ArrayList<>();
    public List<SettingDto> settings = new ArrayList<>();
}
