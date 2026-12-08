package com.jzteam.ledger.util;

import android.content.Context;
import android.content.SharedPreferences;

import com.jzteam.ledger.db.LedgerDbScope;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 轻量设置存储：本地账号、云端登录态、每月预算、每日提醒的开关与时间。
 * <p>
 * 存储分两层：{@link #FILE} 只放登录注册信息、云端令牌、设备号和旧库归属；
 * 预算、分类、设置、同步游标、统计快照在 {@link #dataPrefs(Context)} 返回的
 * 账号文件里，按用户名隔离。这样同机 A/B 两个账号既不会共库，也不会共设置。
 */
public class Prefs {

    /** 全局文件名：只放账号注册、云端登录态、设备号和旧库归属，不放账单/设置数据 */
    public static final String FILE = "xiaozhangben_prefs";

    // ---------------- 本地账号 ----------------
    /** 当前登录的用户名（仅用户名，不含任何凭据） */
    private static final String KEY_CURRENT_USER = "current_user";
    private static final String KEY_ACCOUNT_PREFIX = "account_";
    private static final String KEY_SALT_SUFFIX = "_salt";
    private static final String KEY_HASH_SUFFIX = "_hash";

    /** 预算按月份存：key = budget_2026-12。DbHelper 播种同步影子表时也要用，所以公开 */
    public static final String KEY_BUDGET_PREFIX = "budget_";

    // ---------------- 云端账号（登录令牌由服务端签发） ----------------
    private static final String KEY_CLOUD_TOKEN = "cloud_token";
    private static final String KEY_CLOUD_UID = "cloud_user_id";
    private static final String KEY_CLOUD_EXPIRES = "cloud_token_expires";
    /** 本地账本首次云同步后绑定的云用户，防止退出 A 后登录 B 把 A 的账单上传给 B。 */
    private static final String KEY_LEDGER_OWNER_UID = "local_ledger_owner_uid";
    /** 归属账号的用户名：离线登录没有 cloud uid 时，用它判断是不是原账号。 */
    private static final String KEY_LEDGER_OWNER_NAME = "local_ledger_owner_name";
    /** 本机设备标识，服务端按它区分多设备，退出登录不清 */
    private static final String KEY_DEVICE_ID = "cloud_device_id";
    /**
     * 旧版单库（xiaozhangben.db）归属的本地账号作用域。
     * 首次升级后由当前登录账号领取，之后其他账号使用独立的数据库文件。
     */
    private static final String KEY_DB_PRIMARY_SCOPE = "db_primary_scope";
    /** 旧库归属人的作用域标记；只写全局，用来阻止其他账号认领旧库 */
    private static final String KEY_LEGACY_OWNER_SCOPE = "legacy_owner_scope";

    // ---- 每日提醒（Notification + AlarmManager）----
    /** 提醒总开关 */
    public static final String KEY_REMINDER_ENABLED = "reminder_enabled";
    /** 提醒-小时（24 小时制，0~23） */
    public static final String KEY_REMINDER_HOUR = "reminder_hour";
    /** 提醒-分钟（0~59） */
    public static final String KEY_REMINDER_MINUTE = "reminder_minute";

    // ---- 每月 1 号自动统计（JobScheduler，进阶项）----
    public static final String KEY_MONTHLY_JOB = "monthly_stats_job";

    /** 默认提醒时间：晚上 21:00，正好是「今天还没记账」最该被提醒的时候 */
    public static final int DEFAULT_REMINDER_HOUR = 21;
    public static final int DEFAULT_REMINDER_MINUTE = 0;

    /** 设置项的最后修改时间，云同步按 key 比较 */
    private static final String KEY_SETTING_TS_PREFIX = "setting_ts_";
    /**
     * 需要跨设备同步的设置。设备相关状态（通知监听是否连上、截图扫描游标、
     * 设备标识）故意不在里面，避免把某台手机的状态带到另一台。
     */
    private static final String[] SYNC_SETTING_KEYS = {
            "reminder_enabled", "reminder_hour", "reminder_minute",
            "bill_order", "screenshot_enabled", "monthly_stats_job",
            // v2.1：天气城市与「小满的话」也跟着云走，换设备不用重新选城市
            "weather_city_name", "weather_city_lat", "weather_city_lon", "mascot_talk"
    };

    /** 注册 / 登录的结果，交给界面决定提示什么 */
    public enum Result {
        OK,
        USER_EXISTS,
        NO_SUCH_USER,
        WRONG_PASSWORD
    }

    private final SharedPreferences sp;
    private final SharedPreferences global;
    private final Context appContext;

    public Prefs(Context context) {
        appContext = context.getApplicationContext();
        global = appContext.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        sp = dataPrefs(appContext);
    }

    /**
     * 账号数据文件：预算、分类、设置、同步游标、统计快照都按账号隔离。
     * 登录注册信息、云端令牌、设备号和旧库归属仍放在全局文件里。
     */
    public static SharedPreferences dataPrefs(Context context) {
        Context app = context.getApplicationContext();
        SharedPreferences global = app.getSharedPreferences(FILE, Context.MODE_PRIVATE);
        String username = global.getString(KEY_CURRENT_USER, "");
        String scope = LedgerDbScope.keyFor(username);
        String name = scope.isEmpty()
                ? FILE + "_guest"
                : FILE + "_" + LedgerDbScope.shortHash(scope);
        SharedPreferences data = app.getSharedPreferences(name, Context.MODE_PRIVATE);
        migrateLegacyData(global, data, scope);
        return data;
    }

    /**
     * 旧版所有数据都在全局文件里。升级后只迁移一次：把数据键搬到当前账号文件，
     * 并从全局文件删掉，避免下一个账号登录时又看到上一个账号的数据。
     */
    private static void migrateLegacyData(SharedPreferences global,
                                          SharedPreferences data,
                                          String scope) {
        if (scope == null || scope.isEmpty()) {
            return;
        }
        SharedPreferences.Editor toData = data.edit();
        SharedPreferences.Editor fromGlobal = global.edit();
        String legacyOwnerName = global.getString(KEY_LEDGER_OWNER_NAME, "");
        long legacyOwnerUid = global.getLong(KEY_LEDGER_OWNER_UID, 0L);
        long currentCloudUid = global.getLong(KEY_CLOUD_UID, 0L);
        // 旧库明确属于 A 时，只有 A 能继承旧设置；否则 B 首次登录会把
        // A 的预算、分类、提醒一起搬进自己的账号文件。
        if (!legacyOwnerName.isEmpty()
                && !scope.equals(LedgerDbScope.keyFor(legacyOwnerName))) {
            return;
        }
        // 只写过 uid、没有用户名的旧版本：只有当前在线账号的 uid 对得上才迁移。
        if (legacyOwnerName.isEmpty() && legacyOwnerUid > 0L
                && currentCloudUid != legacyOwnerUid) {
            return;
        }
        boolean copyLegacyOwner = legacyOwnerUid > 0L && currentCloudUid == legacyOwnerUid;
        if (!legacyOwnerName.isEmpty()) {
            copyLegacyOwner = scope.equals(LedgerDbScope.keyFor(legacyOwnerName));
        }
        boolean moved = false;
        for (java.util.Map.Entry<String, ?> entry : global.getAll().entrySet()) {
            String key = entry.getKey();
            if (!isDataKey(key)) {
                continue;
            }
            // 旧库归属只搬给归属人自己。否则 A 退出后 B 首次登录，
            // 会把 A 的旧库归属写到 B 的账号文件里。
            if ((KEY_LEDGER_OWNER_UID.equals(key) || KEY_LEDGER_OWNER_NAME.equals(key))
                    && !copyLegacyOwner) {
                continue;
            }
            Object value = entry.getValue();
            if (value instanceof String) {
                toData.putString(key, (String) value);
            } else if (value instanceof Integer) {
                toData.putInt(key, (Integer) value);
            } else if (value instanceof Long) {
                toData.putLong(key, (Long) value);
            } else if (value instanceof Boolean) {
                toData.putBoolean(key, (Boolean) value);
            } else if (value instanceof Float) {
                toData.putFloat(key, (Float) value);
            } else {
                continue;
            }
            fromGlobal.remove(key);
            moved = true;
        }
        if (moved) {
            if (copyLegacyOwner) {
                // 归属人自己拿到了 owner 字段；全局再留一个作用域标记，
                // 后续 B 登录时 DbHelper 才知道旧库已经被 A 领走。
                fromGlobal.putString(KEY_LEGACY_OWNER_SCOPE, scope);
            }
            toData.apply();
            fromGlobal.apply();
        }
    }

    private static boolean isDataKey(String key) {
        if (key == null) {
            return false;
        }
        return key.startsWith(KEY_BUDGET_PREFIX)
                || key.startsWith(KEY_CUSTOM_PREFIX)
                || key.startsWith(KEY_CAT_META_PREFIX)
                || key.startsWith(KEY_SETTING_TS_PREFIX)
                || key.startsWith("last_stats_")
                || key.equals(KEY_REMINDER_ENABLED)
                || key.equals(KEY_REMINDER_HOUR)
                || key.equals(KEY_REMINDER_MINUTE)
                || key.equals(KEY_MONTHLY_JOB)
                || key.equals(KEY_LEDGER_OWNER_UID)
                || key.equals(KEY_LEDGER_OWNER_NAME)
                || key.equals("bill_order")
                || key.equals("notify_listener_connected")
                || key.equals("notify_sample_capture")
                || key.startsWith("screenshot_")
                || key.startsWith("cloud_last_sync");
    }

    // ---------------- 本地账本作用域 ----------------

    /** 当前账号的稳定数据库作用域；未登录返回空串。 */
    public String getDbScopeKey() {
        return LedgerDbScope.keyFor(getUsername());
    }

    /** 旧版单库归属的作用域；空串表示还没有账号领取。 */
    public String getPrimaryDbScope() {
        return global.getString(KEY_DB_PRIMARY_SCOPE, "");
    }

    /**
     * 旧版单库是否明确属于另一个账号。用于阻止 B 首次登录时把 A 的旧库认领走。
     * 只认用户名；旧版本如果只写了 uid 没有用户名，无法可靠判断，仍按首次领取处理。
     */
    public boolean isLegacyLedgerOwnedByOther() {
        String markedScope = global.getString(KEY_LEGACY_OWNER_SCOPE, "");
        if (!markedScope.isEmpty()) {
            return !markedScope.equals(getDbScopeKey());
        }
        String legacyOwner = global.getString(KEY_LEDGER_OWNER_NAME, "");
        if (legacyOwner.isEmpty()) {
            // 旧版本只写过 uid：在线时按 uid 判断；离线无法确认归属，
            // 宁可让当前账号用自己的新库，也不要把旧库交出去。
            long ownerUid = global.getLong(KEY_LEDGER_OWNER_UID, 0L);
            return ownerUid > 0L && getCloudUserId() != ownerUid;
        }
        return !legacyOwner.equalsIgnoreCase(getUsername().trim());
    }

    /**
     * 让当前账号领取旧版单库。已有归属时绝不覆盖；返回最终归属是否就是当前作用域。
     */
    public synchronized boolean claimPrimaryDbScope(String scope) {
        if (scope == null || scope.isEmpty()) {
            return false;
        }
        String current = getPrimaryDbScope();
        if (current.isEmpty()) {
            global.edit().putString(KEY_DB_PRIMARY_SCOPE, scope).apply();
            return true;
        }
        return current.equals(scope);
    }

    /** 登录/注册成功后调用：第一个登录的账号接管旧库，后续账号各自建库。 */
    private void ensureDbScope() {
        String scope = getDbScopeKey();
        if (!scope.isEmpty() && !isLegacyLedgerOwnedByOther()) {
            claimPrimaryDbScope(scope);
        }
    }

    // ---------------- 账号 ----------------

    private String key(String username, String suffix) {
        return KEY_ACCOUNT_PREFIX + username.trim().toLowerCase(Locale.ROOT) + suffix;
    }

    /** 该用户名是否已注册（本机） */
    public boolean hasAccount(String username) {
        return global.contains(key(username, KEY_HASH_SUFFIX));
    }

    /**
     * 注册新账号：用户名已存在则拒绝，成功则直接记为已登录。
     */
    public Result register(String username, String password) {
        if (hasAccount(username)) {
            return Result.USER_EXISTS;
        }
        String salt = PasswordUtils.newSalt();
        String hash = PasswordUtils.hash(password, salt);
        global.edit()
                .putString(key(username, KEY_SALT_SUFFIX), salt)
                .putString(key(username, KEY_HASH_SUFFIX), hash)
                .putString(KEY_CURRENT_USER, username.trim())
                .apply();
        ensureDbScope();
        return Result.OK;
    }

    /**
     * 登录：先用账号是否存在区分"没注册"和"密码错"，便于界面给出准确提示。
     * <p>
     * 老账号的哈希是单轮 SHA-256，校验通过后立刻用 PBKDF2 重算并覆盖，
     * 实现「下次登录成功时自动升级」的平滑迁移——用户无感，也不用强制重设密码。
     */
    public Result login(String username, String password) {
        if (!hasAccount(username)) {
            return Result.NO_SUCH_USER;
        }
        String salt = global.getString(key(username, KEY_SALT_SUFFIX), null);
        String hash = global.getString(key(username, KEY_HASH_SUFFIX), null);
        PasswordUtils.Match match = PasswordUtils.verify(password, salt, hash);
        if (match == PasswordUtils.Match.FAIL) {
            return Result.WRONG_PASSWORD;
        }
        SharedPreferences.Editor editor = global.edit()
                .putString(KEY_CURRENT_USER, username.trim())
                // 能走到离线登录，说明云端令牌已经失效；必须清掉残留的 cloud uid，
                // 否则 canAccessLocalLedger() 会把新登录的本地账号误认成上一个云账号。
                .remove(KEY_CLOUD_TOKEN)
                .remove(KEY_CLOUD_UID)
                .remove(KEY_CLOUD_EXPIRES);
        // 同步游标属于账号数据，清当前账号文件；不能拿旧账号的 since 继续拉。
        sp.edit()
                .remove(KEY_LAST_SYNC)
                .remove(KEY_LAST_SYNC_AT)
                .remove(KEY_LAST_SYNC_ERROR)
                .apply();
        if (match == PasswordUtils.Match.OK_LEGACY) {
            // 换新盐重算：旧盐已经随老哈希一起泄露过（如果泄露了的话），复用没有意义
            String newSalt = PasswordUtils.newSalt();
            editor.putString(key(username, KEY_SALT_SUFFIX), newSalt)
                    .putString(key(username, KEY_HASH_SUFFIX),
                            PasswordUtils.hash(password, newSalt));
        }
        editor.apply();
        ensureDbScope();
        return Result.OK;
    }

    /**
     * 是否已登录：本机有账号，或持有一个未过期的云端令牌。
     * 云端令牌 30 天有效，没网时也能进自己的账本。
     */
    public boolean isLoggedIn() {
        String user = getUsername();
        if (user.isEmpty()) {
            return false;
        }
        return hasAccount(user) || hasValidCloudToken();
    }

    /** 当前登录用户名，未登录返回空串 */
    public String getUsername() {
        return global.getString(KEY_CURRENT_USER, "");
    }

    /** 退出登录：清登录态与云端令牌，账号与账单都保留 */
    public void logout() {
        global.edit()
                .remove(KEY_CURRENT_USER)
                .remove(KEY_CLOUD_TOKEN)
                .remove(KEY_CLOUD_UID)
                .remove(KEY_CLOUD_EXPIRES)
                .apply();
        // since 是按账号算的增量游标，换账号后必须清掉，
        // 否则新账号第一次同步只会拉到「旧账号游标之后」的数据
        sp.edit()
                .remove(KEY_LAST_SYNC)
                .remove(KEY_LAST_SYNC_AT)
                .remove(KEY_LAST_SYNC_ERROR)
                .apply();
    }

    // ---------------- 云端账号 ----------------

    /**
     * 设备标识：装完 App 第一次用到时生成一个 UUID，之后一直不变。
     *
     * <p>服务端靠它区分「同一台手机重新登录」和「换了一台手机」：
     * 同设备重复登录只换掉自己那条令牌，不同设备各留各的，
     * 这样两台设备登录同一个账号不会互相顶下线。
     * 退出登录不清它，否则同一台手机退出再登会被当成新设备。
     */
    public String getDeviceId() {
        String id = global.getString(KEY_DEVICE_ID, "");
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString().replace("-", "");
            global.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }

    /** 云端登录/注册成功后落地：令牌 + 当前用户。令牌只存本机，不上传、不打日志 */
    public void saveCloudSession(long userId, String username, String token, long expiresAt) {
        String stored = SecureTokenStore.encrypt(appContext, token);
        if (stored == null || stored.isEmpty()) {
            // Keystore 不可用（极老设备/系统异常）时才退回明文，至少保证登录可用。
            stored = token;
        }
        global.edit()
                .putString(KEY_CURRENT_USER, username.trim())
                .putString(KEY_CLOUD_TOKEN, stored)
                .putLong(KEY_CLOUD_UID, userId)
                .putLong(KEY_CLOUD_EXPIRES, expiresAt)
                .apply();
        ensureDbScope();
    }

    public String getCloudToken() {
        String stored = global.getString(KEY_CLOUD_TOKEN, "");
        if (stored == null || stored.isEmpty()) {
            return "";
        }
        if (SecureTokenStore.isEncrypted(stored)) {
            String plain = SecureTokenStore.decrypt(appContext, stored);
            return plain == null ? "" : plain;
        }
        // 升级前存的明文令牌：本次读出来继续用，同时尝试原地加密，避免一直留明文。
        String encrypted = SecureTokenStore.encrypt(appContext, stored);
        if (encrypted != null && !encrypted.isEmpty()) {
            global.edit().putString(KEY_CLOUD_TOKEN, encrypted).apply();
        }
        return stored;
    }

    public long getCloudUserId() {
        return global.getLong(KEY_CLOUD_UID, 0L);
    }

    /**
     * 将当前本地账本绑定到第一个使用它的云账号。绑定不可被普通退出登录清除。
     * 旧版本尚未绑定的本地账本会在首次同步时归属当前账号；后续其他账号不能同步这份账本。
     * 若用户确实要迁移数据，应提供显式导出/导入流程，而不是在登录时自动跨账号上传。
     */
    public synchronized boolean claimOrVerifyLedgerOwner(long cloudUserId) {
        return claimOrVerifyLedgerOwner(cloudUserId, null);
    }

    /**
     * 绑定/校验本地账本归属。首次绑定同时记下用户名，供离线登录时识别原账号。
     * 只有 cloud uid 对应的账号才能绑定；已有归属不会被后来账号覆盖。
     */
    public synchronized boolean claimOrVerifyLedgerOwner(long cloudUserId, String username) {
        if (cloudUserId <= 0L) {
            return false;
        }
        long owner = sp.getLong(KEY_LEDGER_OWNER_UID, 0L);
        String name = username == null ? "" : username.trim();
        if (owner == 0L) {
            SharedPreferences.Editor editor = sp.edit()
                    .putLong(KEY_LEDGER_OWNER_UID, cloudUserId);
            if (!name.isEmpty()) {
                editor.putString(KEY_LEDGER_OWNER_NAME, name);
            }
            return editor.commit();
        }
        if (owner == cloudUserId && !name.isEmpty()
                && sp.getString(KEY_LEDGER_OWNER_NAME, "").isEmpty()) {
            // 兼容只写过 uid 的旧版本：补一次用户名，不改变归属。
            sp.edit().putString(KEY_LEDGER_OWNER_NAME, name).apply();
        }
        return owner == cloudUserId;
    }

    public long getLedgerOwnerUid() {
        return sp.getLong(KEY_LEDGER_OWNER_UID, 0L);
    }

    public String getLedgerOwnerName() {
        return sp.getString(KEY_LEDGER_OWNER_NAME, "");
    }

    /** 当前登录态是否允许打开这份本地账本（含原账号的离线登录）。 */
    public boolean canAccessLocalLedger() {
        long ownerUid = getLedgerOwnerUid();
        long currentUid = getCloudUserId();
        // 旧版本可能只写过 uid，没有写用户名；在线进入时顺手补齐，
        // 否则令牌过期后原账号离线登录会被误挡。
        if (ownerUid > 0L && ownerUid == currentUid && getLedgerOwnerName().isEmpty()) {
            String currentName = getUsername();
            if (!currentName.isEmpty()) {
                sp.edit().putString(KEY_LEDGER_OWNER_NAME, currentName.trim()).apply();
            }
        }
        return LedgerAccessPolicy.canAccess(getLedgerOwnerUid(), getLedgerOwnerName(),
                getCloudUserId(), getUsername());
    }

    /** 令牌存在且未过期；过期后需要联网重新登录换新令牌 */
    public boolean hasValidCloudToken() {
        return !getCloudToken().isEmpty()
                && global.getLong(KEY_CLOUD_EXPIRES, 0L) > System.currentTimeMillis();
    }

    // ---------------- 预算 ----------------

    /** 预算最后修改时间，云同步按月份比较 */
    private static final String KEY_BUDGET_TS_PREFIX = "budget_ts_";

    /** 单位：分，未设置返回 0 */
    public long getBudget(String ym) {
        return sp.getLong(KEY_BUDGET_PREFIX + ym, 0L);
    }

    public void setBudget(String ym, long fen) {
        sp.edit()
                .putLong(KEY_BUDGET_PREFIX + ym, fen)
                .putLong(KEY_BUDGET_TS_PREFIX + ym, System.currentTimeMillis())
                .apply();
    }

    public static final class BudgetEntry {
        public String ym;
        public long amount;
        public long updatedAt;
    }

    /** 所有设置过的月份，包括 amount=0 的「已清除」预算。 */
    public List<BudgetEntry> getBudgetSyncEntries() {
        List<BudgetEntry> out = new ArrayList<>();
        for (String key : sp.getAll().keySet()) {
            if (!key.startsWith(KEY_BUDGET_PREFIX) || key.startsWith(KEY_BUDGET_TS_PREFIX)) {
                continue;
            }
            String ym = key.substring(KEY_BUDGET_PREFIX.length());
            if (ym.isEmpty()) {
                continue;
            }
            BudgetEntry e = new BudgetEntry();
            e.ym = ym;
            e.amount = sp.getLong(key, 0L);
            e.updatedAt = sp.getLong(KEY_BUDGET_TS_PREFIX + ym, 0L);
            out.add(e);
        }
        return out;
    }

    /** 应用服务端预算；返回实际变化的条数。 */
    public synchronized int applyRemoteBudgets(List<BudgetEntry> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        int changed = 0;
        for (BudgetEntry e : remote) {
            if (e == null || e.ym == null || !e.ym.matches("\\d{4}-\\d{2}") || e.amount < 0) {
                continue;
            }
            long localTs = sp.getLong(KEY_BUDGET_TS_PREFIX + e.ym, 0L);
            if (e.updatedAt < localTs) {
                continue;
            }
            sp.edit()
                    .putLong(KEY_BUDGET_PREFIX + e.ym, e.amount)
                    .putLong(KEY_BUDGET_TS_PREFIX + e.ym, e.updatedAt)
                    .apply();
            changed++;
        }
        return changed;
    }

    // ---------------- 自定义分类 ----------------

    private static final String KEY_CUSTOM_PREFIX = "custom_cat_";
    /** 自定义分类的同步元数据：name -> {u:updatedAt,d:deleted} */
    private static final String KEY_CAT_META_PREFIX = "cat_meta_";

    /** 分类名长度上限，与 sheet_input.xml 的 android:maxLength 保持一致 */
    public static final int CATEGORY_NAME_MAX_LENGTH = 6;

    /**
     * 校验分类名，通过返回 null，有问题返回错误码。
     * <p>
     * 原来只在布局里靠 {@code android:maxLength="6"} 限制，Java 侧完全不校验
     * （{@code MAX_NAME_LENGTH} 常量与 {@code InputFilter} import 都是死代码），
     * 换个入口（预填、导入、其它页面写 Prefs）就能写进任意长度。
     * 更要紧的是换行符：存储格式用 {@code \n} 拼接、用 {@code \n} 切分，
     * 名字里带换行会让下次读取把一个分类拆成两个。
     *
     * @return {@code null} 表示合法；否则是 {@link CategoryNameError} 之一
     */
    public static CategoryNameError checkCategoryName(String name) {
        if (name == null || name.trim().isEmpty()) {
            return CategoryNameError.EMPTY;
        }
        String trimmed = name.trim();
        if (trimmed.length() > CATEGORY_NAME_MAX_LENGTH) {
            return CategoryNameError.TOO_LONG;
        }
        // 换行/回车会破坏 \n 分隔的存储格式；逗号是 CSV 分隔符，导出时会被加引号但
        // 导入回来时容易错列，一并禁掉更省事
        if (trimmed.indexOf('\n') >= 0 || trimmed.indexOf('\r') >= 0
                || trimmed.indexOf(',') >= 0 || trimmed.indexOf('，') >= 0) {
            return CategoryNameError.ILLEGAL_CHAR;
        }
        return null;
    }

    /** 分类名校验的错误类型 */
    public enum CategoryNameError {
        EMPTY,
        TOO_LONG,
        ILLEGAL_CHAR
    }

    /** 自定义分类名列表；0 支出，1 收入 */
    public java.util.List<String> getCustomCategories(int type) {
        String raw = sp.getString(KEY_CUSTOM_PREFIX + type, "");
        java.util.List<String> list = new java.util.ArrayList<>();
        if (raw == null || raw.isEmpty()) {
            return list;
        }
        for (String s : raw.split("\n")) {
            if (!s.trim().isEmpty()) {
                list.add(s.trim());
            }
        }
        return list;
    }

    /**
     * 写自定义分类。
     * <p>
     * 这里做最后一道过滤：任何含换行/逗号或超长的名字直接丢弃，不写进存储。
     * 正常入口（分类管理页）已经在 UI 层校验过，这里防的是「脏数据一旦进库，
     * 下次读取就会把一个分类拆成两个」——存储格式本身没有转义能力。
     */
    public void setCustomCategories(int type, java.util.List<String> names) {
        List<String> old = getCustomCategories(type);
        List<String> next = cleanCategoryNames(names);
        long now = System.currentTimeMillis();
        JSONObject meta = readJson(KEY_CAT_META_PREFIX + type);
        // 旧列表里没了的分类打墓碑；新列表里多出来的分类记新增时间。
        // 改名会自然形成「旧名墓碑 + 新名新增」，服务端不需要专门的 rename 接口。
        for (String name : old) {
            if (!next.contains(name)) {
                putCategoryMeta(meta, name, now, true);
            }
        }
        for (String name : next) {
            if (!old.contains(name)) {
                putCategoryMeta(meta, name, now, false);
            } else if (!meta.has(name)) {
                putCategoryMeta(meta, name, 0L, false);
            }
        }
        writeCustomCategoriesRaw(type, next);
        sp.edit().putString(KEY_CAT_META_PREFIX + type, meta.toString()).apply();
    }

    /** 分类同步条目：既包括当前分类，也包括已删除的墓碑。 */
    public static final class CategoryEntry {
        public int type;
        public String name;
        public long updatedAt;
        public boolean deleted;
    }

    /** 当前分类 + 墓碑，供同步客户端推送。 */
    public List<CategoryEntry> getCategorySyncEntries() {
        List<CategoryEntry> out = new ArrayList<>();
        for (int type : new int[]{com.jzteam.ledger.db.Bill.TYPE_EXPENSE,
                com.jzteam.ledger.db.Bill.TYPE_INCOME}) {
            List<String> current = getCustomCategories(type);
            JSONObject meta = readJson(KEY_CAT_META_PREFIX + type);
            for (String name : current) {
                JSONObject o = meta.optJSONObject(name);
                CategoryEntry e = new CategoryEntry();
                e.type = type;
                e.name = name;
                e.updatedAt = o == null ? 0L : o.optLong("u", 0L);
                e.deleted = false;
                out.add(e);
            }
            java.util.Iterator<String> keys = meta.keys();
            while (keys.hasNext()) {
                String name = keys.next();
                if (current.contains(name)) {
                    continue;
                }
                JSONObject o = meta.optJSONObject(name);
                if (o == null || !o.optBoolean("d", false)) {
                    continue;
                }
                CategoryEntry e = new CategoryEntry();
                e.type = type;
                e.name = name;
                e.updatedAt = o.optLong("u", 0L);
                e.deleted = true;
                out.add(e);
            }
        }
        return out;
    }

    /**
     * 应用服务端分类。服务端删除的分类只从当前列表移除，不物理删历史账单；
     * 返回实际变化的条数，供同步界面提示刷新。
     */
    public synchronized int applyRemoteCategories(List<CategoryEntry> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        int changed = 0;
        for (int type : new int[]{com.jzteam.ledger.db.Bill.TYPE_EXPENSE,
                com.jzteam.ledger.db.Bill.TYPE_INCOME}) {
            List<String> current = getCustomCategories(type);
            JSONObject meta = readJson(KEY_CAT_META_PREFIX + type);
            boolean dirty = false;
            for (CategoryEntry e : remote) {
                if (e == null || e.type != type || checkCategoryName(e.name) != null) {
                    continue;
                }
                JSONObject local = meta.optJSONObject(e.name);
                long localTs = local == null ? 0L : local.optLong("u", 0L);
                if (e.updatedAt < localTs) {
                    continue;
                }
                putCategoryMeta(meta, e.name, e.updatedAt, e.deleted);
                if (e.deleted) {
                    current.remove(e.name);
                } else if (!current.contains(e.name)) {
                    current.add(e.name);
                }
                changed++;
                dirty = true;
            }
            if (dirty) {
                writeCustomCategoriesRaw(type, current);
                sp.edit().putString(KEY_CAT_META_PREFIX + type, meta.toString()).apply();
            }
        }
        return changed;
    }

    private List<String> cleanCategoryNames(List<String> names) {
        List<String> out = new ArrayList<>();
        if (names == null) {
            return out;
        }
        for (String s : names) {
            if (s == null || checkCategoryName(s) != null) {
                continue;
            }
            String trimmed = s.trim();
            if (!out.contains(trimmed)) {
                out.add(trimmed);
            }
        }
        return out;
    }

    private void writeCustomCategoriesRaw(int type, List<String> names) {
        StringBuilder sb = new StringBuilder();
        for (String s : names) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(s);
        }
        sp.edit().putString(KEY_CUSTOM_PREFIX + type, sb.toString()).apply();
    }

    private JSONObject readJson(String key) {
        try {
            String raw = sp.getString(key, "");
            return raw == null || raw.isEmpty() ? new JSONObject() : new JSONObject(raw);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private void putCategoryMeta(JSONObject meta, String name, long updatedAt, boolean deleted) {
        try {
            JSONObject o = new JSONObject();
            o.put("u", updatedAt);
            o.put("d", deleted);
            meta.put(name, o);
        } catch (Exception ignored) {
        }
    }

    // ---------------- 外观 ----------------

    // 深色模式改为跟随系统，不再保存手动开关。

    // ---------------- 每日提醒 ----------------

    public boolean isReminderEnabled() {
        return sp.getBoolean(KEY_REMINDER_ENABLED, false);
    }

    public int getReminderHour() {
        return sp.getInt(KEY_REMINDER_HOUR, DEFAULT_REMINDER_HOUR);
    }

    public int getReminderMinute() {
        return sp.getInt(KEY_REMINDER_MINUTE, DEFAULT_REMINDER_MINUTE);
    }

    /** 一次写入开关 + 时间，避免两次 apply 之间出现「开了但时间是旧的」的中间态 */
    public void setReminder(boolean enabled, int hour, int minute) {
        long now = System.currentTimeMillis();
        sp.edit()
                .putBoolean(KEY_REMINDER_ENABLED, enabled)
                .putInt(KEY_REMINDER_HOUR, hour)
                .putInt(KEY_REMINDER_MINUTE, minute)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_REMINDER_ENABLED, now)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_REMINDER_HOUR, now)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_REMINDER_MINUTE, now)
                .apply();
    }

    public void setReminderEnabled(boolean enabled) {
        long now = System.currentTimeMillis();
        sp.edit()
                .putBoolean(KEY_REMINDER_ENABLED, enabled)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_REMINDER_ENABLED, now)
                .apply();
    }

    // ---------------- 每月 1 号自动统计 ----------------

    public boolean isMonthlyJobEnabled() {
        return sp.getBoolean(KEY_MONTHLY_JOB, false);
    }

    public void setMonthlyJobEnabled(boolean enabled) {
        sp.edit()
                .putBoolean(KEY_MONTHLY_JOB, enabled)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_MONTHLY_JOB, System.currentTimeMillis())
                .apply();
    }

    // ---------------- 通知监听 ----------------

    private static final String KEY_NOTIFY_CONNECTED = "notify_listener_connected";

    /** 通知样本采集开关：仅 debug 包可见，默认关闭（见 NotifySampleLog 的隐私说明） */
    private static final String KEY_NOTIFY_SAMPLE = "notify_sample_capture";

    // ---------------- 账单列表排序 ----------------

    public static final String KEY_BILL_ORDER = "bill_order";

    /** 首页列表与分类账单共用的排序，默认日期倒序 */
    public int getBillOrder() {
        return sp.getInt(KEY_BILL_ORDER, com.jzteam.ledger.db.BillDao.ORDER_DATE_DESC);
    }

    public void setBillOrder(int order) {
        sp.edit()
                .putInt(KEY_BILL_ORDER, order)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_BILL_ORDER, System.currentTimeMillis())
                .apply();
    }

    /**
     * 通知监听服务是否真的连上过。
     * <p>
     * 「通知使用权」有没有开，最权威的是系统设置里的那个列表；但部分 ROM 上
     * 读出来是空的（授权了却显示未开启）。这时候以服务自己的连接状态为准——
     * 系统只会在用户授权后才绑定 {@code PayNotificationService}，
     * 能连上就说明授权确实生效了。
     */
    public void setNotifyListenerConnected(boolean connected) {
        sp.edit().putBoolean(KEY_NOTIFY_CONNECTED, connected).apply();
    }

    public boolean isNotifyListenerConnected() {
        return sp.getBoolean(KEY_NOTIFY_CONNECTED, false);
    }

    public boolean isNotifySampleCapture() {
        return sp.getBoolean(KEY_NOTIFY_SAMPLE, false);
    }

    public void setNotifySampleCapture(boolean on) {
        sp.edit().putBoolean(KEY_NOTIFY_SAMPLE, on).apply();
    }

    // ---------------- 截图记账 ----------------

    public static final String KEY_SCREENSHOT_ENABLED = "screenshot_enabled";
    /**
     * 已经扫描到的相册最大 ID。只存这个游标，重启后接着扫新图，
     * 不再把最近一小时的历史截图全部重新 OCR 一遍。
     */
    private static final String KEY_SCREENSHOT_CURSOR = "screenshot_last_max_id";

    /** 截图自动记账开关，默认关闭：必须先由用户授予相册权限并明确打开 */
    public boolean isScreenshotEnabled() {
        return sp.getBoolean(KEY_SCREENSHOT_ENABLED, false);
    }

    public void setScreenshotEnabled(boolean enabled) {
        sp.edit()
                .putBoolean(KEY_SCREENSHOT_ENABLED, enabled)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_SCREENSHOT_ENABLED, System.currentTimeMillis())
                .apply();
    }

    // ---------------- 无障碍读屏（默认关闭，需用户单独同意） ----------------

    /** 用户是否已经读过风险说明并明确同意开启无障碍通道 */
    private static final String KEY_A11Y_CONSENTED = "a11y_consented";
    /** 用户是否保持开启；系统授权是另一个条件，两者都满足才读取 */
    private static final String KEY_A11Y_ENABLED = "a11y_enabled";
    private static final String KEY_A11Y_LAST_EVENT = "a11y_last_event_at";
    private static final String KEY_A11Y_LAST_POSTED = "a11y_last_posted_at";

    /**
     * 无障碍通道开关，默认关闭。
     * <p>
     * 这里存的是「用户意愿」，不等于真的在跑：服务每次收到事件还要检查
     * 系统无障碍授权是否仍然存在。任何一边关掉，都必须立刻停止读取。
     */
    public boolean isA11yEnabled() {
        return sp.getBoolean(KEY_A11Y_ENABLED, false);
    }

    public void setA11yEnabled(boolean enabled) {
        sp.edit()
                .putBoolean(KEY_A11Y_ENABLED, enabled)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_A11Y_ENABLED, System.currentTimeMillis())
                .apply();
    }

    public boolean hasA11yConsent() {
        return sp.getBoolean(KEY_A11Y_CONSENTED, false);
    }

    public void setA11yConsent(boolean consented) {
        sp.edit().putBoolean(KEY_A11Y_CONSENTED, consented).apply();
    }

    /** 最近一次读到支付结果页的时间（不代表入账成功） */
    public void markA11yEvent() {
        sp.edit().putLong(KEY_A11Y_LAST_EVENT, System.currentTimeMillis()).apply();
    }

    public long getA11yLastEventAt() {
        return sp.getLong(KEY_A11Y_LAST_EVENT, 0L);
    }

    public void markA11yPosted() {
        sp.edit().putLong(KEY_A11Y_LAST_POSTED, System.currentTimeMillis()).apply();
    }

    public long getA11yLastPostedAt() {
        return sp.getLong(KEY_A11Y_LAST_POSTED, 0L);
    }

    /** 没有游标时返回 -1，表示下次启动需要补扫最近一段时间的截图 */
    public long getScreenshotLastMaxId() {
        return sp.getLong(KEY_SCREENSHOT_CURSOR, -1L);
    }

    public void setScreenshotLastMaxId(long mediaId) {
        if (mediaId >= 0) {
            sp.edit().putLong(KEY_SCREENSHOT_CURSOR, mediaId).apply();
        }
    }

    // ---------------- 设置同步 ----------------

    public static final class SettingEntry {
        public String key;
        public String value;
        public long updatedAt;
    }

    /** 只导出需要跨设备同步且本机确实设置过的 key，未设置时让服务端值胜出。 */
    public List<SettingEntry> getSettingSyncEntries() {
        List<SettingEntry> out = new ArrayList<>();
        java.util.Map<String, ?> all = sp.getAll();
        for (String key : SYNC_SETTING_KEYS) {
            if (!all.containsKey(key)) {
                continue;
            }
            Object raw = all.get(key);
            SettingEntry e = new SettingEntry();
            e.key = key;
            if (raw instanceof Boolean) {
                e.value = ((Boolean) raw) ? "1" : "0";
            } else {
                e.value = String.valueOf(raw);
            }
            e.updatedAt = sp.getLong(KEY_SETTING_TS_PREFIX + key, 0L);
            out.add(e);
        }
        return out;
    }

    /** 应用服务端设置；返回实际变化的条数。 */
    public synchronized int applyRemoteSettings(List<SettingEntry> remote) {
        if (remote == null || remote.isEmpty()) {
            return 0;
        }
        int changed = 0;
        for (SettingEntry e : remote) {
            if (e == null || !isSyncSettingKey(e.key)
                    || e.value == null || e.value.length() > 200) {
                continue;
            }
            long localTs = sp.getLong(KEY_SETTING_TS_PREFIX + e.key, 0L);
            if (e.updatedAt < localTs) {
                continue;
            }
            if (!applySettingRaw(e.key, e.value)) {
                continue;
            }
            sp.edit().putLong(KEY_SETTING_TS_PREFIX + e.key, e.updatedAt).apply();
            changed++;
        }
        return changed;
    }

    private boolean isSyncSettingKey(String key) {
        if (key == null) {
            return false;
        }
        for (String k : SYNC_SETTING_KEYS) {
            if (k.equals(key)) {
                return true;
            }
        }
        return false;
    }

    private boolean applySettingRaw(String key, String value) {
        try {
            switch (key) {
                case "reminder_enabled":
                case "screenshot_enabled":
                case "monthly_stats_job":
                    sp.edit().putBoolean(key, parseBool(value)).apply();
                    return true;
                case "reminder_hour": {
                    int v = Integer.parseInt(value);
                    if (v < 0 || v > 23) return false;
                    sp.edit().putInt(key, v).apply();
                    return true;
                }
                case "reminder_minute": {
                    int v = Integer.parseInt(value);
                    if (v < 0 || v > 59) return false;
                    sp.edit().putInt(key, v).apply();
                    return true;
                }
                case "bill_order": {
                    int v = Integer.parseInt(value);
                    if (v < 0 || v > 3) return false;
                    sp.edit().putInt(key, v).apply();
                    return true;
                }
                case "mascot_talk":
                    sp.edit().putBoolean(key, parseBool(value)).apply();
                    return true;
                case "weather_city_name":
                case "weather_city_lat":
                case "weather_city_lon": {
                    // 城市名和经纬度都是字符串；经纬度必须是合法数字，宁可不同步也不写坏值
                    if ("weather_city_name".equals(key)) {
                        if (value.isEmpty() || value.length() > 20) {
                            return false;
                        }
                    } else {
                        try {
                            double d = Double.parseDouble(value.trim());
                            if (Double.isNaN(d) || Double.isInfinite(d)) {
                                return false;
                            }
                        } catch (NumberFormatException e) {
                            return false;
                        }
                    }
                    sp.edit().putString(key, value).apply();
                    return true;
                }
                default:
                    return false;
            }
        } catch (Exception e) {
            return false;
        }
    }

    private boolean parseBool(String value) {
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }

    // ---------------- 云同步 ----------------

    /** 上次同步拿到的 serverTime，下次作为 since 回传；换账号时必须清掉 */
    private static final String KEY_LAST_SYNC = "cloud_last_sync";
    /** 上次同步完成的本地时间（毫秒），只用于界面显示与节流 */
    private static final String KEY_LAST_SYNC_AT = "cloud_last_sync_at";
    /** 上次同步失败原因，成功后清空 */
    private static final String KEY_LAST_SYNC_ERROR = "cloud_last_sync_error";

    public long getLastSync() {
        return sp.getLong(KEY_LAST_SYNC, 0L);
    }

    public void setLastSync(long serverTime) {
        sp.edit().putLong(KEY_LAST_SYNC, serverTime).apply();
    }

    public long getLastSyncAt() {
        return sp.getLong(KEY_LAST_SYNC_AT, 0L);
    }

    public void setLastSyncAt(long millis) {
        sp.edit().putLong(KEY_LAST_SYNC_AT, millis).apply();
    }

    public String getLastSyncError() {
        String s = sp.getString(KEY_LAST_SYNC_ERROR, "");
        return s == null ? "" : s;
    }

    public void setLastSyncError(String message) {
        sp.edit().putString(KEY_LAST_SYNC_ERROR, message == null ? "" : message).apply();
    }

    // ---------------- 天气城市（v2.1，跟着云同步走）----------------

    /** 手动选定的城市名；不申请定位，所以由用户在设置页自己选 */
    public static final String KEY_WEATHER_CITY_NAME = "weather_city_name";
    public static final String KEY_WEATHER_CITY_LAT = "weather_city_lat";
    public static final String KEY_WEATHER_CITY_LON = "weather_city_lon";

    /** 「小满的话」总开关：关掉后首页不再主动冒泡（跟着云同步走） */
    public static final String KEY_MASCOT_TALK = "mascot_talk";

    /** 手动选定的城市名；没选过返回 null，界面据此引导用户去选 */
    public String getWeatherCityName() {
        return sp.getString(KEY_WEATHER_CITY_NAME, null);
    }

    public double getWeatherCityLat() {
        return parseDouble(sp.getString(KEY_WEATHER_CITY_LAT, null));
    }

    public double getWeatherCityLon() {
        return parseDouble(sp.getString(KEY_WEATHER_CITY_LON, null));
    }

    private static double parseDouble(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** 用户在设置页选了城市：写本地 + 记修改时间，别的设备同步后也用这个城市 */
    public void setWeatherCity(String name, double lat, double lon) {
        String latText = String.valueOf(lat);
        String lonText = String.valueOf(lon);
        long now = System.currentTimeMillis();
        sp.edit()
                .putString(KEY_WEATHER_CITY_NAME, name)
                .putString(KEY_WEATHER_CITY_LAT, latText)
                .putString(KEY_WEATHER_CITY_LON, lonText)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_WEATHER_CITY_NAME, now)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_WEATHER_CITY_LAT, now)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_WEATHER_CITY_LON, now)
                .apply();
    }

    // ---------------- v2.1：小满与天气缓存 ----------------

    /** 「小满的话」默认开启；关掉后首页只保留被动响应，不再主动冒泡 */
    public boolean isMascotTalkEnabled() {
        return sp.getBoolean(KEY_MASCOT_TALK, true);
    }

    public void setMascotTalkEnabled(boolean enabled) {
        sp.edit()
                .putBoolean(KEY_MASCOT_TALK, enabled)
                .putLong(KEY_SETTING_TS_PREFIX + KEY_MASCOT_TALK, System.currentTimeMillis())
                .apply();
    }

    // 天气缓存、庆祝游标、冒泡计数都是「本机此刻的状态」，故意不在同步白名单里：
    // 换台设备同步过去只会把别人的缓存覆盖过来，没有任何意义。

    private static final String KEY_WEATHER_CACHE_CODE = "weather_cache_code";
    private static final String KEY_WEATHER_CACHE_TEMP = "weather_cache_temp";
    private static final String KEY_WEATHER_CACHE_AT = "weather_cache_at";

    public int getWeatherCacheCode() {
        return sp.getInt(KEY_WEATHER_CACHE_CODE, -1);
    }

    public double getWeatherCacheTemp() {
        return parseDouble(sp.getString(KEY_WEATHER_CACHE_TEMP, null));
    }

    public long getWeatherCacheAt() {
        return sp.getLong(KEY_WEATHER_CACHE_AT, 0L);
    }

    public void setWeatherCache(int code, double temp, long fetchedAt) {
        sp.edit()
                .putInt(KEY_WEATHER_CACHE_CODE, code)
                .putString(KEY_WEATHER_CACHE_TEMP, String.valueOf(temp))
                .putLong(KEY_WEATHER_CACHE_AT, fetchedAt)
                .apply();
    }

    private static final String KEY_LAST_SEEN_STAGE = "last_seen_stage";
    private static final String KEY_LAST_SEEN_BADGES = "last_seen_badge_count";

    /** 上次进首页时看到的成长阶段：涨了就在首页放庆祝动效 */
    public int getLastSeenStage() {
        return sp.getInt(KEY_LAST_SEEN_STAGE, 1);
    }

    public void setLastSeenStage(int stage) {
        sp.edit().putInt(KEY_LAST_SEEN_STAGE, stage).apply();
    }

    /** 上次进首页时看到的徽章数：涨了就提示「拿到新徽章」 */
    public int getLastSeenBadgeCount() {
        return sp.getInt(KEY_LAST_SEEN_BADGES, 0);
    }

    public void setLastSeenBadgeCount(int count) {
        sp.edit().putInt(KEY_LAST_SEEN_BADGES, count).apply();
    }

    private static final String KEY_BUBBLE_DAY = "mascot_bubble_day";
    private static final String KEY_BUBBLE_COUNT = "mascot_bubble_count";

    /** 今天已经主动冒泡几次（方案上限 2 次，跨天自动归零） */
    public int getBubbleCountToday(String today) {
        if (!today.equals(sp.getString(KEY_BUBBLE_DAY, ""))) {
            return 0;
        }
        return sp.getInt(KEY_BUBBLE_COUNT, 0);
    }

    public void bumpBubbleCount(String today) {
        int count = getBubbleCountToday(today) + 1;
        sp.edit().putString(KEY_BUBBLE_DAY, today).putInt(KEY_BUBBLE_COUNT, count).apply();
    }
}
