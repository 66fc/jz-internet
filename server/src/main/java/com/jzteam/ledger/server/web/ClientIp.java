package com.jzteam.ledger.server.web;

import javax.servlet.http.HttpServletRequest;

/**
 * 取客户端真实 IP，供限流用。
 *
 * <h3>先说结论：IP 在有反向代理时不可信，限流键不能只靠 IP</h3>
 * 本项目同时存在两条访问路径：
 * <ul>
 *   <li>{@code https://ledger.leoplod.fun} → Nginx 反代 → 127.0.0.1:8080，
 *       Servlet 拿到的 remoteAddr 是 <b>127.0.0.1</b>，不是真实用户 IP；</li>
 *   <li>{@code http://IP:8080} 直连，remoteAddr 就是真实客户端 IP。</li>
 * </ul>
 * 只用 remoteAddr，第一条路径下所有用户被算成同一个 IP，
 * 共用每分钟 10 次额度——攻击者刷满后正常用户也登录不上。
 *
 * <h3>为什么信任转发头也防不住</h3>
 * 请求头客户端可以随便写。实测确认：只要每次带一个不同的
 * {@code X-Real-IP: 1.2.3.N}，限流就完全失效——每个请求都是"新 IP"。
 * Nginx 转发时虽然会覆盖这个头，但客户端直连 8080 时不会被覆盖。
 *
 * <h3>所以这里的策略</h3>
 * <ol>
 *   <li>尽量取真实 IP（Nginx 转发时用转发头）——用于区分不同来源；</li>
 *   <li><b>调用方必须把账号名一起拼进限流键</b>（见 AuthController），
 *       这样即使攻击者伪造 IP 绕过「按 IP 限流」，同一个账号的登录尝试
 *       仍受独立额度约束——他猜的是某个账号的密码，就绕不过那个账号的额度。</li>
 * </ol>
 * 第 2 条是真正的兜底：攻击者的目标是「猜中某个账号的密码」，
 * 而账号名是他绕不过去的维度。
 */
public final class ClientIp {

    private ClientIp() {
    }

    public static String of(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String addr = request.getRemoteAddr();
        if (addr == null || addr.isBlank()) {
            return "unknown";
        }
        addr = addr.trim();

        // 只有本机来的请求才可能是 Nginx 转发的，此时转发头才相对可信。
        // 注意：这不是安全边界（公网客户端也能经 Nginx 进来并伪造），
        // 真正的兜底是调用方把账号名拼进限流键。
        if (isLoopback(addr)) {
            String real = firstNonBlank(
                    request.getHeader("X-Real-IP"),
                    lastHopOf(request.getHeader("X-Forwarded-For")));
            if (real != null) {
                return real;
            }
        }
        return addr;
    }

    private static boolean isLoopback(String addr) {
        return "127.0.0.1".equals(addr) || "::1".equals(addr) || "0:0:0:0:0:0:0:1".equals(addr);
    }

    /**
     * X-Forwarded-For 形如 {@code client, proxy1, proxy2}。
     * 取<b>最后一跳</b>：只有紧邻的那台代理写入的值是它自己核实的，
     * 前面的都可能被伪造。
     */
    private static String lastHopOf(String xff) {
        if (xff == null || xff.isBlank()) {
            return null;
        }
        String[] parts = xff.split(",");
        return parts[parts.length - 1].trim();
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        if (b != null && !b.isBlank()) {
            return b.trim();
        }
        return null;
    }
}
