package com.jzteam.ledger;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.view.accessibility.AccessibilityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;

import com.jzteam.ledger.accessibility.LedgerAccessibilityService;
import com.jzteam.ledger.auto.AutoConfig;
import com.jzteam.ledger.auto.NotifyEventStore;
import com.jzteam.ledger.auto.NotifySampleLog;
import com.jzteam.ledger.auto.WechatParser;
import com.jzteam.ledger.auto.AlipayParser;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.db.DbHelper;
import com.jzteam.ledger.screenshot.ScreenshotPayParser;
import com.jzteam.ledger.screenshot.ScreenshotProcessor;
import com.jzteam.ledger.screenshot.ScreenshotRouter;
import com.jzteam.ledger.service.PayNotificationService;
import com.jzteam.ledger.service.ScreenshotWatcher;
import com.jzteam.ledger.sync.SyncManager;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DbExecutor;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 自动记账状态页。
 * <p>
 * 只回答三个问题：现在能不能自动记？记进去了什么？哪些需要我处理？
 * 所有数据都来自本机（notify_event 与 bill 两张表），页面本身不联网。
 */
public class AutoAccountingActivity extends AppCompatActivity {

    private static final int REQ_SCREENSHOT_PERMISSION = 4101;
    private static final int REQ_PICK_SCREENSHOT = 4102;

    private Prefs prefs;
    private BillDao dao;
    private NotifyEventStore events;

    private TextView tvStateWechat;
    private TextView tvStateAlipay;
    private TextView tvLastNotify;
    private TextView tvLastPosted;
    private TextView tvPendingCount;
    private TextView tvUnreconCount;
    private TextView tvLastFailed;
    private TextView tvPendingEmpty;
    private LinearLayout llPending;

    private SwitchMaterial swScreenshot;
    private TextView tvScreenshotPermission;
    private TextView tvScreenshotLast;
    private boolean bindingScreenshotSwitch;

    private SwitchMaterial swA11y;
    private TextView tvA11yPermission;
    private TextView tvA11yLast;
    private LinearLayout llA11yReason;
    private TextView tvA11yReason;
    private boolean bindingA11ySwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_auto_accounting);
        prefs = new Prefs(this);
        dao = new BillDao(this);
        events = new NotifyEventStore(this);

        ImageButton back = findViewById(R.id.btn_back);
        back.setOnClickListener(v -> finish());
        // 未对账的数字点得进去，才有可能被真正处理掉
        findViewById(R.id.row_unrecon).setOnClickListener(v ->
                startActivity(new Intent(this, UnreconciledActivity.class)));
        tvStateWechat = findViewById(R.id.tv_state_wechat);
        tvStateAlipay = findViewById(R.id.tv_state_alipay);
        tvLastNotify = findViewById(R.id.tv_last_notify);
        tvLastPosted = findViewById(R.id.tv_last_posted);
        tvPendingCount = findViewById(R.id.tv_pending_count);
        tvUnreconCount = findViewById(R.id.tv_unrecon_count);
        tvLastFailed = findViewById(R.id.tv_last_failed);
        tvPendingEmpty = findViewById(R.id.tv_pending_empty);
        llPending = findViewById(R.id.ll_pending);

        bindScreenshotCard();
        bindA11yCard();
        findViewById(R.id.btn_open_settings).setOnClickListener(v -> openListenerSettings());
        bindSampleBox();
    }

    private void bindScreenshotCard() {
        swScreenshot = findViewById(R.id.sw_screenshot);
        tvScreenshotPermission = findViewById(R.id.tv_screenshot_permission);
        tvScreenshotLast = findViewById(R.id.tv_screenshot_last);
        swScreenshot.setOnCheckedChangeListener((button, checked) -> {
            if (bindingScreenshotSwitch) {
                return;
            }
            if (!checked) {
                prefs.setScreenshotEnabled(false);
                SyncManager.get(this).requestSync();
                ScreenshotWatcher.stop(this);
                refreshScreenshotCard();
                return;
            }
            if (hasScreenshotPermission()) {
                prefs.setScreenshotEnabled(true);
                SyncManager.get(this).requestSync();
                ScreenshotWatcher.start(this);
                refreshScreenshotCard();
            } else {
                requestScreenshotPermission();
            }
        });
        findViewById(R.id.tv_screenshot_manual).setOnClickListener(v -> pickScreenshot());
    }

    private void refreshScreenshotCard() {
        boolean enabled = prefs.isScreenshotEnabled();
        bindingScreenshotSwitch = true;
        swScreenshot.setChecked(enabled);
        bindingScreenshotSwitch = false;

        if (hasScreenshotPermission()) {
            tvScreenshotPermission.setText(R.string.screenshot_permission_allowed);
            tvScreenshotPermission.setTextColor(getColorCompat(R.color.v21_brand));
        } else if (hasPartialPhotoPermission()) {
            tvScreenshotPermission.setText(R.string.screenshot_permission_partial);
            tvScreenshotPermission.setTextColor(getColorCompat(R.color.v21_text_main));
        } else {
            tvScreenshotPermission.setText(R.string.screenshot_permission_denied);
            tvScreenshotPermission.setTextColor(getColorCompat(R.color.v21_expense));
        }

        long last = events.lastReceivedAt(ScreenshotPayParser.PKG);
        tvScreenshotLast.setText(last <= 0 ? getString(R.string.screenshot_none)
                : formatTime(last));

        // 权限被系统回收后，开关不能继续显示为「开」
        if (enabled && !hasScreenshotPermission() && !hasPartialPhotoPermission()) {
            prefs.setScreenshotEnabled(false);
            SyncManager.get(this).requestSync();
            ScreenshotWatcher.stop(this);
            bindingScreenshotSwitch = true;
            swScreenshot.setChecked(false);
            bindingScreenshotSwitch = false;
        }
    }

    // ---------------- 无障碍读屏（默认关闭） ----------------

    private void bindA11yCard() {
        swA11y = findViewById(R.id.sw_a11y);
        tvA11yPermission = findViewById(R.id.tv_a11y_permission);
        tvA11yLast = findViewById(R.id.tv_a11y_last);
        llA11yReason = findViewById(R.id.ll_a11y_reason);
        tvA11yReason = findViewById(R.id.tv_a11y_reason);
        swA11y.setOnCheckedChangeListener((button, checked) -> {
            if (bindingA11ySwitch) {
                return;
            }
            if (!checked) {
                // 关掉就是立刻停：pref 先落false，服务下一次事件第一行就会返回；
                // API 24+ 再把系统里的开关一起关掉，避免「App 关了系统还在跑」。
                prefs.setA11yEnabled(false);
                LedgerAccessibilityService.disableIfRunning();
                refreshA11yCard();
                return;
            }
            if (!prefs.hasA11yConsent()) {
                // 没读过风险说明就不算同意：先弹说明，用户点「我已了解」才真正打开
                showA11yConsentDialog();
                return;
            }
            prefs.setA11yEnabled(true);
            if (!isA11yServiceEnabled()) {
                Toast.makeText(this, R.string.a11y_enable_first, Toast.LENGTH_SHORT).show();
                openA11ySettings();
            }
            refreshA11yCard();
        });
        findViewById(R.id.tv_a11y_open).setOnClickListener(v -> openA11ySettings());
        findViewById(R.id.tv_a11y_manual).setOnClickListener(v -> showA11yConsentDialog());
        refreshA11yCard();
    }

    private void refreshA11yCard() {
        if (swA11y == null) {
            return;
        }
        boolean enabled = prefs.isA11yEnabled();
        boolean running = LedgerAccessibilityService.isRunning();
        boolean authorized = isA11yServiceEnabled();
        // 系统授权才是「真的开着」。服务进程有时会残留在后台，但系统已经把它从
        // 无障碍列表里移除（vivo 常见）；只看 isRunning 会误显示「已开启」。
        // 只有「服务在跑 + 最近真的识别到过交易」才把运行标记当作有效授权，
        // 兼容个别 ROM 读不到系统列表、但服务实际可用的情况。
        boolean recentlyWorked = prefs.getA11yLastEventAt() > 0
                && System.currentTimeMillis() - prefs.getA11yLastEventAt() < 10 * 60_000L;
        boolean systemOn = authorized || (running && recentlyWorked);
        boolean masterOn = isSystemA11yMasterEnabled();
        bindingA11ySwitch = true;
        swA11y.setChecked(enabled && systemOn);
        bindingA11ySwitch = false;

        if (systemOn && enabled) {
            tvA11yPermission.setText(R.string.a11y_permission_on);
            tvA11yPermission.setTextColor(getColorCompat(R.color.v21_brand));
        } else if (systemOn) {
            // 用户可能绕过 App 直接在系统设置里勾了「小账本」；这时系统权限已经给了，
            // 但还差 App 内这一次确认，不能直接显示为已开启。
            tvA11yPermission.setText(R.string.a11y_permission_pending);
            tvA11yPermission.setTextColor(getColorCompat(R.color.v21_brand));
        } else if (enabled) {
            // 用户在 App 里开过，系统权限却没了：这不是「没开」，而是被系统关掉/拦截了。
            // 状态必须说清楚，否则用户会以为自己没点到。
            tvA11yPermission.setText(R.string.a11y_permission_closed);
            tvA11yPermission.setTextColor(getColorCompat(R.color.v21_expense));
        } else {
            tvA11yPermission.setText(R.string.a11y_permission_off);
            tvA11yPermission.setTextColor(getColorCompat(R.color.v21_expense));
        }

        // 只有「用户想开、系统却没授权」才解释原因；用户自己没开时不打扰。
        String reason = enabled && !systemOn ? a11yUnavailableReason(masterOn, running) : null;
        if (llA11yReason != null && tvA11yReason != null) {
            if (reason == null || reason.isEmpty()) {
                llA11yReason.setVisibility(View.GONE);
            } else {
                tvA11yReason.setText(reason);
                llA11yReason.setVisibility(View.VISIBLE);
            }
        }

        long last = prefs.getA11yLastPostedAt();
        if (last <= 0) {
            last = prefs.getA11yLastEventAt();
        }
        tvA11yLast.setText(last <= 0 ? getString(R.string.a11y_none) : formatTime(last));
    }

    /** 系统无障碍总开关是否打开。
     *  {@link AccessibilityManager#isEnabled()} 在没有服务被勾选时也可能是 false，
     *  会把手动打开总开关、但还没勾选小账本的情况误判成「总开关被关」；这里直接读
     *  系统设置里的真实开关值，读不到再退回系统服务判断。 */
    private boolean isSystemA11yMasterEnabled() {
        try {
            return Settings.Secure.getInt(getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1;
        } catch (Exception ignored) {
            AccessibilityManager am =
                    (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
            return am == null || am.isEnabled();
        }
    }

    /**
     * 无障碍用不了的原因。
     * <p>
     * 不是所有 ROM 都会拦截第三方无障碍，但国内常见品牌（vivo/iQOO、OPPO/realme、
     * 小米/Redmi、华为/荣耀等）对后台服务限制更激进；这里按当前品牌给出更具体的说法，
     * 识别不到品牌时用通用说明，避免只点名单一厂商。
     */
    private String a11yUnavailableReason(boolean masterOn, boolean running) {
        // 总开关关掉、服务也没在跑：直接说总开关。
        // 服务还在跑但系统授权没了，说明是被系统移除/拦截，优先按品牌解释。
        if (!masterOn && !running) {
            return getString(R.string.a11y_reason_master_off);
        }
        if (isKnownA11yRestrictiveOem()) {
            String brand = a11yBrandName();
            if (!brand.isEmpty()) {
                return getString(R.string.a11y_reason_oem_current, brand);
            }
        }
        return getString(R.string.a11y_reason_oem_generic);
    }

    private boolean isKnownA11yRestrictiveOem() {
        String s = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase(Locale.ROOT);
        return s.contains("vivo") || s.contains("iqoo") || s.contains("oppo")
                || s.contains("realme") || s.contains("oneplus") || s.contains("xiaomi")
                || s.contains("redmi") || s.contains("huawei") || s.contains("honor")
                || s.contains("meizu");
    }

    /** 给用户看的品牌名，尽量用中文/官方写法；识别不到就返回系统原值 */
    private String a11yBrandName() {
        String raw = Build.MANUFACTURER;
        if (raw == null || raw.trim().isEmpty()) {
            raw = Build.BRAND;
        }
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.equalsIgnoreCase("vivo")) return "vivo";
        if (s.equalsIgnoreCase("iqoo")) return "iQOO";
        if (s.equalsIgnoreCase("oppo")) return "OPPO";
        if (s.equalsIgnoreCase("realme")) return "realme";
        if (s.equalsIgnoreCase("oneplus")) return "一加";
        if (s.equalsIgnoreCase("xiaomi")) return "小米";
        if (s.equalsIgnoreCase("redmi")) return "Redmi";
        if (s.equalsIgnoreCase("honor")) return "荣耀";
        if (s.equalsIgnoreCase("huawei")) return "华为";
        if (s.equalsIgnoreCase("meizu")) return "魅族";
        if (s.equalsIgnoreCase("samsung")) return "三星";
        return s;
    }

    private void showA11yConsentDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.a11y_consent_title)
                .setMessage(R.string.a11y_consent_message)
                .setNegativeButton(R.string.a11y_consent_cancel, (dialog, which) -> refreshA11yCard())
                .setPositiveButton(R.string.a11y_consent_agree, (dialog, which) -> {
                    prefs.setA11yConsent(true);
                    prefs.setA11yEnabled(true);
                    refreshA11yCard();
                    if (!isA11yServiceEnabled()) {
                        openA11ySettings();
                    }
                })
                .show();
    }

    private void openA11ySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.a11y_settings_missing, Toast.LENGTH_LONG).show();
        }
    }

    /** 系统里「小账本」的无障碍开关是否真的开着；与 App 内开关是两个独立条件 */
    private boolean isA11yServiceEnabled() {
        try {
            // 优先问 AccessibilityManager：vivo 等 ROM 会限制第三方读取 Secure 设置，
            // 只靠 ENABLED_ACCESSIBILITY_SERVICES 会出现「系统已开、页面显示未开启」。
            AccessibilityManager am = (AccessibilityManager) getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am != null) {
                List<AccessibilityServiceInfo> services =
                        am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                if (services != null) {
                    String cls = LedgerAccessibilityService.class.getName();
                    for (AccessibilityServiceInfo info : services) {
                        ResolveInfo ri = info.getResolveInfo();
                        if (ri == null || ri.serviceInfo == null) {
                            continue;
                        }
                        ComponentName cn = new ComponentName(ri.serviceInfo.packageName, ri.serviceInfo.name);
                        if (getPackageName().equals(cn.getPackageName()) && cls.equals(cn.getClassName())) {
                            return true;
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // 落到下面的设置读取兜底
        }
        try {
            String enabled = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) {
                return false;
            }
            String pkg = getPackageName();
            return enabled.contains(pkg + "/" + LedgerAccessibilityService.class.getName())
                    || enabled.contains(pkg + "/.accessibility.LedgerAccessibilityService");
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void requestScreenshotPermission() {
        String[] permissions;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions = new String[]{
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_EXTERNAL_STORAGE
            };
        } else {
            permissions = new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(permissions, REQ_SCREENSHOT_PERMISSION);
        } else {
            // API 21/22 的存储权限是安装时授予的，没有运行时弹窗；这里只刷新状态。
            refreshScreenshotCard();
        }
    }

    private boolean hasScreenshotPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED) {
                return true;
            }
        }
        // targetSdk 32 在 Android 13+ 仍可能走旧存储权限；两条都检查，避免误判
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Android 14 的「仅选择部分照片」：开关可以开，但服务只能看到用户选中的截图 */
    private boolean hasPartialPhotoPermission() {
        if (Build.VERSION.SDK_INT < 34) {
            return false;
        }
        return ContextCompat.checkSelfPermission(this,
                "android.permission.READ_MEDIA_VISUAL_USER_SELECTED")
                == PackageManager.PERMISSION_GRANTED;
    }

    private void pickScreenshot() {
        // Android 13 起优先用系统照片选择器：单个图片的读取授权由系统直接授予，
        // 不依赖「所有照片」权限，也不会出现选完图后后台线程没有权限读 URI。
        // 注意：先设 data 再 setType 会把 data 清掉，必须用 setDataAndType。
        Intent intent = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent = new Intent(MediaStore.ACTION_PICK_IMAGES);
            intent.setType("image/*");
        }
        if (intent == null) {
            intent = new Intent(Intent.ACTION_PICK);
            intent.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(intent, REQ_PICK_SCREENSHOT);
        } catch (RuntimeException e) {
            // 没有可用选择器时退回显式 data+type 的老写法，再失败才提示
            try {
                Intent legacy = new Intent(Intent.ACTION_PICK);
                legacy.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
                legacy.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(legacy, REQ_PICK_SCREENSHOT);
            } catch (RuntimeException e2) {
                Toast.makeText(this, R.string.screenshot_no_recent, Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_SCREENSHOT_PERMISSION) {
            return;
        }
        boolean granted = hasScreenshotPermission() || hasPartialPhotoPermission();
        prefs.setScreenshotEnabled(granted);
        SyncManager.get(this).requestSync();
        bindingScreenshotSwitch = true;
        swScreenshot.setChecked(granted);
        bindingScreenshotSwitch = false;
        if (granted) {
            ScreenshotWatcher.start(this);
        } else {
            Toast.makeText(this, R.string.screenshot_permission_required, Toast.LENGTH_SHORT).show();
        }
        refreshScreenshotCard();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_SCREENSHOT) {
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        Toast.makeText(this, R.string.screenshot_recognizing, Toast.LENGTH_SHORT).show();
        DbExecutor.io(() -> {
            File picked = null;
            try {
                // 选择器返回的是 content:// URI，读权限只保证在当前 Activity 生命周期内；
                // 直接把它交给后台线程，部分 ROM 会在 onActivityResult 返回后立刻收回权限，
                // OCR 再打开就是 SecurityException。先复制到应用缓存，再按本地文件处理。
                picked = File.createTempFile("picked-screenshot-", ".png",
                        getApplicationContext().getCacheDir());
                try (InputStream in = getApplicationContext().getContentResolver()
                        .openInputStream(uri);
                     OutputStream out = new FileOutputStream(picked)) {
                    if (in == null) {
                        throw new IllegalStateException("无法打开所选图片");
                    }
                    byte[] buffer = new byte[16 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
                final ScreenshotRouter.Result result = ScreenshotProcessor.processBlocking(
                        getApplicationContext(), Uri.fromFile(picked), System.currentTimeMillis(), false);
                DbExecutor.main(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    showManualResult(result);
                    refresh();
                });
            } catch (Exception e) {
                final String reason = e.getMessage() == null
                        ? "读取所选图片失败" : "读取所选图片失败：" + e.getMessage();
                DbExecutor.main(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    showManualFailure(reason);
                });
            } finally {
                if (picked != null) {
                    // 识别结果已经落库，临时文件不需要留
                    //noinspection ResultOfMethodCallIgnored
                    picked.delete();
                }
            }
        });
    }

    private void showManualResult(ScreenshotRouter.Result result) {
        if (result == null) {
            showManualFailure("没有拿到识别结果");
            return;
        }
        String amount = result.txn == null ? "" : MoneyUtil.format(result.txn.amountFen);
        if (result.state == DbHelper.NE_STATE_POSTED) {
            Toast.makeText(this, getString(R.string.screenshot_recognized_posted, amount),
                    Toast.LENGTH_SHORT).show();
        } else if (result.state == DbHelper.NE_STATE_PENDING) {
            Toast.makeText(this, getString(R.string.screenshot_recognized_pending, amount),
                    Toast.LENGTH_SHORT).show();
        } else {
            showManualFailure(result.reason);
        }
    }

    private void showManualFailure(String reason) {
        String text = reason == null || reason.trim().isEmpty()
                ? getString(R.string.screenshot_recognized_failed)
                : getString(R.string.screenshot_recognized_failed_reason, reason);
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    /**
     * 真机通知字段采样。只有调试包会出现：release 里 {@code BuildConfig.DEBUG} 为 false，
     * 整个方法体在优化阶段就被剥掉，界面上也不会有这一块。
     */
    private void bindSampleBox() {
        View box = findViewById(R.id.box_sample);
        if (!BuildConfig.DEBUG) {
            return;
        }
        box.setVisibility(View.VISIBLE);
        SwitchMaterial sw = findViewById(R.id.sw_sample);
        sw.setChecked(prefs.isNotifySampleCapture());
        sw.setOnCheckedChangeListener((button, checked) -> {
            prefs.setNotifySampleCapture(checked);
            updateSampleDesc();
        });
        findViewById(R.id.btn_sample_clear).setOnClickListener(v -> {
            NotifySampleLog.clear(this);
            updateSampleDesc();
            Toast.makeText(this, R.string.auto_sample_cleared, Toast.LENGTH_SHORT).show();
        });
        updateSampleDesc();
    }

    private void updateSampleDesc() {
        TextView desc = findViewById(R.id.tv_sample_desc);
        String state;
        if (!prefs.isNotifySampleCapture()) {
            state = getString(R.string.auto_status_off);
        } else {
            int n = NotifySampleLog.count(this);
            long bytes = NotifySampleLog.size(this);
            state = n == 0
                    ? getString(R.string.auto_sample_on)
                    : getString(R.string.auto_sample_size, n,
                    android.text.format.Formatter.formatShortFileSize(this, bytes));
        }
        desc.setText(getString(R.string.auto_sample_desc, state));
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从系统设置授权回来时，服务可能还没启动；这里补一次（已运行则只是重复 start）
        if (prefs.isScreenshotEnabled()
                && (hasScreenshotPermission() || hasPartialPhotoPermission())) {
            ScreenshotWatcher.sync(this);
        }
        refresh();
    }

    private void refresh() {
        refreshScreenshotCard();
        refreshA11yCard();
        boolean enabled = listenerEnabled();
        int onRes = enabled ? R.string.auto_status_on : R.string.auto_status_off;
        tvStateWechat.setText(onRes);
        tvStateAlipay.setText(onRes);
        tvStateWechat.setTextColor(getColorCompat(enabled
                ? R.color.v21_brand : R.color.v21_expense));
        tvStateAlipay.setTextColor(getColorCompat(enabled
                ? R.color.v21_brand : R.color.v21_expense));
        // 已授权还留着「去开启」按钮只会让人怀疑状态是不是真的，授权后直接收起
        findViewById(R.id.btn_open_settings).setVisibility(
                enabled ? View.GONE : View.VISIBLE);

        long wechatAt = events.lastReceivedAt(WechatParser.PKG);
        long alipayAt = events.lastReceivedAt(AlipayParser.PKG);
        long lastNotify = Math.max(wechatAt, alipayAt);
        tvLastNotify.setText(lastNotify <= 0 ? getString(R.string.auto_status_none)
                : formatTime(lastNotify));

        final long lastPostedShown;
        // 状态卡要显示「最近一次自动入账」，历史账单可能没有 txn_time，
        // 这里统一用 txn_time 优先、createdAt 兜底的聚合结果
        long postedAt = dao.lastNotifyBillTime();
        lastPostedShown = postedAt;
        tvLastPosted.setText(lastPostedShown <= 0 ? getString(R.string.auto_status_none)
                : formatTime(lastPostedShown));

        int pendingCount = dao.countByStatus(Bill.STATUS_PENDING);
        tvPendingCount.setText(getString(R.string.auto_status_count, pendingCount));
        tvUnreconCount.setText(getString(R.string.auto_status_count, dao.countUnreconciled()));

        NotifyEventStore.Event failed = events.latestFailed();
        NotifyEventStore.Event posted = events.latestPosted();
        // 后来已经成功入账时，旧的失败记录不再占着「最近解析失败」——否则用户会以为
        // 新版本仍然没修好，实际只是历史失败还挂在页面上。
        boolean staleFailure = failed != null && posted != null
                && posted.receivedAt >= failed.receivedAt;
        // 通知中心/本应用设置页的截图会被当成「失败」，但它根本不是支付凭证；
        // 这种历史记录不再挂在「最近解析失败」上误导用户。
        if (failed != null && ScreenshotPayParser.isSystemOrAppScreen(failed.text)) {
            staleFailure = true;
        }
        if (failed == null || staleFailure) {
            tvLastFailed.setText(R.string.auto_status_none);
            tvLastFailed.setTextColor(getColorCompat(R.color.v21_text_sub));
        } else {
            tvLastFailed.setTextColor(getColorCompat(R.color.v21_expense));
            tvLastFailed.setText(formatTime(failed.receivedAt) + " · "
                    + (failed.reason == null ? getString(R.string.auto_status_none) : failed.reason)
                    + "\n" + shorten(failed.title + " " + failed.text));
        }

        bindPending();
    }

    /** 待确认列表：确认 → 转正；忽略 → 不再参与统计 */
    private void bindPending() {
        final List<Bill> pending = dao.queryByStatus(Bill.STATUS_PENDING, 50);
        final java.util.Map<String, String> reasons = dao.pendingReasons(pending);
        llPending.removeAllViews();
        tvPendingEmpty.setVisibility(pending.isEmpty() ? View.VISIBLE : View.GONE);
        llPending.setVisibility(pending.isEmpty() ? View.GONE : View.VISIBLE);
        if (pending.isEmpty()) {
            return;
        }
        for (final Bill bill : pending) {
            View row = getLayoutInflater().inflate(R.layout.item_auto_pending, llPending, false);
            ImageView icon = row.findViewById(R.id.iv_cat);
            icon.setImageResource(Category.iconOf(bill.type, bill.category));
            // 分类图标是彩色位图（lux_cat_*），不参与 tint；着色会把插画染成色块
            icon.setImageTintList(null);

            TextView merchant = row.findViewById(R.id.tv_merchant);
            String name = bill.merchant != null && !bill.merchant.isEmpty()
                    ? bill.merchant
                    : (bill.note == null || bill.note.isEmpty()
                    ? getString(R.string.auto_status_none) : bill.note);
            merchant.setText(name);

            TextView meta = row.findViewById(R.id.tv_meta);
            String when = formatTime(bill.txnTime > 0 ? bill.txnTime : bill.createdAt);
            meta.setText(bill.category + " · " + when);

            // 原因单独一行：这一行决定用户点「确认」还是「忽略」，不能被金额/按钮挤掉
            TextView reasonView = row.findViewById(R.id.tv_reason);
            String reason = reasons.get(bill.syncUuid);
            // 同金额候选 = 疑似重复。只有这一类才反转按钮顺序并给红色提醒；
            // 其它原因（置信度不足、缺商户）仍按普通待确认处理。
            boolean duplicate = reason != null && reason.contains("同金额");
            if (reason == null || reason.isEmpty()) {
                reasonView.setVisibility(View.GONE);
            } else {
                reasonView.setVisibility(View.VISIBLE);
                reasonView.setText(getString(R.string.auto_pending_reason, reason));
                reasonView.setTextColor(getColorCompat(duplicate
                        ? R.color.v21_expense : R.color.v21_text_sub));
            }

            TextView repeatTag = row.findViewById(R.id.tv_repeat_tag);
            TextView repeatDetail = row.findViewById(R.id.tv_repeat_detail);
            LinearLayout dupActions = row.findViewById(R.id.ll_dup_actions);
            repeatTag.setVisibility(duplicate ? View.VISIBLE : View.GONE);
            dupActions.setVisibility(duplicate ? View.VISIBLE : View.GONE);
            if (duplicate) {
                repeatDetail.setOnClickListener(v -> showDuplicateDetail(bill));
            } else {
                repeatDetail.setOnClickListener(null);
            }

            TextView amount = row.findViewById(R.id.tv_amount);
            amount.setText(MoneyUtil.formatWithSign(bill.amount, bill.type));
            amount.setTextColor(getColorCompat(bill.isExpense()
                    ? R.color.v21_expense : R.color.v21_income));

            LinearLayout actions = row.findViewById(R.id.ll_actions);
            final MaterialButton btnConfirm;
            final MaterialButton btnIgnore;
            if (duplicate) {
                // 疑似重复：按钮移到下方独立一行，避免挤掉商户和时间；
                // 忽略是次操作（描边），确认是主操作（主色实心），不再用红黄实心抢注意力。
                actions.setVisibility(View.GONE);
                btnIgnore = row.findViewById(R.id.btn_ignore_bottom);
                btnConfirm = row.findViewById(R.id.btn_confirm_bottom);
                styleOutline(btnIgnore, R.color.v21_text_sub);
                styleSolid(btnConfirm, R.color.v21_brand);
            } else {
                actions.setVisibility(View.VISIBLE);
                btnConfirm = row.findViewById(R.id.btn_confirm);
                btnIgnore = row.findViewById(R.id.btn_ignore);
                actions.removeView(btnConfirm);
                actions.addView(btnConfirm, 0);
                styleText(btnConfirm, R.color.v21_brand);
                styleText(btnIgnore, R.color.v21_text_sub);
            }

            btnConfirm.setOnClickListener(v -> changeStatus(bill.id,
                    Bill.STATUS_CONFIRMED, R.string.auto_pending_confirmed));
            btnIgnore.setOnClickListener(v -> changeStatus(bill.id,
                    Bill.STATUS_IGNORED, R.string.auto_pending_ignored));
            llPending.addView(row);
        }
    }

    /** 重复账单的主操作：主色实心 + 反白字 */
    private void styleSolid(MaterialButton button, int bgColorRes) {
        button.setBackgroundTintList(ColorStateList.valueOf(getColorCompat(bgColorRes)));
        button.setTextColor(getColorCompat(R.color.v21_on_brand));
        button.setStrokeWidth(0);
        button.setCornerRadius(dp(10));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(dp(14), 0, dp(14), 0);
    }

    /** 重复账单的次操作：透明底 + 细描边，文字用次级色，不和主操作抢注意力 */
    private void styleOutline(MaterialButton button, int colorRes) {
        button.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        button.setTextColor(getColorCompat(colorRes));
        button.setStrokeWidth(dp(1));
        button.setStrokeColor(ColorStateList.valueOf(getColorCompat(R.color.v21_card_stroke)));
        button.setCornerRadius(dp(10));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(dp(14), 0, dp(14), 0);
    }

    /** 普通待确认按钮：透明底，只留文字色 */
    private void styleText(MaterialButton button, int textColorRes) {
        button.setBackgroundTintList(ColorStateList.valueOf(Color.TRANSPARENT));
        button.setTextColor(getColorCompat(textColorRes));
        button.setStrokeWidth(0);
        button.setCornerRadius(0);
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setPadding(dp(8), 0, dp(8), 0);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    /**
     * 弹出「可能重复的账单」详情。
     * <p>
     * 待确认原因只记了「附近有 N 笔同金额交易」，没有存候选 id；这里按同样的
     * 金额 + 商户 + 90 秒窗口重新查一遍，排除当前这笔自身，再展示给用户核对。
     */
    private void showDuplicateDetail(final Bill bill) {
        final long txnTime = bill.txnTime > 0 ? bill.txnTime : bill.createdAt;
        DbExecutor.io(() -> {
            List<Bill> found = dao.findCandidates(bill.amount, null, txnTime,
                    AutoConfig.MATCH_WINDOW_MS);
            final List<Bill> candidates = new ArrayList<>();
            if (found != null) {
                for (Bill b : found) {
                    if (b.id == bill.id) {
                        continue;
                    }
                    if (b.kind == Bill.KIND_REFUND || b.type != bill.type) {
                        continue;
                    }
                    if (bill.kind != Bill.KIND_NORMAL && b.kind != bill.kind) {
                        continue;
                    }
                    candidates.add(b);
                }
            }
            DbExecutor.main(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (candidates.isEmpty()) {
                    Toast.makeText(this, R.string.auto_pending_repeat_empty,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                showDuplicateSheet(candidates);
            });
        });
    }

    private void showDuplicateSheet(List<Bill> candidates) {
        View content = getLayoutInflater().inflate(R.layout.sheet_duplicate_detail, null);
        TextView sub = content.findViewById(R.id.tv_duplicate_sub);
        sub.setText(getString(R.string.auto_pending_repeat_sheet_sub, candidates.size()));

        LinearLayout list = content.findViewById(R.id.ll_duplicate_candidates);
        for (Bill b : candidates) {
            View row = getLayoutInflater().inflate(R.layout.item_duplicate_candidate, list, false);

            TextView title = row.findViewById(R.id.tv_candidate_title);
            String titleText = b.merchant != null && !b.merchant.isEmpty()
                    ? b.merchant
                    : (b.note != null && !b.note.isEmpty()
                    ? b.note : getString(R.string.auto_pending_repeat_unknown_merchant));
            title.setText(titleText);

            long t = b.txnTime > 0 ? b.txnTime : b.createdAt;
            String time = formatTime(t);
            String metaText = (b.category == null || b.category.isEmpty() ? "" : b.category + " · ")
                    + time + " · " + getString(R.string.auto_pending_repeat_source,
                    sourceLabel(b.source));
            ((TextView) row.findViewById(R.id.tv_candidate_meta)).setText(metaText);

            TextView amount = row.findViewById(R.id.tv_candidate_amount);
            amount.setText(MoneyUtil.formatWithSign(b.amount, b.type));
            amount.setTextColor(getColorCompat(b.isExpense()
                    ? R.color.v21_expense : R.color.v21_income));

            TextView status = row.findViewById(R.id.tv_candidate_status);
            if (b.status == Bill.STATUS_CONFIRMED) {
                status.setText(R.string.auto_pending_repeat_status_confirmed);
                status.setTextColor(getColorCompat(R.color.v21_income));
            } else if (b.status == Bill.STATUS_PENDING) {
                status.setText(R.string.auto_pending_repeat_status_pending);
                status.setTextColor(getColorCompat(R.color.v21_brand));
            } else {
                status.setText(R.string.auto_pending_repeat_status_ignored);
                status.setTextColor(getColorCompat(R.color.v21_text_sub));
            }
            list.addView(row);
        }

        BottomSheetDialog dialog = new BottomSheetDialog(this);
        dialog.setContentView(content);
        content.findViewById(R.id.btn_duplicate_ok).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private String sourceLabel(int source) {
        switch (source) {
            case Bill.SOURCE_NOTIFY:
                return getString(R.string.auto_source_notify);
            case Bill.SOURCE_SCREENSHOT:
                return getString(R.string.auto_source_screenshot);
            case Bill.SOURCE_IMPORT:
                return getString(R.string.auto_source_import);
            case Bill.SOURCE_A11Y:
                return getString(R.string.auto_source_a11y);
            default:
                return getString(R.string.auto_source_manual);
        }
    }

    private void changeStatus(final long id, final int status, final int toastRes) {
        DbExecutor.io(() -> {
            int updated = dao.updateStatus(id, status);
            DbExecutor.main(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (updated > 0) {
                    Toast.makeText(this, toastRes, Toast.LENGTH_SHORT).show();
                }
                refresh();
            });
        });
    }

    private boolean listenerEnabled() {
        if (prefs.isNotifyListenerConnected()) {
            return true;
        }
        try {
            Set<String> packages = NotificationManagerCompat.from(this)
                    .getEnabledListenerPackages(this);
            if (packages != null && packages.contains(getPackageName())) {
                return true;
            }
        } catch (Exception ignored) {
            // 部分 ROM 上这个 API 会抛，继续走下面兜底
        }
        try {
            String flat = Settings.Secure.getString(getContentResolver(),
                    "enabled_notification_listeners");
            if (flat != null) {
                String me = PayNotificationService.class.getName();
                for (String item : flat.split(":")) {
                    String trimmed = item.trim();
                    if (trimmed.equals(getPackageName())
                            || (trimmed.startsWith(getPackageName() + "/") && trimmed.contains(me))) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
            // 读不到就按未开启处理，页面会提示用户去系统设置
        }
        return false;
    }

    /** API 21 没有独立的通知使用权设置页，退回应用详情页（与主界面保持一致） */
    private void openListenerSettings() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } else {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            }
        } catch (RuntimeException e) {
            // 极少数 ROM 没有这个设置页：退到应用详情，至少能进权限管理
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException ignored) {
                Toast.makeText(this, R.string.auto_open_settings, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private int getColorCompat(int resId) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return getResources().getColor(resId, getTheme());
        }
        // minSdk 21，低版本没有双参重载
        return getResources().getColor(resId);
    }

    private static String formatTime(long millis) {
        if (millis <= 0) {
            return "";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(millis));
    }

    private static String shorten(String text) {
        if (text == null) {
            return "";
        }
        String one = text.replaceAll("\\s+", " ").trim();
        return one.length() <= 60 ? one : one.substring(0, 60) + "…";
    }
}

