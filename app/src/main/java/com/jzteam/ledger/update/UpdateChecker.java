package com.jzteam.ledger.update;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 拉取服务端 latest.json 并转成 {@link UpdateInfo}。
 * 只用 HttpURLConnection + org.json，和项目里的 AuthClient / SyncClient 保持同一套技术栈。
 */
public final class UpdateChecker {

    /** 版本信息地址：发版时只改这个 JSON，不需要重打服务端 jar。 */
    public static final String ENDPOINT = "https://ledger.leoplod.fun/app/latest.json";

    public interface Callback {
        void onResult(UpdateInfo info);

        void onError(String message);
    }

    private UpdateChecker() {
    }

    public static void checkAsync(Callback callback) {
        new Thread(() -> {
            try {
                callback.onResult(fetch());
            } catch (Exception e) {
                callback.onError(messageOf(e));
            }
        }, "update-check").start();
    }

    /** 同步拉取，调用方自己保证不在主线程。 */
    public static UpdateInfo fetch() throws IOException, JSONException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(ENDPOINT + "?t=" + System.currentTimeMillis());
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setInstanceFollowRedirects(true);

            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            String body = readAll(conn.getInputStream());
            return parse(new JSONObject(body));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    static UpdateInfo parse(JSONObject json) throws JSONException {
        int versionCode = json.optInt("versionCode", 0);
        if (versionCode <= 0) {
            throw new JSONException("versionCode 无效");
        }

        String versionName = json.optString("versionName", "").trim();
        if (versionName.isEmpty()) {
            versionName = "新版本";
        }

        String apkUrl = json.optString("apkUrl", "").trim();
        if (!apkUrl.startsWith("https://")) {
            throw new JSONException("apkUrl 必须是 https");
        }

        String sha256 = json.optString("sha256", "").trim().toLowerCase(Locale.ROOT);
        if (!sha256.matches("[0-9a-f]{64}")) {
            throw new JSONException("sha256 无效");
        }

        long size = json.optLong("size", 0L);
        String changelog = readChangelog(json.opt("changelog"));
        boolean force = json.optBoolean("force", false);
        int minSupported = json.optInt("minSupportedVersionCode", 0);

        return new UpdateInfo(versionCode, versionName, apkUrl, sha256, size,
                changelog, force, minSupported);
    }

    private static String readChangelog(Object raw) {
        if (raw == null) {
            return "";
        }
        if (raw instanceof JSONArray) {
            JSONArray array = (JSONArray) raw;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < array.length(); i++) {
                String line = array.optString(i, "").trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append("· ").append(line);
            }
            return sb.toString();
        }
        return String.valueOf(raw).trim();
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream input = in;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** 当前安装包的 versionCode；取不到时返回 0，调用方会当作“比任何版本都旧”。 */
    public static int currentVersionCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) info.getLongVersionCode();
            }
            return info.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    private static String messageOf(Exception e) {
        String message = e.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return e.getClass().getSimpleName();
        }
        return message;
    }
}
