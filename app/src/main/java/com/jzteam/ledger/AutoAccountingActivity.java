package com.jzteam.ledger;

import android.Manifest;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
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

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.switchmaterial.SwitchMaterial;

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
            tvScreenshotPermission.setTextColor(getColorCompat(R.color.brand_primary));
        } else if (hasPartialPhotoPermission()) {
            tvScreenshotPermission.setText(R.string.screenshot_permission_partial);
            tvScreenshotPermission.setTextColor(getColorCompat(R.color.brand_accent));
        } else {
            tvScreenshotPermission.setText(R.string.screenshot_permission_denied);
            tvScreenshotPermission.setTextColor(getColorCompat(R.color.expense_red));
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
        Intent intent;
        // Android 13 起优先用系统照片选择器：单个图片的读取授权由系统直接授予，
        // 不依赖「所有照片」权限，也不会出现选完图后后台线程没有权限读 URI。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent = new Intent(MediaStore.ACTION_PICK_IMAGES);
        } else {
            intent = new Intent(Intent.ACTION_PICK,
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        }
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (intent.resolveActivity(getPackageManager()) == null) {
            intent = new Intent(Intent.ACTION_PICK,
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            intent.setType("image/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        }
        try {
            startActivityForResult(intent, REQ_PICK_SCREENSHOT);
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.screenshot_no_recent, Toast.LENGTH_SHORT).show();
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
        boolean enabled = listenerEnabled();
        int onRes = enabled ? R.string.auto_status_on : R.string.auto_status_off;
        tvStateWechat.setText(onRes);
        tvStateAlipay.setText(onRes);
        tvStateWechat.setTextColor(getColorCompat(enabled
                ? R.color.brand_primary : R.color.expense_red));
        tvStateAlipay.setTextColor(getColorCompat(enabled
                ? R.color.brand_primary : R.color.expense_red));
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
            tvLastFailed.setTextColor(getColorCompat(R.color.text_sub));
        } else {
            tvLastFailed.setTextColor(getColorCompat(R.color.expense_red));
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
            if (reason == null || reason.isEmpty()) {
                reasonView.setVisibility(View.GONE);
            } else {
                reasonView.setVisibility(View.VISIBLE);
                reasonView.setText(getString(R.string.auto_pending_reason, reason));
            }

            TextView amount = row.findViewById(R.id.tv_amount);
            amount.setText(MoneyUtil.formatWithSign(bill.amount, bill.type));
            amount.setTextColor(getColorCompat(bill.isExpense()
                    ? R.color.expense_red : R.color.income_green));

            row.findViewById(R.id.btn_confirm).setOnClickListener(v -> changeStatus(bill.id,
                    Bill.STATUS_CONFIRMED, R.string.auto_pending_confirmed));
            row.findViewById(R.id.btn_ignore).setOnClickListener(v -> changeStatus(bill.id,
                    Bill.STATUS_IGNORED, R.string.auto_pending_ignored));
            llPending.addView(row);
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

