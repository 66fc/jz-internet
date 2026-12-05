package com.jzteam.ledger.server.auth;

import com.jzteam.ledger.server.dto.AuthRequest;
import com.jzteam.ledger.server.dto.AuthResponse;
import com.jzteam.ledger.server.dto.ChangePasswordRequest;
import com.jzteam.ledger.server.entity.UserEntity;
import com.jzteam.ledger.server.web.ClientIp;
import com.jzteam.ledger.server.web.RateLimiter;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final RateLimiter rateLimiter;

    public AuthController(AuthService authService, RateLimiter rateLimiter) {
        this.authService = authService;
        this.rateLimiter = rateLimiter;
    }

    /**
     * 注册限流：按 IP 限。
     * <p>
     * 注册没有"目标账号"可作为限流维度（要防的是垃圾账号灌库），
     * 攻击者伪造 IP 能绕过这一层——真正的兜底是宝塔/Nginx 层的防护。
     */
    @PostMapping("/register")
    public AuthResponse register(@RequestBody AuthRequest req, HttpServletRequest http) {
        rateLimiter.check("register:" + ClientIp.of(http), RateLimiter.AUTH_MAX_PER_MINUTE);
        return authService.register(req);
    }

    /**
     * 登录限流：<b>账号名 + IP 双维度都限</b>。
     * <p>
     * 只按 IP 限的话，攻击者每次换一个伪造的 X-Real-IP 就能无限次试密码
     * （实测确认这个绕过可行）。加上账号名维度后，攻击者要猜中某个账号的密码，
     * 就必须受那个账号自己的额度约束——账号名是他伪造不了的。
     * <p>
     * 同时保留 IP 维度（额度放宽到 3 倍）：挡「换个账号名继续试」的那类刷法。
     */
    @PostMapping("/login")
    public AuthResponse login(@RequestBody AuthRequest req, HttpServletRequest http) {
        String ip = ClientIp.of(http);
        // 账号名归一化后做键：避免 "leo" 与 "leo " 被当成两个账号各享一份额度
        String user = req == null || req.username == null ? "" : req.username.trim().toLowerCase();
        rateLimiter.check("login:user:" + user, RateLimiter.AUTH_MAX_PER_MINUTE);
        rateLimiter.check("login:ip:" + ip, RateLimiter.AUTH_MAX_PER_MINUTE * 3);
        return authService.login(req);
    }

    /**
     * 修改密码：需要登录令牌 + 旧密码。
     * <p>
     * 限流用「账号 + IP」双维度，和登录同一个思路：令牌是服务端发的、伪造不了，
     * 所以账号维度是真正绕不过的那一层；IP 维度防的是「拿多个账号的令牌轮流试旧密码」。
     * 只按 IP 限的话，攻击者换一个伪造的 X-Real-IP 就能无限次试旧密码。
     * <p>
     * 成功后返回新令牌，其他设备上的旧令牌立即失效。
     */
    @PostMapping("/change-password")
    public AuthResponse changePassword(@RequestHeader(value = "Authorization", required = false) String authHeader,
                                       @RequestBody ChangePasswordRequest req,
                                       HttpServletRequest http) {
        // 先验令牌（无效直接 401），拿到账号再按账号限流
        UserEntity user = authService.requireUser(authHeader);
        rateLimiter.check("chpwd:user:" + user.getId(), RateLimiter.AUTH_MAX_PER_MINUTE);
        rateLimiter.check("chpwd:ip:" + ClientIp.of(http), RateLimiter.AUTH_MAX_PER_MINUTE * 3);
        return authService.changePassword(authHeader, req);
    }

    /**
     * 退出登录：只注销当前这台设备的令牌。
     * <p>
     * 以前退出登录只是删本地文件，服务端令牌还在，等于设备丢了之后
     * 那个令牌还能用满 30 天。现在退出就把它作废。
     * 只有一台设备退出，其他设备继续在线。
     */
    @PostMapping("/logout")
    public Map<String, Object> logout(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        authService.logout(authHeader);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        return body;
    }
}
