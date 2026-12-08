package com.jzteam.ledger.server.dto;

public class ChallengeDto {

    public String uuid;
    public String code;
    public String title;
    public long target;
    public long progress;
    /** 0 进行中 1 已完成 2 已放弃 */
    public int status;
    public long createdAt;
    public long updatedAt;
    public boolean deleted;
}
