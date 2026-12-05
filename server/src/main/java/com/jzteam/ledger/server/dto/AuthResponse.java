package com.jzteam.ledger.server.dto;

public class AuthResponse {

    public Long userId;
    public String username;
    public String token;
    public long expiresAt;

    public AuthResponse() {
    }

    public AuthResponse(Long userId, String username, String token, long expiresAt) {
        this.userId = userId;
        this.username = username;
        this.token = token;
        this.expiresAt = expiresAt;
    }
}
