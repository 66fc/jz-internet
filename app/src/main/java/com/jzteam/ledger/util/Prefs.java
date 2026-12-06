package com.jzteam.ledger.util;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;
import java.util.UUID;

/**
 * 轻量设置存储：本地账号、云端登录态、每月预算、每日提醒的开关与时间。
 * <p>
 * 账号不是「输入什么就当什么」：注册时把密码用随机盐做 SHA-256 存哈希，
 * 登录时算一遍比对，SharedPreferences 里永远不会出现明文密码。
 * <p>
 * 预算按月份分开存（key = budget_2026-12），切月份自动切换；
 * 月度统计结果也用同一个文件存，key 见 {@code StatsStore}（last_stats_2026-12）。
 */
public class Prefs {

    /** 文件名对外可见，StatsStore 复用同一个文件，避免出现两份配置 */
    public static final String FILE = "xiaozhangben_prefs";

    // ---------------- 本地账号 ----------------
    /** 当前登录的用户名（仅用户名，不含任何凭据） */
    private static final String KEY_CURRENT_USER = "current_user";
    private static final String KEY_ACCOUNT_PREFIX = "account_";
    private static final String KEY_SALT_SUFFIX = "_salt";
    private static final String KEY_HASH_SUFFIX = "_hash";

    private static final String KEY_BUDGET_PREFIX = "budget_";

    // ---------------- 云端账号（登录令牌由服务端签发） ----------------
    private static final String KEY_CLOUD_TOKEN = "cloud_token";
    private static final String KEY_CLOUD_UID = "cloud_user_id";
    private static final String KEY_CLOUD_EXPIRES = "cloud_token_expires";
    /** 本机设备标识，服务端按它区分多设备，退出登录不清 */
    private static final String KEY_DEVICE_ID = "cloud_device_id";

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

    /** 注册 / 登录的结果，交给界面决定提示什么 */
    public enum Result {
        OK,
        USER_EXISTS,
        NO_SUCH_USER,
        WRONG_PASSWORD
    }

    private final SharedPreferences sp;

    public Prefs(Context context) {
        sp = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ---------------- 账号 ----------------

    private String key(String username, String suffix) {
        return KEY_ACCOUNT_PREFIX + username.trim().toLowerCase(Locale.ROOT) + suffix;
    }

    /** 该用户名是否已注册（本机） */
    public boolean hasAccount(String username) {
        return sp.contains(key(username, KEY_HASH_SUFFIX));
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
        sp.edit()
                .putString(key(username, KEY_SALT_SUFFIX), salt)
                .putString(key(username, KEY_HASH_SUFFIX), hash)
                .putString(KEY_CURRENT_USER, username.trim())
                .apply();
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
        String salt = sp.getString(key(username, KEY_SALT_SUFFIX), null);
        String hash = sp.getString(key(username, KEY_HASH_SUFFIX), null);
        PasswordUtils.Match match = PasswordUtils.verify(password, salt, hash);
        if (match == PasswordUtils.Match.FAIL) {
            return Result.WRONG_PASSWORD;
        }
        SharedPreferences.Editor editor = sp.edit()
                .putString(KEY_CURRENT_USER, username.trim());
        if (match == PasswordUtils.Match.OK_LEGACY) {
            // 换新盐重算：旧盐已经随老哈希一起泄露过（如果泄露了的话），复用没有意义
            String newSalt = PasswordUtils.newSalt();
            editor.putString(key(username, KEY_SALT_SUFFIX), newSalt)
                    .putString(key(username, KEY_HASH_SUFFIX),
                            PasswordUtils.hash(password, newSalt));
        }
        editor.apply();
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
        return sp.getString(KEY_CURRENT_USER, "");
    }

    /** 退出登录：清登录态与云端令牌，账号与账单都保留 */
    public void logout() {
        sp.edit()
                .remove(KEY_CURRENT_USER)
                .remove(KEY_CLOUD_TOKEN)
                .remove(KEY_CLOUD_UID)
                .remove(KEY_CLOUD_EXPIRES)
                // since 是按账号算的增量游标，换账号后必须清掉，
                // 否则新账号第一次同步只会拉到「旧账号游标之后」的数据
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
        String id = sp.getString(KEY_DEVICE_ID, "");
        if (id == null || id.isEmpty()) {
            id = UUID.randomUUID().toString().replace("-", "");
            sp.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }

    /** 云端登录/注册成功后落地：令牌 + 当前用户。令牌只存本机，不上传、不打日志 */
    public void saveCloudSession(long userId, String username, String token, long expiresAt) {
        sp.edit()
                .putString(KEY_CURRENT_USER, username.trim())
                .putString(KEY_CLOUD_TOKEN, token)
                .putLong(KEY_CLOUD_UID, userId)
                .putLong(KEY_CLOUD_EXPIRES, expiresAt)
                .apply();
    }

    public String getCloudToken() {
        return sp.getString(KEY_CLOUD_TOKEN, "");
    }

    public long getCloudUserId() {
        return sp.getLong(KEY_CLOUD_UID, 0L);
    }

    /** 令牌存在且未过期；过期后需要联网重新登录换新令牌 */
    public boolean hasValidCloudToken() {
        return !getCloudToken().isEmpty()
                && sp.getLong(KEY_CLOUD_EXPIRES, 0L) > System.currentTimeMillis();
    }

    // ---------------- 预算 ----------------

    /** 单位：分，未设置返回 0 */
    public long getBudget(String ym) {
        return sp.getLong(KEY_BUDGET_PREFIX + ym, 0L);
    }

    public void setBudget(String ym, long fen) {
        sp.edit().putLong(KEY_BUDGET_PREFIX + ym, fen).apply();
    }

    // ---------------- 自定义分类 ----------------

    private static final String KEY_CUSTOM_PREFIX = "custom_cat_";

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
        StringBuilder sb = new StringBuilder();
        for (String s : names) {
            if (s == null || checkCategoryName(s) != null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(s.trim());
        }
        sp.edit().putString(KEY_CUSTOM_PREFIX + type, sb.toString()).apply();
    }

    // ---------------- 外观 ----------------

    private static final String KEY_DARK_MODE = "dark_mode";

    /** 未设置过时跟随系统 */
    public boolean isDarkMode() {
        if (sp.contains(KEY_DARK_MODE)) {
            return sp.getBoolean(KEY_DARK_MODE, false);
        }
        int mode = sp.getInt("system_night", -1);
        if (mode != -1) {
            return mode == 1;
        }
        return false;
    }

    public void setDarkMode(boolean dark) {
        sp.edit().putBoolean(KEY_DARK_MODE, dark).apply();
    }

    /** 记录系统当前是否深色，作为首次进入 App 的默认值 */
    public void cacheSystemNight(boolean night) {
        sp.edit().putInt("system_night", night ? 1 : 0).apply();
    }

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
        sp.edit()
                .putBoolean(KEY_REMINDER_ENABLED, enabled)
                .putInt(KEY_REMINDER_HOUR, hour)
                .putInt(KEY_REMINDER_MINUTE, minute)
                .apply();
    }

    public void setReminderEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_REMINDER_ENABLED, enabled).apply();
    }

    // ---------------- 每月 1 号自动统计 ----------------

    public boolean isMonthlyJobEnabled() {
        return sp.getBoolean(KEY_MONTHLY_JOB, false);
    }

    public void setMonthlyJobEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_MONTHLY_JOB, enabled).apply();
    }

    // ---------------- 通知监听 ----------------

    private static final String KEY_NOTIFY_CONNECTED = "notify_listener_connected";

    /** 通知样本采集开关：仅 debug 包可见，默认关闭（见 NotifySampleLog 的隐私说明） */
    private static final String KEY_NOTIFY_SAMPLE = "notify_sample_capture";

    // ---------------- 账单列表排序 ----------------

    private static final String KEY_BILL_ORDER = "bill_order";

    /** 首页列表与分类账单共用的排序，默认日期倒序 */
    public int getBillOrder() {
        return sp.getInt(KEY_BILL_ORDER, com.jzteam.ledger.db.BillDao.ORDER_DATE_DESC);
    }

    public void setBillOrder(int order) {
        sp.edit().putInt(KEY_BILL_ORDER, order).apply();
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

    private static final String KEY_SCREENSHOT_ENABLED = "screenshot_enabled";

    /** 截图自动记账开关，默认关闭：必须先由用户授予相册权限并明确打开 */
    public boolean isScreenshotEnabled() {
        return sp.getBoolean(KEY_SCREENSHOT_ENABLED, false);
    }

    public void setScreenshotEnabled(boolean enabled) {
        sp.edit().putBoolean(KEY_SCREENSHOT_ENABLED, enabled).apply();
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
}
