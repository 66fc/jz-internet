package com.jzteam.ledger.net;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.jzteam.ledger.util.FxRateStore;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 汇率拉取：只用 HttpURLConnection + org.json，不引第三方库。
 * <p>
 * 完整链路（答辩要能顺下来）：
 * 子线程 new URL → openConnection → set 超时/请求头 → connect → 判断 responseCode
 * → getInputStream 按 UTF-8 读成字符串 → org.json 解析 rates → 换算成「1 外币 = ? CNY」
 * → 写 SharedPreferences 缓存 → Handler 切回主线程回调刷新 UI。
 * <p>
 * 两个必须注意的点：
 * 1）网络请求不能在主线程，否则 NetworkOnMainThreadException；
 * 2）UI 更新不能在子线程，所以回调统一 post 到主线程。
 */
public final class FxRateFetcher {

    private static final String TAG = "FxRateFetcher";

    /** 免费接口，base=CNY：返回 1 CNY 能换多少外币 */
    public static final String ENDPOINT = "https://open.er-api.com/v6/latest/CNY";

    /** 只取常用的几种，接口返回几十种没必要全存 */
    public static final String[] CURRENCIES = {"USD", "HKD", "JPY", "EUR", "GBP"};

    private static final int TIMEOUT_MS = 6000;
    /** 响应体上限，防止异常大的响应把内存吃光 */
    private static final int MAX_BODY_CHARS = 1 << 20;

    /**
     * 拉取用的线程池。
     * <p>
     * 原来每次请求都 {@code new Thread()}：用户切币种、退出重进都会各开一条，
     * 线程数不可控。改用固定 2 条的池——汇率请求本来就是幂等的，
     * 并发两条足够，也不会因为用户狂点把线程堆起来。
     */
    private static final java.util.concurrent.ExecutorService POOL =
            java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "fx-fetch");
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    public interface Callback {
        /**
         * @param ok      true 表示这次是从网络刷新的；false 表示失败（调用方应改用缓存）
         * @param message 给用户看的短句，或失败原因（日志用）
         */
        void onResult(boolean ok, String message);
    }

    private FxRateFetcher() {
    }

    /** 异步拉取；调用方在主线程直接调，内部自己丢线程池 */
    public static void fetchAsync(Context context, Callback callback) {
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        // 离线时先别白等 6 秒超时：没网直接走缓存提示，体验上快得多
        if (!isOnline(app)) {
            main.post(() -> callback.onResult(false, "当前无网络"));
            return;
        }
        POOL.execute(() -> {
            boolean ok;
            String message;
            try {
                Map<String, Double> rates = fetchCnyPerUnit();
                FxRateStore.save(app, rates, System.currentTimeMillis());
                ok = true;
                message = "汇率已更新（" + rates.size() + " 个币种）";
            } catch (Exception e) {
                Log.w(TAG, "拉取汇率失败，改用本地缓存", e);
                ok = false;
                message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final boolean resultOk = ok;
            final String resultMsg = message;
            main.post(() -> callback.onResult(resultOk, resultMsg));
        });
    }

    /** 是否有可用网络；拿不到 ConnectivityManager 时保守地当作有网，让请求自己去失败 */
    private static boolean isOnline(Context context) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return true;
            }
            android.net.NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Exception e) {
            return true;
        }
    }

    /** 子线程执行：发请求 + 解析 + 换算，返回「1 外币 = ? CNY」 */
    static Map<String, Double> fetchCnyPerUnit() throws IOException {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            // 不跟随重定向：万一被 302 到 http 或被劫持，汇率就不可信了
            conn.setInstanceFollowRedirects(false);
            conn.connect();

            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                // 把错误流读掉并关闭，否则连接无法复用、也看不到服务端返回的原因
                try (InputStream es = conn.getErrorStream()) {
                    if (es != null) {
                        readAll(es);
                    }
                } catch (IOException ignored) {
                    // 读错误流失败不影响主流程
                }
                throw new IOException("HTTP " + code);
            }

            String body = readAll(conn.getInputStream());
            JSONObject root = new JSONObject(body);
            String result = root.optString("result", "");
            if (!result.isEmpty() && !"success".equals(result)) {
                throw new IOException("接口返回失败: " + root.optString("error-type"));
            }
            JSONObject table = root.optJSONObject("rates");
            if (table == null) {
                throw new IOException("响应里没有 rates");
            }

            // rates[USD] = 1 CNY 能换多少 USD，取倒数才是「1 USD = ? CNY」
            Map<String, Double> cnyPerUnit = new HashMap<>();
            for (String currency : CURRENCIES) {
                double perCny = table.optDouble(currency, 0d);
                if (perCny > 0 && !Double.isNaN(perCny) && !Double.isInfinite(perCny)) {
                    double value = 1d / perCny;
                    // 过滤溢出/明显不合理的汇率：否则 Math.round(fen * rate) 会溢出成 Long.MAX_VALUE
                    if (isReasonableRate(value)) {
                        cnyPerUnit.put(currency, value);
                    }
                }
            }
            if (cnyPerUnit.isEmpty()) {
                throw new IOException("没有可用币种");
            }
            return cnyPerUnit;
        } catch (org.json.JSONException e) {
            throw new IOException("JSON 解析失败: " + e.getMessage(), e);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readAll(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader =
                     new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (sb.length() + line.length() > MAX_BODY_CHARS) {
                    throw new IOException("响应过大");
                }
                sb.append(line);
            }
        }
        return sb.toString();
    }

    /** 汇率合理性：非 NaN/Inf 且落在 (0, 100 万) 内（minSdk 21 用不了 Double.isFinite） */
    private static boolean isReasonableRate(double rate) {
        return !Double.isNaN(rate) && !Double.isInfinite(rate) && rate > 0 && rate < 1_000_000d;
    }
}
