package com.jzteam.ledger;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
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
import com.jzteam.ledger.service.PayNotificationService;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DbExecutor;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;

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

        findViewById(R.id.btn_open_settings).setOnClickListener(v -> openListenerSettings());
        bindSampleBox();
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
        refresh();
    }

    private void refresh() {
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
        if (failed == null) {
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
            icon.setImageTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(this, R.color.row_glyph)));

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
