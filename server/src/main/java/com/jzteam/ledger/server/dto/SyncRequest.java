package com.jzteam.ledger.server.dto;

import java.util.ArrayList;
import java.util.List;

/** 同步请求：since 是上次同步拿到的 serverTime，本次带上本地有改动的数据 */
public class SyncRequest {

    /** 2 = 支持自动记账字段与逐条状态；缺省按 1（老客户端）处理 */
    public int protocolVersion = 1;

    public long since;

    public List<BillDto> bills = new ArrayList<>();
    public List<CategoryDto> categories = new ArrayList<>();
    public List<BudgetDto> budgets = new ArrayList<>();
    public List<SettingDto> settings = new ArrayList<>();
}
