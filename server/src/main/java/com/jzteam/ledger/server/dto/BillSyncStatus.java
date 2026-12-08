package com.jzteam.ledger.server.dto;

/**
 * 同步协议 v2 的单条处理结果。
 *
 * <p>老客户端只认识 acceptedBillUuids/conflicts；新客户端优先读 results，
 * 这样被拒绝、格式非法、冲突三种情况都有明确状态，不会再把“没接受”当成“丢了”。</p>
 */
public class BillSyncStatus {

    public static final String ACCEPTED = "ACCEPTED";
    public static final String REJECTED = "REJECTED";
    public static final String CONFLICT = "CONFLICT";
    public static final String INVALID = "INVALID";

    public String uuid;
    public String status;
    /** 给日志/调试用的简短原因，不包含用户隐私 */
    public String message;
    public long serverUpdatedAt;

    public static BillSyncStatus of(String uuid, String status, String message, long serverUpdatedAt) {
        BillSyncStatus s = new BillSyncStatus();
        s.uuid = uuid == null ? "" : uuid;
        s.status = status;
        s.message = message;
        s.serverUpdatedAt = serverUpdatedAt;
        return s;
    }
}
