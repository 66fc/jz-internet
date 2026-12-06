package com.jzteam.ledger.update;

/**
 * 服务端 {@code /app/latest.json} 的映射。
 * 只保留客户端判断更新和下载安装需要的字段，避免把整份 JSON 传来传去。
 */
public final class UpdateInfo {

    public final int versionCode;
    public final String versionName;
    public final String apkUrl;
    public final String sha256;
    public final long size;
    public final String changelog;
    public final boolean force;
    public final int minSupportedVersionCode;

    public UpdateInfo(int versionCode, String versionName, String apkUrl, String sha256,
                      long size, String changelog, boolean force, int minSupportedVersionCode) {
        this.versionCode = versionCode;
        this.versionName = versionName;
        this.apkUrl = apkUrl;
        this.sha256 = sha256;
        this.size = size;
        this.changelog = changelog;
        this.force = force;
        this.minSupportedVersionCode = minSupportedVersionCode;
    }
}
