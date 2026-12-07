package com.jzteam.ledger.server.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把 IP 解析成“省份 城市 运营商”，只给管理后台看。
 *
 * <p>优先用太平洋电脑网的免费接口（国内访问稳定、返回中文），失败时退到
 * ipwho.is（HTTPS）。结果缓存 6 小时，避免刷新后台时反复打第三方接口。
 * 第三方只会收到要查询的 IP，不会收到账号、手机号等用户信息。
 */
@Service
public class IpLocationService {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(3);
    private static final long OK_TTL_MS = Duration.ofHours(6).toMillis();
    private static final long FAIL_TTL_MS = Duration.ofMinutes(10).toMillis();
    private static final int MAX_IPS = 50;

    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    public IpLocationService(ObjectMapper json) {
        this.json = json;
    }

    public Map<String, String> lookupAll(Collection<String> ips) {
        Map<String, String> result = new LinkedHashMap<>();
        if (ips == null || ips.isEmpty()) {
            return result;
        }

        Set<String> unique = new LinkedHashSet<>();
        for (String raw : ips) {
            String ip = raw == null ? "" : raw.trim();
            if (isValidIp(ip)) {
                unique.add(ip);
            }
            if (unique.size() >= MAX_IPS) {
                break;
            }
        }
        if (unique.isEmpty()) {
            return result;
        }

        List<String> pending = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (String ip : unique) {
            CacheEntry entry = cache.get(ip);
            if (entry != null && entry.expiresAt > now) {
                result.put(ip, entry.location);
            } else {
                pending.add(ip);
            }
        }

        // 后台一次最多 20 个用户，并行查可把首屏等待控制在 3 秒左右。
        pending.parallelStream().forEach(ip -> {
            String location = resolve(ip);
            cache.put(ip, new CacheEntry(location,
                    System.currentTimeMillis() + (location.isEmpty() ? FAIL_TTL_MS : OK_TTL_MS)));
            synchronized (result) {
                result.put(ip, location);
            }
        });
        return result;
    }

    private String resolve(String ip) {
        if (isPrivate(ip)) {
            return "内网";
        }
        String location = lookupPconline(ip);
        if (location.isEmpty()) {
            location = lookupIpWho(ip);
        }
        return location;
    }

    private String lookupPconline(String ip) {
        try {
            String url = "https://whois.pconline.com.cn/ipJson.jsp?json=true&ip="
                    + URLEncoder.encode(ip, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(REQUEST_TIMEOUT)
                    .header("User-Agent", "Mozilla/5.0 (compatible; JZLedger/2.0)")
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request,
                    HttpResponse.BodyHandlers.ofString(Charset.forName("GBK")));
            if (response.statusCode() != 200) {
                return "";
            }
            JsonNode node = json.readTree(response.body());
            String addr = text(node, "addr");
            if (!addr.isEmpty()) {
                return clean(addr);
            }
            return joinDistinct(text(node, "pro"), text(node, "city"));
        } catch (Exception ignored) {
            return "";
        }
    }

    private String lookupIpWho(String ip) {
        try {
            String url = "https://ipwho.is/" + URLEncoder.encode(ip, StandardCharsets.UTF_8)
                    + "?lang=zh-CN";
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(REQUEST_TIMEOUT)
                    .header("User-Agent", "Mozilla/5.0 (compatible; JZLedger/2.0)")
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                return "";
            }
            JsonNode node = json.readTree(response.body());
            if (!node.path("success").asBoolean(false)) {
                return "";
            }
            String isp = text(node.path("connection"), "isp");
            return joinDistinct(text(node, "country"), text(node, "region"),
                    text(node, "city"), isp);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String text(JsonNode node, String key) {
        JsonNode value = node == null ? null : node.get(key);
        return value == null || value.isNull() ? "" : value.asText("").trim();
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim().replaceAll("\\s+", " ");
    }

    private static String joinDistinct(String... parts) {
        LinkedHashSet<String> values = new LinkedHashSet<>();
        for (String part : parts) {
            String value = clean(part);
            if (!value.isEmpty()) {
                values.add(value);
            }
        }
        return String.join(" ", values);
    }

    private static boolean isValidIp(String ip) {
        if (ip == null || ip.isEmpty() || ip.length() > 45) {
            return false;
        }
        if (ip.indexOf(':') >= 0) {
            return ip.matches("[0-9a-fA-F:.]+") && ip.chars().filter(c -> c == ':').count() >= 2;
        }
        String[] parts = ip.split("\\.", -1);
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3 || !part.matches("\\d+")) {
                return false;
            }
            if (Integer.parseInt(part) > 255) {
                return false;
            }
            if (part.length() > 1 && part.charAt(0) == '0') {
                return false;
            }
        }
        return true;
    }

    private static boolean isPrivate(String ip) {
        if (ip.indexOf(':') >= 0) {
            String lower = ip.toLowerCase();
            return "::1".equals(lower) || lower.startsWith("fc") || lower.startsWith("fd")
                    || lower.startsWith("fe80");
        }
        String[] parts = ip.split("\\.");
        int a = Integer.parseInt(parts[0]);
        int b = Integer.parseInt(parts[1]);
        return a == 10 || a == 127 || (a == 169 && b == 254)
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168);
    }

    private static final class CacheEntry {
        final String location;
        final long expiresAt;

        CacheEntry(String location, long expiresAt) {
            this.location = location == null ? "" : location;
            this.expiresAt = expiresAt;
        }
    }
}
