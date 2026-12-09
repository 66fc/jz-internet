package com.jzteam.ledger.server.admin;

import com.jzteam.ledger.server.entity.UserEntity;
import com.jzteam.ledger.server.repo.BadgeRepository;
import com.jzteam.ledger.server.repo.BillRepository;
import com.jzteam.ledger.server.repo.BudgetRepository;
import com.jzteam.ledger.server.repo.CategoryRepository;
import com.jzteam.ledger.server.repo.ChallengeRepository;
import com.jzteam.ledger.server.repo.SettingRepository;
import com.jzteam.ledger.server.repo.StreakDayRepository;
import com.jzteam.ledger.server.repo.UserRepository;
import com.jzteam.ledger.server.repo.UserTokenRepository;
import com.jzteam.ledger.server.security.SecretBox;
import com.jzteam.ledger.server.web.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员接口：统计、注册用户列表、强制下线、删除账号。
 *
 * <p>令牌只从环境变量 ADMIN_TOKEN 读取，不写进代码或 APK。未配置时所有
 * /api/admin/** 都按“未启用”处理，避免部署时忘了设令牌导致裸奔。
 */
@Service
public class AdminService {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    /** 前台心跳 60 秒一次；超过 90 秒没收到就按离线处理，多给一次心跳的容错 */
    private static final long ONLINE_WINDOW_MS = 90_000L;

    private final UserRepository users;
    private final UserTokenRepository tokens;
    private final BillRepository bills;
    private final CategoryRepository categories;
    private final BudgetRepository budgets;
    private final SettingRepository settings;
    private final StreakDayRepository streakDays;
    private final BadgeRepository badges;
    private final ChallengeRepository challenges;
    private final IpLocationService locations;

    @Value("${ledger.admin.token:}")
    private String adminToken;

    public AdminService(UserRepository users, UserTokenRepository tokens,
                        BillRepository bills, CategoryRepository categories,
                        BudgetRepository budgets, SettingRepository settings,
                        StreakDayRepository streakDays, BadgeRepository badges,
                        ChallengeRepository challenges,
                        IpLocationService locations) {
        this.users = users;
        this.tokens = tokens;
        this.bills = bills;
        this.categories = categories;
        this.budgets = budgets;
        this.settings = settings;
        this.streakDays = streakDays;
        this.badges = badges;
        this.challenges = challenges;
        this.locations = locations;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> stats(String providedToken) {
        requireAdmin(providedToken);
        long now = System.currentTimeMillis();
        long todayStart = LocalDate.now(ZONE).atStartOfDay(ZONE).toInstant().toEpochMilli();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("totalUsers", users.count());
        body.put("activeTokens", tokens.countByExpiresAtGreaterThan(now));
        body.put("todayNew", users.countByCreatedAtGreaterThanEqual(todayStart));
        body.put("withPhone", users.countByPhoneEncIsNotNull());
        body.put("generatedAt", now);
        return body;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> users(String providedToken, int page, int size, String keyword) {
        requireAdmin(providedToken);
        int safePage = Math.max(0, page);
        int safeSize = Math.min(100, Math.max(1, size));
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Direction.DESC, "id"));

        String q = keyword == null ? "" : keyword.trim();
        Page<UserEntity> result = q.isEmpty()
                ? users.findAll(pageable)
                : users.findByUsernameContainingIgnoreCase(q, pageable);

        long now = System.currentTimeMillis();
        List<Map<String, Object>> items = new ArrayList<>();
        for (UserEntity u : result.getContent()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", u.getId());
            item.put("username", u.getUsername());
            item.put("hasPhone", u.getPhoneEnc() != null);
            item.put("createdAt", u.getCreatedAt());
            item.put("registerIp", u.getRegisterIp());
            item.put("lastLoginIp", u.getLastLoginIp());
            item.put("lastLoginAt", u.getLastLoginAt());
            long lastSeenAt = Math.max(
                    u.getLastSeenAt() == null ? 0L : u.getLastSeenAt(),
                    u.getLastLoginAt() == null ? 0L : u.getLastLoginAt());
            String lastSeenIp = u.getLastSeenIp() == null ? u.getLastLoginIp() : u.getLastSeenIp();
            item.put("lastSeenIp", lastSeenIp);
            item.put("lastSeenAt", lastSeenAt);
            boolean tokenActive = tokens.countByUserIdAndExpiresAtGreaterThan(u.getId(), now) > 0;
            item.put("online", tokenActive && lastSeenAt > 0 && now - lastSeenAt <= ONLINE_WINDOW_MS);
            items.add(item);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("total", result.getTotalElements());
        body.put("page", safePage);
        body.put("size", safeSize);
        body.put("items", items);
        return body;
    }

    public Map<String, String> ipLocations(String providedToken, Collection<String> ips) {
        requireAdmin(providedToken);
        return locations.lookupAll(ips);
    }

    public Map<String, Object> phone(String providedToken, Long userId) {
        requireAdmin(providedToken);
        UserEntity user = users.findById(userId)
                .orElseThrow(() -> new ApiException(404, "账号不存在"));
        if (user.getPhoneEnc() == null || user.getPhoneEnc().isBlank()) {
            throw new ApiException(400, "这个账号没有绑定手机号");
        }
        String phone = SecretBox.open(user.getPhoneEnc());
        if (phone == null) {
            throw new ApiException(500, "手机号解密失败，请检查 LEDGER_SECRET 是否与升级前一致");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", user.getId());
        body.put("username", user.getUsername());
        body.put("phone", phone);
        return body;
    }

    @Transactional
    public Map<String, Object> logoutAll(String providedToken, Long userId) {
        requireAdmin(providedToken);
        UserEntity user = users.findById(userId)
                .orElseThrow(() -> new ApiException(404, "用户不存在"));
        int kicked = tokens.deleteAllOfUser(user.getId());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("userId", user.getId());
        body.put("username", user.getUsername());
        body.put("kicked", kicked);
        return body;
    }

    /**
     * 硬删除账号及其全部云端数据。删除前必须把用户名完整输入一遍，
     * 防止后台误点；删除后无法恢复。
     */
    @Transactional
    public Map<String, Object> deleteUser(String providedToken, Long userId, String confirm) {
        requireAdmin(providedToken);
        UserEntity user = users.findById(userId)
                .orElseThrow(() -> new ApiException(404, "用户不存在"));
        if (confirm == null || !confirm.equals(user.getUsername())) {
            throw new ApiException(400, "请输入完整用户名确认删除");
        }

        int billsRemoved = bills.deleteByUserId(userId);
        int categoriesRemoved = categories.deleteByUserId(userId);
        int budgetsRemoved = budgets.deleteByUserId(userId);
        int settingsRemoved = settings.deleteByUserId(userId);
        int streakDaysRemoved = streakDays.deleteByUserId(userId);
        int badgesRemoved = badges.deleteByUserId(userId);
        int challengesRemoved = challenges.deleteByUserId(userId);
        int tokensRemoved = tokens.deleteAllOfUser(userId);
        users.delete(user);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("userId", userId);
        body.put("username", user.getUsername());
        body.put("billsRemoved", billsRemoved);
        body.put("categoriesRemoved", categoriesRemoved);
        body.put("budgetsRemoved", budgetsRemoved);
        body.put("settingsRemoved", settingsRemoved);
        body.put("streakDaysRemoved", streakDaysRemoved);
        body.put("badgesRemoved", badgesRemoved);
        body.put("challengesRemoved", challengesRemoved);
        body.put("tokensRemoved", tokensRemoved);
        return body;
    }

    private void requireAdmin(String providedToken) {
        if (adminToken == null || adminToken.trim().isEmpty()) {
            throw new ApiException(404, "管理员接口未启用");
        }
        byte[] expected = adminToken.getBytes(StandardCharsets.UTF_8);
        byte[] actual = providedToken == null
                ? new byte[0]
                : providedToken.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new ApiException(401, "管理员令牌无效");
        }
    }
}
