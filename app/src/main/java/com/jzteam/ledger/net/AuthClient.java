package com.jzteam.ledger.net;

import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 云端账号客户端：只做注册 / 登录两个接口，不碰账单。
 *
 * <p>服务端是自建的 Spring Boot（{@code https://ledger.leoplod.fun}）：
 * <ul>
 *   <li>POST /api/auth/register {username,password} → {userId,username,token,expiresAt}</li>
 *   <li>POST /api/auth/login    {username,password} → 同上；username 可传用户名或手机号</li>
 * </ul>
 * 失败是 HTTP 状态码 + {@code {"error":"unauthorized","message":"账号或密码不对"}}。
 *
 * <p>用 HttpURLConnection + org.json，和 {@code FxRateFetcher} 同一套技术栈，不引第三方库。
 * 所有方法都是同步阻塞的，调用方必须在子线程执行，成功后自己切回主线程。
 */
public final class AuthClient {

    private static final String TAG = "AuthClient";

    /**
     * 线上地址走 HTTPS 域名而不是 IP 明文：手机连公共 WiFi 时，
     * 同网段的人抓包就能看到云账号密码。
     */
    public static final String DEFAULT_BASE_URL = "https://ledger.leoplod.fun";

    private static final int TIMEOUT_MS = 10000;
    /** 响应体上限 1MB，账号接口不该返回更大的东西 */
    private static final int MAX_BODY_CHARS = 1 << 20;

    /** 注册 / 登录成功后的账号信息 */
    public static class AuthResult {
        public long userId;
        public String username;
        public String token;
        public long expiresAt;
    }

    /** 业务失败或网络异常。status = 0 表示根本没连上服务器。 */
    public static class AuthException extends Exception {
        public final int status;

        public AuthException(int status, String message) {
            super(message);
            this.status = status;
        }

        public boolean isNetworkError() {
            return status == 0;
        }
    }

    private final String baseUrl;

    public AuthClient(String baseUrl) {
        String b = baseUrl == null ? "" : baseUrl.trim();
        this.baseUrl = b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    public AuthResult register(String username, String password, String deviceId) throws AuthException {
        return post("/api/auth/register", username, password, null, deviceId);
    }

    /**
     * 注册并留下找回手机号。
     *
     * <p>手机号只是「忘记密码时的核对凭据」，服务端加密入库，
     * 任何接口都不会把它返回给客户端。
     */
    public AuthResult register(String username, String password, String phone, String deviceId)
            throws AuthException {
        return post("/api/auth/register", username, password, phone, deviceId);
    }

    public AuthResult login(String username, String password, String deviceId) throws AuthException {
        return post("/api/auth/login", username, password, null, deviceId);
    }

    /** 未登录找回：用户名 + 注册手机号 + 新密码。失败统一是「用户名或手机号不对」 */
    public void resetByPhone(String username, String phone, String newPassword) throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username);
            body.put("phone", phone);
            body.put("newPassword", newPassword);
        } catch (Exception e) {
            throw new AuthException(0, "请求参数有误");
        }
        request("POST", "/api/auth/reset-by-phone", body.toString(), null);
    }

    /** 已登录但忘了旧密码：手机号 + 新密码，用户名从令牌取 */
    public void resetWithToken(String token, String phone, String newPassword) throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("phone", phone);
            body.put("newPassword", newPassword);
        } catch (Exception e) {
            throw new AuthException(0, "请求参数有误");
        }
        request("POST", "/api/auth/reset-password", body.toString(), token);
    }

    /** 绑定 / 换绑找回手机号，用登录密码确认本人 */
    public void bindPhone(String token, String phone, String password) throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("phone", phone);
            body.put("password", password);
        } catch (Exception e) {
            throw new AuthException(0, "请求参数有误");
        }
        request("POST", "/api/auth/bind-phone", body.toString(), token);
    }

    /** 只问「有没有绑手机号」，服务端不会回号码本身 */
    public boolean isPhoneBound(String token) throws AuthException {
        String response = request("GET", "/api/auth/me", null, token);
        try {
            return new JSONObject(response).optBoolean("phoneBound", false);
        } catch (Exception e) {
            throw new AuthException(0, "服务端返回格式不对");
        }
    }

    /**
     * 修改密码：必须带旧密码，光有令牌不够。
     *
     * <p>返回的是「当前设备」的新令牌——服务端改密会作废该账号所有设备上的令牌，
     * 调用方拿到结果后要立刻把本地 token 换掉，否则下一次请求就是 401。
     */
    public AuthResult changePassword(String token, String oldPassword, String newPassword)
            throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("oldPassword", oldPassword);
            body.put("newPassword", newPassword);
        } catch (Exception e) {
            throw new AuthException(0, "请求参数有误");
        }
        String response = request("POST", "/api/auth/change-password", body.toString(), token);
        try {
            JSONObject o = new JSONObject(response);
            AuthResult r = new AuthResult();
            r.userId = o.optLong("userId", 0);
            r.username = o.optString("username", "");
            r.token = o.optString("token", "");
            r.expiresAt = o.optLong("expiresAt", 0);
            if (r.token.isEmpty()) {
                throw new AuthException(0, "服务端没有返回新令牌");
            }
            return r;
        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            throw new AuthException(0, "服务端返回格式不对");
        }
    }

    /**
     * 退出登录：让服务端把当前设备的令牌作废。
     *
     * <p>不做也行（本地删掉就登出了），但那样令牌会在服务端留到 30 天后才失效，
     * 设备丢了、卖掉了，令牌被人捞走还能用。调用失败不抛出，退出登录不能被网络卡住。
     */
    public void logout(String token) {
        if (token == null || token.isEmpty()) {
            return;
        }
        JSONObject body = new JSONObject();
        try {
            request("POST", "/api/auth/logout", body.toString(), token);
        } catch (AuthException e) {
            Log.w(TAG, "退出登录上报失败: status=" + e.status);
        }
    }

    private AuthResult post(String path, String username, String password, String phone,
                            String deviceId) throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username);
            body.put("password", password);
            if (phone != null && !phone.isEmpty()) {
                body.put("phone", phone);
            }
            if (deviceId != null && !deviceId.isEmpty()) {
                body.put("deviceId", deviceId);
            }
        } catch (Exception e) {
            throw new AuthException(0, "请求参数有误");
        }
        String response = request("POST", path, body.toString(), null);
        try {
            JSONObject o = new JSONObject(response);
            AuthResult r = new AuthResult();
            r.userId = o.optLong("userId", 0);
            r.username = o.optString("username", username);
            r.token = o.optString("token", "");
            r.expiresAt = o.optLong("expiresAt", 0);
            if (r.token.isEmpty()) {
                throw new AuthException(0, "服务端没有返回登录令牌");
            }
            return r;
        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            throw new AuthException(0, "服务端返回格式不对");
        }
    }

    private String request(String method, String path, String body, String token) throws AuthException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(baseUrl + path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestMethod(method);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }

            if (body != null) {
                conn.setDoOutput(true);
                byte[] data = body.getBytes(StandardCharsets.UTF_8);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(data);
                }
            }

            int status = conn.getResponseCode();
            boolean ok = status >= 200 && status < 300;
            String text = readAll(ok ? conn.getInputStream() : conn.getErrorStream());
            if (ok) {
                return text;
            }
            throw new AuthException(status, messageOf(text, status));
        } catch (AuthException e) {
            throw e;
        } catch (IOException e) {
            Log.w(TAG, "账号接口网络异常: " + e.getClass().getSimpleName());
            throw new AuthException(0, "连不上服务器，请检查网络");
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** 优先用服务端给的中文 message（它比本地文案更具体，比如"密码强度不够：至少 8 位"） */
    private static String messageOf(String text, int status) {
        try {
            JSONObject o = new JSONObject(text);
            String msg = o.optString("message", "");
            if (!msg.isEmpty()) {
                return msg;
            }
        } catch (Exception ignored) {
            // 不是 JSON 就落到下面的兜底文案
        }
        switch (status) {
            case 400:
                return "请求不合法";
            case 401:
                return "账号或密码不对";
            case 409:
                return "用户名已被占用";
            case 429:
                return "尝试太频繁，请一分钟后再试";
            default:
                return "服务端错误（" + status + "）";
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int n;
            while ((n = reader.read(buf)) > 0) {
                sb.append(buf, 0, n);
                if (sb.length() > MAX_BODY_CHARS) {
                    break;
                }
            }
        }
        return sb.toString();
    }
}
