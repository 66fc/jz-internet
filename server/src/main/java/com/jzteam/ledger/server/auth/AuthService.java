package com.jzteam.ledger.server.auth;

import com.jzteam.ledger.server.dto.AuthRequest;
import com.jzteam.ledger.server.dto.AuthResponse;
import com.jzteam.ledger.server.dto.ChangePasswordRequest;
import com.jzteam.ledger.server.dto.PhoneRequest;
import com.jzteam.ledger.server.entity.UserEntity;
import com.jzteam.ledger.server.entity.UserTokenEntity;
import com.jzteam.ledger.server.repo.UserRepository;
import com.jzteam.ledger.server.repo.UserTokenRepository;
import com.jzteam.ledger.server.security.SecretBox;
import com.jzteam.ledger.server.security.TokenHash;
import com.jzteam.ledger.server.web.ApiException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class AuthService {

    /** 令牌有效期 30 天，过期后重新登录换新令牌 */
    private static final long TOKEN_TTL_MS = 30L * 24 * 3600 * 1000;

    /** 中国大陆手机号：1 开头、第二位 3~9、共 11 位。注册和绑定都按这个校验 */
    private static final Pattern PHONE = Pattern.compile("^1[3-9]\\d{9}$");

    private final UserRepository users;
    private final UserTokenRepository tokens;
    private final SmsVerifier smsVerifier;
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();

    public AuthService(UserRepository users, UserTokenRepository tokens, SmsVerifier smsVerifier) {
        this.users = users;
        this.tokens = tokens;
        this.smsVerifier = smsVerifier;
    }

    @Transactional
    public AuthResponse register(AuthRequest req, String ip) {
        String username = normalize(req == null ? null : req.username);
        String password = req == null ? null : req.password;
        if (username.length() < 2 || username.length() > 20) {
            throw new ApiException(400, "用户名需要 2~20 个字符");
        }
        // 密码强度由 PasswordPolicy 统一把关，注册和改密走同一套规则
        PasswordPolicy.requireStrong(password, username);
        if (users.findByUsername(username).isPresent()) {
            throw new ApiException(409, "用户名已被占用");
        }

        UserEntity user = new UserEntity();
        user.setUsername(username);
        user.setPasswordHash(encoder.encode(password));
        // 手机号选填：老客户端不传，账号照样能建，只是以后忘密码得找管理员
        String phone = normalizePhone(req.phone, false);
        if (phone != null) {
            // 手机号要能当登录标识用，就不能让两个账号绑同一个号
            boolean used = users.findAll().stream().anyMatch(u -> phoneMatches(u, phone));
            if (used) {
                throw new ApiException(409, "手机号已被绑定，请直接登录");
            }
            user.setPhoneEnc(SecretBox.seal(phone));
        }
        long now = System.currentTimeMillis();
        user.setCreatedAt(now);
        user.setRegisterIp(ip);
        user.setLastLoginIp(ip);
        user.setLastLoginAt(now);
        users.save(user);
        return issueToken(user, req.deviceId);
    }

    @Transactional
    public AuthResponse login(AuthRequest req, String ip) {
        String identifier = normalize(req == null ? null : req.username);
        String password = req == null ? "" : req.password;
        UserEntity user = authenticate(identifier, password)
                .orElseThrow(() -> new ApiException(401, "账号或密码不对"));
        user.setLastLoginIp(ip);
        user.setLastLoginAt(System.currentTimeMillis());
        users.save(user);
        // 按设备发令牌：同设备换新，其他设备继续有效
        return issueToken(user, req.deviceId);
    }

    /**
     * 登录标识既可以是用户名，也可以是注册时填的手机号。
     *
     * <p>手机号在库里是 AES/GCM 随机 IV 加密的，不能直接按等值查询；
     * 先在手机号形态下逐条解密比对并校验密码，没命中再按用户名查。
     * 历史数据可能有两个账号绑同一个手机号，所以不能只取第一条匹配，
     * 否则密码属于第二个账号时会误报「密码不对」。
     *
     * <p>当前用户量很小，这个线性扫描可以接受；以后量大了再加 phone_hash 列。
     */
    private Optional<UserEntity> authenticate(String identifier, String password) {
        String phone = asPhone(identifier);
        if (phone != null) {
            for (UserEntity candidate : users.findAll()) {
                if (phoneMatches(candidate, phone)
                        && encoder.matches(password, candidate.getPasswordHash())) {
                    return Optional.of(candidate);
                }
            }
        }
        return users.findByUsername(identifier)
                .filter(candidate -> encoder.matches(password, candidate.getPasswordHash()));
    }

    /** 只把合法的中国大陆手机号形态归一化，其他输入保留给用户名查询 */
    private String asPhone(String raw) {
        String v = raw == null ? "" : raw.trim().replace(" ", "").replace("-", "");
        return PHONE.matcher(v).matches() ? v : null;
    }

    /**
     * 修改密码：必须同时满足「持有有效令牌」+「知道旧密码」。
     *
     * <p>只验令牌就够的话，令牌一旦泄露（设备丢失、日志泄露）攻击者就能直接改密码
     * 把真主人锁在外面；只验旧密码的话，等于给了一个不需要登录态的爆破入口。
     * 两样都要，缺一不可。
     *
     * <p>改密后清掉该账号所有设备上的令牌，只给发起请求的这台重新发一个。
     * 这样「密码疑似泄露 → 改密」才能真正把其他设备踢下线。
     *
     * @return 新的登录信息（含新令牌），客户端需要替换本地保存的令牌
     */
    @Transactional
    public AuthResponse changePassword(String authHeader, ChangePasswordRequest req) {
        TokenInfo info = require(authHeader);
        UserEntity user = info.user;
        String oldPassword = req == null || req.oldPassword == null ? "" : req.oldPassword;
        String newPassword = req == null ? null : req.newPassword;

        if (!encoder.matches(oldPassword, user.getPasswordHash())) {
            throw new ApiException(401, "旧密码不对");
        }
        if (newPassword != null && newPassword.equals(oldPassword)) {
            throw new ApiException(400, "新密码不能和旧密码一样");
        }
        PasswordPolicy.requireStrong(newPassword, user.getUsername());

        user.setPasswordHash(encoder.encode(newPassword));
        // 老字段上的令牌一并作废，避免它还走兜底通道
        user.setToken(null);
        user.setTokenExpires(null);
        users.save(user);

        tokens.deleteAllOfUser(user.getId());
        return issueToken(user, info.deviceId);
    }

    /**
     * 请求短信验证码。未配置短信供应商时明确返回 503，让客户端继续走
     * 「用户名 + 手机号」兜底，而不是提示“已发送”却永远收不到。
     */
    public Map<String, Object> requestSmsCode(PhoneRequest req) {
        String phone = normalizePhone(req == null ? null : req.phone, true);
        if (!smsVerifier.isConfigured()) {
            throw new ApiException(503, "短信服务暂未开通，请使用用户名和手机号找回");
        }
        if (!smsVerifier.sendCode(phone)) {
            throw new ApiException(503, "验证码发送失败，请稍后再试");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("sent", true);
        return body;
    }

    /**
     * 未登录重置：用户名 + 注册时填的手机号。
     *
     * <p>没有短信通道，所以这里比的是「手机号本身」，不是验证码。
     * 它比验证码弱一档（手机号可能被熟人知道），但对课程项目够用，
     * 且失败原因统一成一句「用户名或手机号不对」，不告诉对方是账号不存在还是号码错。
     *
     * <p>如果客户端带了 code，说明已经接入短信通道：先校验 code，再核对手机号；
     * code 为空才走原来的手机号兜底，保证老客户端和未配置短信的环境仍可用。</p>
     *
     * <p>成功后作废该账号全部令牌：密码都重置了，旧设备的登录态没有再留着的道理。
     */
    @Transactional
    public Map<String, Object> resetByPhone(PhoneRequest req) {
        String username = normalize(req == null ? null : req.username);
        String phone = normalizePhone(req == null ? null : req.phone, true);
        String newPassword = req == null ? null : req.newPassword;
        String code = req == null || req.code == null ? "" : req.code.trim();

        if (!code.isEmpty()) {
            if (!smsVerifier.isConfigured() || !smsVerifier.verify(phone, code)) {
                throw new ApiException(401, "验证码不对或已过期");
            }
        }

        UserEntity user = users.findByUsername(username)
                .orElseThrow(() -> new ApiException(401, "用户名或手机号不对"));
        if (!phoneMatches(user, phone)) {
            throw new ApiException(401, "用户名或手机号不对");
        }
        applyNewPassword(user, newPassword);
        return ok();
    }

    /**
     * 已登录重置：手机号 + 新密码，用户名从令牌取。
     *
     * <p>走这条说明用户还记得登录状态，只是忘了旧密码；仍然要验手机号，
     * 否则捡到一台没锁屏的手机就能直接改密码。
     */
    @Transactional
    public Map<String, Object> resetWithToken(String authHeader, PhoneRequest req) {
        UserEntity user = require(authHeader).user;
        if (user.getPhoneEnc() == null) {
            throw new ApiException(400, "这个账号还没绑定手机号");
        }
        String phone = normalizePhone(req == null ? null : req.phone, true);
        if (!phoneMatches(user, phone)) {
            throw new ApiException(401, "手机号不对");
        }
        applyNewPassword(user, req == null ? null : req.newPassword);
        return ok();
    }

    /**
     * 绑定 / 换绑手机号：登录态 + 登录密码确认本人。
     *
     * <p>老账号（这个功能上线前注册的）没有手机号，只能从这里补；
     * 换绑也走同一条路径直接覆盖，不需要先解绑。
     */
    @Transactional
    public Map<String, Object> bindPhone(String authHeader, PhoneRequest req) {
        UserEntity user = require(authHeader).user;
        String password = req == null || req.password == null ? "" : req.password;
        if (!encoder.matches(password, user.getPasswordHash())) {
            throw new ApiException(401, "登录密码不对");
        }
        String phone = normalizePhone(req.phone, true);
        user.setPhoneEnc(SecretBox.seal(phone));
        users.save(user);
        return ok();
    }

    /** 账号概况：只回「有没有绑手机号」，绝不回号码本身 */
    public Map<String, Object> me(String authHeader) {
        UserEntity user = require(authHeader).user;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("userId", user.getId());
        body.put("username", user.getUsername());
        body.put("phoneBound", user.getPhoneEnc() != null);
        return body;
    }

    /** 重置密码的公共收尾：换哈希、清老令牌、作废所有设备登录 */
    private void applyNewPassword(UserEntity user, String newPassword) {
        if (newPassword != null && encoder.matches(newPassword, user.getPasswordHash())) {
            throw new ApiException(400, "新密码不能和旧密码一样");
        }
        PasswordPolicy.requireStrong(newPassword, user.getUsername());
        user.setPasswordHash(encoder.encode(newPassword));
        user.setToken(null);
        user.setTokenExpires(null);
        users.save(user);
        tokens.deleteAllOfUser(user.getId());
    }

    private Map<String, Object> ok() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        return body;
    }

    /** 手机号格式校验；required=false 时空值放行（注册选填） */
    private String normalizePhone(String raw, boolean required) {
        String v = raw == null ? "" : raw.trim().replace(" ", "").replace("-", "");
        if (v.isEmpty()) {
            if (required) {
                throw new ApiException(400, "请输入手机号");
            }
            return null;
        }
        if (!PHONE.matcher(v).matches()) {
            throw new ApiException(400, "手机号格式不对");
        }
        return v;
    }

    /** 解密比对，用定长比较，别让响应时间透露「前几位对了」 */
    private boolean phoneMatches(UserEntity user, String input) {
        String stored = SecretBox.open(user.getPhoneEnc());
        if (stored == null || input == null) {
            return false;
        }
        return MessageDigest.isEqual(
                stored.getBytes(StandardCharsets.UTF_8),
                input.getBytes(StandardCharsets.UTF_8));
    }

    /** 退出登录：只删当前这台设备的令牌，其他设备不受影响 */
    @Transactional
    public void logout(String authHeader) {
        String token = extractToken(authHeader);
        if (token == null) {
            return;
        }
        tokens.findByToken(TokenHash.hash(token)).ifPresent(tokens::delete);
        // 迁移前签发的老令牌挂在 user 表上，也一并清掉；新令牌不再写入这里。
        users.findByToken(TokenHash.hash(token)).ifPresent(user -> {
            user.setToken(null);
            user.setTokenExpires(null);
            users.save(user);
        });
    }

    /** 从 Authorization: Bearer xxx 解析出当前用户，失败一律 401 */
    public UserEntity requireUser(String authHeader) {
        return require(authHeader).user;
    }

    /**
     * App 前台心跳：只记录当前出口 IP 和最后活跃时间，不返回账号信息。
     * <p>
     * 不能直接复用 last_login_ip：用户登录后从 Wi-Fi 切到流量、或者移动网络
     * 重新分配出口 IP 时，只有心跳能把这个变化带上来。
     */
    @Transactional
    public long touchPresence(UserEntity user, String ip) {
        long now = System.currentTimeMillis();
        user.setLastSeenIp(ip);
        user.setLastSeenAt(now);
        users.save(user);
        return now;
    }

    /**
     * 解析令牌。数据库里只存 SHA-256，先算摘要再查表。
     *
     * <p>不再回退 app_user.token：那一列是明文旧协议，保留回退会让哈希化失去意义。
     * 升级后旧设备会收到 401，需要重新登录一次。</p>
     */
    private TokenInfo require(String authHeader) {
        String token = extractToken(authHeader);
        if (token == null) {
            throw new ApiException(401, "缺少登录令牌");
        }
        long now = System.currentTimeMillis();
        Optional<UserTokenEntity> hit = tokens.findByToken(TokenHash.hash(token));
        if (!hit.isPresent()) {
            throw new ApiException(401, "登录令牌无效，请重新登录");
        }
        UserTokenEntity t = hit.get();
        if (t.getExpiresAt() < now) {
            throw new ApiException(401, "登录令牌已过期，请重新登录");
        }
        UserEntity user = users.findById(t.getUserId())
                .orElseThrow(() -> new ApiException(401, "登录令牌无效，请重新登录"));
        return new TokenInfo(user, t.getDeviceId());
    }

    /**
     * 发一个新令牌。
     *
     * <p>设备标识相同的旧令牌先删掉（同一台手机重复登录不会堆一堆记录），
     * 不同设备标识的保留 —— 这就是多设备同时在线的关键。
     * 不带设备标识的旧客户端仍然按单槽位处理。
     */
    private AuthResponse issueToken(UserEntity user, String rawDeviceId) {
        String deviceId = normalizeDevice(rawDeviceId);
        long now = System.currentTimeMillis();

        if (deviceId == null) {
            tokens.deleteLegacyTokens(user.getId());
        } else {
            tokens.deleteSameDevice(user.getId(), deviceId);
        }
        tokens.deleteExpired(now);

        String rawToken = UUID.randomUUID().toString().replace("-", "");
        UserTokenEntity t = new UserTokenEntity();
        t.setUserId(user.getId());
        t.setToken(TokenHash.hash(rawToken));
        t.setDeviceId(deviceId);
        t.setCreatedAt(now);
        t.setExpiresAt(now + TOKEN_TTL_MS);
        tokens.save(t);

        return new AuthResponse(user.getId(), user.getUsername(), rawToken, t.getExpiresAt());
    }

    private String extractToken(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return null;
        }
        String token = authHeader.substring("Bearer ".length()).trim();
        return token.isEmpty() ? null : token;
    }

    private String normalizeDevice(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        if (v.isEmpty()) {
            return null;
        }
        return v.length() > 64 ? v.substring(0, 64) : v;
    }

    private String normalize(String username) {
        return username == null ? "" : username.trim();
    }

    /** 令牌 + 它属于哪台设备，改密后要给同一台设备补发新令牌 */
    private static final class TokenInfo {
        final UserEntity user;
        final String deviceId;

        TokenInfo(UserEntity user, String deviceId) {
            this.user = user;
            this.deviceId = deviceId;
        }
    }
}
