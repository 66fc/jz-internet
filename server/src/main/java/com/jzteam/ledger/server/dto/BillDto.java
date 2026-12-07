package com.jzteam.ledger.server.dto;

public class BillDto {

    public String uuid;
    public int type;
    public String category;
    public long amount;
    public String date;
    public String note;
    public String extId;
    public long createdAt;
    public long updatedAt;
    public boolean deleted;

    // 同步协议 v2：自动记账与对账字段。
    // 老客户端不会传这些字段，服务端按 protocolVersion 决定是否覆盖已有行。
    public int source;
    public int kind;
    public String merchant;
    public long txnTime;
    public int status = 1;
    public int recon;
    public String refundOf;
    public long refundedSum;
}
