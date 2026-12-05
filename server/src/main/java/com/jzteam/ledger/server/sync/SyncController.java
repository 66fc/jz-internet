package com.jzteam.ledger.server.sync;

import com.jzteam.ledger.server.auth.AuthService;
import com.jzteam.ledger.server.dto.SyncRequest;
import com.jzteam.ledger.server.dto.SyncResponse;
import com.jzteam.ledger.server.entity.UserEntity;
import com.jzteam.ledger.server.web.ClientIp;
import com.jzteam.ledger.server.web.RateLimiter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.servlet.http.HttpServletRequest;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class SyncController {

    private final AuthService authService;
    private final SyncService syncService;
    private final RateLimiter rateLimiter;

    public SyncController(AuthService authService, SyncService syncService, RateLimiter rateLimiter) {
        this.authService = authService;
        this.syncService = syncService;
        this.rateLimiter = rateLimiter;
    }

    /** 一次请求完成推 + 拉：带 Authorization: Bearer <token> */
    @PostMapping("/sync")
    public SyncResponse sync(@RequestHeader(value = "Authorization", required = false) String auth,
                             @RequestBody(required = false) SyncRequest req,
                             HttpServletRequest http) {
        UserEntity user = authService.requireUser(auth);
        // 限流放在鉴权之后按 userId 限：拿到合法令牌的人照样能疯狂刷，
        // 按 IP 限会被同一个账号换网络绕过，按 userId 限更准
        rateLimiter.check("sync:user:" + user.getId(), RateLimiter.SYNC_MAX_PER_MINUTE);
        return syncService.sync(user.getId(), req);
    }

    /** 部署后用这个地址确认服务活着（宝塔/Nginx 排查也用它） */
    @GetMapping("/health")
    public Map<String, Object> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("service", "ledger-server");
        body.put("time", System.currentTimeMillis());
        return body;
    }
}
