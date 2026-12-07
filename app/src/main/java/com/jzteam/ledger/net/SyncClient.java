package com.jzteam.ledger.net;

import android.util.Log;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 云同步客户端：只用 HttpURLConnection + org.json，与 FxRateFetcher 同一套技术栈。
 *
 * <p>服务端契约（server 分支的 SyncController）：
 * <ul>
 *   <li>POST /api/auth/register  {username,password} → {userId,token,expiresAt}</li>
 *   <li>POST /api/auth/login     {username,password} → {userId,token,expiresAt}</li>
 *   <li>POST /api/sync  头 Authorization: Bearer &lt;token&gt;
 *       请求 {since,bills:[...]} → 响应 {serverTime,bills:[...]}</li>
 * </ul>
 *
 * <p>本类只做网络与 JSON，不碰 UI、不碰 SharedPreferences。所有方法都是同步阻塞的，
 * 调用方必须在子线程执行；成功后再切回主线程刷 UI。
 */
public final class SyncClient {

    private static final String TAG = "SyncClient";
    private static final int TIMEOUT_MS = 10000;
    /** 响应体上限 8MB，防止异常大的响应把内存吃光 */
    private static final int MAX_BODY_CHARS = 8 << 20;

    private final String baseUrl;

    public SyncClient(String baseUrl) {
        this.baseUrl = trimTrailingSlash(baseUrl);
    }

    private static String trimTrailingSlash(String s) {
        if (s == null) {
            return "";
        }
        String t = s.trim();
        return t.endsWith("/") ? t.substring(0, t.length() - 1) : t;
    }

    public static class LoginResult {
        public String token;
        public String username;
        public long expiresAt;
    }

    /** 同步结果：推上去多少、拉回来多少、新的 since、以及拉回的账单实体 */
    public static class SyncResult {
        public int pushed;
        public int pulled;
        /** 本次推上去的删除条数 */
        public int deleted;
        public long serverTime;
        public List<Bill> remoteBills = new ArrayList<>();
        /** 本次实际推上去的 UUID，调用方据此精确清脏标 */
        public List<String> pushedUuids = new ArrayList<>();
        /** 服务端拒绝旧版本时返回的 UUID；这些版本由服务端胜出并强制应用。 */
        public List<String> conflictUuids = new ArrayList<>();
        /** 本次被服务端实际接受的墓碑 UUID，推成功后清掉 */
        public List<String> tombstoneUuids = new ArrayList<>();
    }

    /** 网络异常 / 服务端返回错误，统一带一条能给用户看的消息 */
    public static class SyncException extends Exception {
        /** HTTP 状态码；-1 表示网络层失败（连不上 / 超时） */
        public final int status;

        public SyncException(String message) {
            this(message, -1, null);
        }

        public SyncException(String message, Throwable cause) {
            this(message, -1, cause);
        }

        public SyncException(String message, int status) {
            super(message);
            this.status = status;
        }

        public SyncException(String message, int status, Throwable cause) {
            super(message, cause);
            this.status = status;
        }

        /** 令牌失效，需要重新登录 */
        public boolean isUnauthorized() {
            return status == 401;
        }

        /** 连不上服务器（没网 / 地址错 / 服务挂了） */
        public boolean isNetworkError() {
            return status == -1;
        }
    }

    public LoginResult register(String username, String password) throws SyncException {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username);
            body.put("password", password);
        } catch (Exception e) {
            throw new SyncException("参数错误", e);
        }
        return parseLoginResult(request("/api/auth/register", body.toString(), null));
    }

    public LoginResult login(String username, String password) throws SyncException {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username);
            body.put("password", password);
        } catch (Exception e) {
            throw new SyncException("参数错误", e);
        }
        return parseLoginResult(request("/api/auth/login", body.toString(), null));
    }

    /**
     * 前台心跳：只让服务端记录当前出口 IP 和活跃时间，不传业务数据。
     * 管理后台按 90 秒窗口判断在线；调用方应在 App 前台时每 60 秒调一次。
     */
    public void presence(String token) throws SyncException {
        request("/api/presence", "{}", token);
    }

    private LoginResult parseLoginResult(String json) throws SyncException {
        try {
            JSONObject o = new JSONObject(json);
            LoginResult r = new LoginResult();
            r.token = o.optString("token", "");
            r.username = o.optString("username", "");
            r.expiresAt = o.optLong("expiresAt", 0);
            if (r.token.isEmpty()) {
                throw new SyncException("服务端没有返回登录令牌");
            }
            return r;
        } catch (SyncException e) {
            throw e;
        } catch (Exception e) {
            throw new SyncException("登录响应解析失败", e);
        }
    }

    /**
     * 一次请求完成推 + 拉：先把本地脏账单推上去，再把 since 之后的变化拉回来。
     *
     * @param token  登录令牌
     * @param since  上次同步的 serverTime，首次传 0
     * @param dao    用来读脏数据；拉取结果由调用方落库（本类不写库，便于事务控制）
     */
    public SyncResult sync(String token, long since, BillDao dao) throws SyncException {
        // 首次同步（since=0）全量推：老库的账单是 DB v6 迁移前建的，dirty 默认 0，
        // 若只推脏数据会导致历史账单永远上不了云。之后的增量才按 dirty 推。
        List<Bill> dirty = since == 0 ? dao.queryAll() : dao.queryDirty();
        List<String> tombstones = dao.queryTombstones();
        JSONArray bills = new JSONArray();
        try {
            for (Bill b : dirty) {
                JSONObject o = new JSONObject();
                o.put("uuid", b.syncUuid);
                o.put("type", b.type);
                o.put("category", b.category == null ? "" : b.category);
                o.put("amount", b.amount);
                o.put("date", b.date);
                o.put("note", b.note == null ? JSONObject.NULL : b.note);
                o.put("extId", b.extId == null ? JSONObject.NULL : b.extId);
                o.put("createdAt", b.createdAt);
                o.put("updatedAt", b.updatedAt);
                o.put("deleted", false);
                bills.put(o);
            }
            // 删除墓碑：作为 deleted=true 的行推上去，服务端会打墓碑而不是物理删除，
            // 这样别的设备不会再把删掉的账单推回来
            long now = System.currentTimeMillis();
            for (String uuid : tombstones) {
                JSONObject o = new JSONObject();
                o.put("uuid", uuid);
                o.put("type", 0);
                o.put("category", "");
                o.put("amount", 0);
                o.put("date", "1970-01-01");
                o.put("note", JSONObject.NULL);
                o.put("extId", JSONObject.NULL);
                o.put("createdAt", now);
                o.put("updatedAt", now);
                o.put("deleted", true);
                bills.put(o);
            }
            JSONObject req = new JSONObject();
            req.put("since", since);
            req.put("bills", bills);
            req.put("categories", new JSONArray());
            req.put("budgets", new JSONArray());
            req.put("settings", new JSONArray());

            String resp = request("/api/sync", req.toString(), token);
            JSONObject o = new JSONObject(resp);
            SyncResult result = new SyncResult();
            result.serverTime = o.optLong("serverTime", System.currentTimeMillis());
            JSONArray accepted = o.optJSONArray("acceptedBillUuids");
            java.util.Set<String> acceptedSet = new java.util.HashSet<>();
            if (accepted != null) {
                for (int i = 0; i < accepted.length(); i++) {
                    String uuid = accepted.optString(i, "");
                    if (!uuid.isEmpty()) acceptedSet.add(uuid);
                }
            }
            for (Bill b : dirty) {
                if (acceptedSet.contains(b.syncUuid)) result.pushedUuids.add(b.syncUuid);
            }
            for (String uuid : tombstones) {
                if (acceptedSet.contains(uuid)) result.tombstoneUuids.add(uuid);
            }
            result.pushed = result.pushedUuids.size();
            result.deleted = result.tombstoneUuids.size();
            result.remoteBills = parseBills(o.optJSONArray("bills"));
            JSONArray conflicts = o.optJSONArray("conflicts");
            List<Bill> conflictBills = parseBills(conflicts);
            for (Bill b : conflictBills) {
                result.conflictUuids.add(b.syncUuid);
                // 若被拒绝的是本地删除墓碑，冲突已由服务端版本解决，也必须清掉本地墓碑，
                // 否则下次同步会无限重复提交同一条旧删除记录。
                if (tombstones.contains(b.syncUuid)
                        && !result.tombstoneUuids.contains(b.syncUuid)) {
                    result.tombstoneUuids.add(b.syncUuid);
                }
                result.remoteBills.add(b);
            }
            result.pulled = result.remoteBills.size();
            return result;
        } catch (SyncException e) {
            throw e;
        } catch (Exception e) {
            throw new SyncException("同步数据解析失败", e);
        }
    }

    /** JSON 数组 → 账单实体，交给 BillDao.applyRemote 落库 */
    private static List<Bill> parseBills(JSONArray arr) {
        List<Bill> list = new ArrayList<>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject item = arr.getJSONObject(i);
                Bill b = new Bill();
                b.syncUuid = item.optString("uuid", "");
                if (b.syncUuid.isEmpty()) {
                    continue;
                }
                b.type = item.optInt("type", Bill.TYPE_EXPENSE);
                b.category = item.optString("category", "");
                b.amount = item.optLong("amount", 0);
                b.date = item.optString("date", "");
                b.note = item.optString("note", "");
                String ext = item.optString("extId", "");
                // 服务端 null 经 JSON 传输后可能变成字符串 "null"，
                // 不能当真值写入，否则 ext_id 唯一索引会把多条手记账单判为重复
                b.extId = (ext.isEmpty() || "null".equalsIgnoreCase(ext)) ? null : ext;
                b.createdAt = item.optLong("createdAt", 0);
                b.updatedAt = item.optLong("updatedAt", 0);
                b.remoteDeleted = item.optBoolean("deleted", false);
                list.add(b);
            } catch (Exception ignored) {
                // 单条坏数据不拖垮整批
            }
        }
        return list;
    }

    /** 底层 HTTP：POST JSON，返回响应体字符串。异常统一转成 SyncException */
    private String request(String path, String body, String token) throws SyncException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(baseUrl + path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Accept", "application/json");
            if (token != null && !token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }

            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(bytes.length);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(bytes);
                os.flush();
            } finally {
                os.close();
            }

            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String response = readStream(is);
            if (code < 200 || code >= 300) {
                Log.w(TAG, "HTTP " + code + " " + path + " -> " + response);
                if (code == 401) {
                    throw new SyncException("登录已过期，请重新登录", 401);
                }
                throw new SyncException(readableError(response, code), code);
            }
            return response;
        } catch (SyncException e) {
            throw e;
        } catch (IOException e) {
            Log.e(TAG, "request failed: " + path, e);
            throw new SyncException("连不上服务器，检查网络", -1, e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readStream(InputStream is) throws IOException {
        if (is == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                if (sb.length() > MAX_BODY_CHARS) {
                    throw new IOException("响应体过大");
                }
                sb.append(line);
            }
        } finally {
            reader.close();
        }
        return sb.toString();
    }

    /** 服务端错误体是 {"error":"...","message":"..."}，取 message 给用户看 */
    private static String readableError(String json, int code) {
        try {
            JSONObject o = new JSONObject(json);
            String msg = o.optString("message", "");
            if (!msg.isEmpty()) {
                return msg;
            }
            String err = o.optString("error", "");
            if (!err.isEmpty()) {
                return err;
            }
        } catch (Exception ignored) {
        }
        return "服务器返回错误（" + code + "）";
    }
}
