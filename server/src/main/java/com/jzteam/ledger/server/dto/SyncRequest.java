package com.jzteam.ledger.server.dto;

import java.util.ArrayList;
import java.util.List;

/** 同步请求：since 是上次同步拿到的 serverTime，本次带上本地有改动的数据 */
public class SyncRequest {

    public long since;

    public List<BillDto> bills = new ArrayList<>();
    public List<CategoryDto> categories = new ArrayList<>();
    public List<BudgetDto> budgets = new ArrayList<>();
    public List<SettingDto> settings = new ArrayList<>();
}
