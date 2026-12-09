package com.jzteam.ledger.net;

import android.content.Context;
import android.util.Log;

import com.jzteam.ledger.util.Prefs;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 天气：Open-Meteo 免密钥接口 + 本地 30 分钟缓存。
 *
 * <p>三条硬规矩（方案里定的）：
 * <ul>
 *   <li>不申请定位，城市由用户在设置页手动选；</li>
 *   <li>结果缓存 30 分钟，不每次进首页都打接口；</li>
 *   <li>没网 / 没选城市 / 请求失败一律降级——调用方按「晴」处理，不报错、不空白。</li>
 * </ul>
 *
 * <p>缓存只存本机（不进云同步）：天气是「此刻的窗外」，另一台设备同步过去没有意义。
 */
public final class WeatherFetcher {

    private static final String TAG = "WeatherFetcher";
    private static final long CACHE_MS = 30 * 60 * 1000L;
    private static final int TIMEOUT_MS = 8000;

    public static class Snapshot {
        public final int wmoCode;
        public final double tempC;
        public final long fetchedAt;

        Snapshot(int wmoCode, double tempC, long fetchedAt) {
            this.wmoCode = wmoCode;
            this.tempC = tempC;
            this.fetchedAt = fetchedAt;
        }

        public boolean isFresh(long now) {
            return now - fetchedAt < CACHE_MS;
        }
    }

    private WeatherFetcher() {
    }

    /** 只读缓存，不触网；没有缓存返回 null。可在主线程调 */
    public static Snapshot cached(Context context) {
        Prefs prefs = new Prefs(context);
        int code = prefs.getWeatherCacheCode();
        long at = prefs.getWeatherCacheAt();
        if (code < 0 || at <= 0) {
            return null;
        }
        return new Snapshot(code, prefs.getWeatherCacheTemp(), at);
    }

    /**
     * 拿一份可用的天气：缓存没过期就直接用，过期才去拉。
     *
     * <p>必须在子线程调用。返回 null 表示「拿不到」，调用方按「晴」降级即可。
     */
    public static Snapshot load(Context context) {
        Snapshot cache = cached(context);
        if (cache != null && cache.isFresh(System.currentTimeMillis())) {
            return cache;
        }
        Prefs prefs = new Prefs(context);
        String city = prefs.getWeatherCityName();
        double lat = prefs.getWeatherCityLat();
        double lon = prefs.getWeatherCityLon();
        if (city == null || city.isEmpty() || Double.isNaN(lat) || Double.isNaN(lon)) {
            // 还没选城市：不给天气，首页按晴处理
            return null;
        }
        Snapshot fresh = fetch(lat, lon);
        if (fresh == null) {
            // 拉取失败：缓存再旧也比没有强（界面只会用到天气档位，不会显示过期温度）
            return cache;
        }
        prefs.setWeatherCache(fresh.wmoCode, fresh.tempC, fresh.fetchedAt);
        return fresh;
    }

    /** 强制刷新（用户刚换了城市时用）。失败返回 null */
    public static Snapshot refresh(Context context) {
        Prefs prefs = new Prefs(context);
        String city = prefs.getWeatherCityName();
        double lat = prefs.getWeatherCityLat();
        double lon = prefs.getWeatherCityLon();
        if (city == null || city.isEmpty() || Double.isNaN(lat) || Double.isNaN(lon)) {
            return null;
        }
        Snapshot fresh = fetch(lat, lon);
        if (fresh != null) {
            prefs.setWeatherCache(fresh.wmoCode, fresh.tempC, fresh.fetchedAt);
        }
        return fresh;
    }

    private static Snapshot fetch(double lat, double lon) {
        HttpURLConnection conn = null;
        try {
            String url = "https://api.open-meteo.com/v1/forecast"
                    + "?latitude=" + lat + "&longitude=" + lon
                    + "&current=temperature_2m,weather_code&timezone=auto";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                Log.w(TAG, "weather HTTP " + code);
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
            }
            JSONObject root = new JSONObject(sb.toString());
            JSONObject current = root.optJSONObject("current");
            if (current == null) {
                return null;
            }
            int wmo = current.optInt("weather_code", 0);
            double temp = current.optDouble("temperature_2m", Double.NaN);
            return new Snapshot(wmo, temp, System.currentTimeMillis());
        } catch (Exception e) {
            // 天气只是氛围，拿不到就算了，绝不能影响记账
            Log.w(TAG, "weather fetch failed: " + e);
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }
}
