package com.jzteam.ledger;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.PopupMenu;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.fragment.BillListFragment;
import com.jzteam.ledger.fragment.StatsFragment;
import com.jzteam.ledger.reminder.ReminderScheduler;
import com.jzteam.ledger.service.StatsJobScheduler;
import com.jzteam.ledger.service.StatsService;
import com.jzteam.ledger.stats.MonthStats;
import com.jzteam.ledger.stats.StatsStore;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Notifications;
import com.jzteam.ledger.util.Prefs;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import java.util.Calendar;

/**
 * 首页：顶部汇总 + Tab（支出 / 收入 / 统计）+ FAB 记一笔。
 * <p>
 * 后台任务的两个入口都收在右上角「⋮」里：
 * 「立即统计」→ startService 跑 StatsService；「提醒时间」→ 用 AlarmManager 排每日提醒。
 * 主题是 NoActionBar，所以菜单用 PopupMenu 而不是 onCreateOptionsMenu，位置和交互都更直观。
 */
public class MainActivity extends AppCompatActivity {

    private static final int REQ_NOTIFICATION = 1001;

    private TextView tvHello;
    private TextView tvUser;
    private TextView tvTotalExpense;
    private TextView tvTotalIncome;
    private TextView tvBalance;
    private TextView tvMonth;
    private TextView tvMenu;

    private View budgetBlock;
    private TextView tvBudgetLeft;
    private TextView tvBudgetTotal;
    private ProgressBar pbBudget;

    private BillDao dao;
    private Prefs prefs;
    private String currentMonth;

    /** StatsService 跑完会发这个应用内广播，页面据此刷新 */
    private final BroadcastReceiver statsReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !StatsService.ACTION_STATS_UPDATED.equals(intent.getAction())) {
                return;
            }
            String ym = intent.getStringExtra(StatsService.EXTRA_YM);
            MonthStats stats = ym == null ? null : StatsStore.load(MainActivity.this, ym);
            if (stats != null) {
                Toast.makeText(MainActivity.this,
                        getString(R.string.stats_done,
                                MoneyUtil.format(stats.expense),
                                MoneyUtil.format(stats.income)),
                        Toast.LENGTH_LONG).show();
            }
            refreshSummary();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        dao = new BillDao(this);
        prefs = new Prefs(this);
        currentMonth = DateUtil.currentMonth();

        // 通知渠道要在任何通知之前建好；重复调用无副作用
        Notifications.ensureChannels(this);
        // 每次进首页都按 Prefs 自愈一次闹钟：被 ROM 清后台、改过时区后也能回到正确状态
        ReminderScheduler.applyFromPrefs(this);

        tvHello = findViewById(R.id.tv_hello);
        tvUser = findViewById(R.id.tv_user);
        tvTotalExpense = findViewById(R.id.tv_total_expense);
        tvTotalIncome = findViewById(R.id.tv_total_income);
        tvBalance = findViewById(R.id.tv_balance);
        tvMonth = findViewById(R.id.tv_month);
        tvMenu = findViewById(R.id.tv_menu);

        budgetBlock = findViewById(R.id.budget_block);
        tvBudgetLeft = findViewById(R.id.tv_budget_left);
        tvBudgetTotal = findViewById(R.id.tv_budget_total);
        pbBudget = findViewById(R.id.pb_budget);

        tvMonth.setText(DateUtil.displayMonth(currentMonth));
        tvHello.setText(greeting());
        tvUser.setText(prefs.getUsername());

        tvMenu.setOnClickListener(v -> showHomeMenu());

        TabLayout tabLayout = findViewById(R.id.tab_layout);
        ViewPager2 viewPager = findViewById(R.id.view_pager);
        viewPager.setAdapter(new HomePagerAdapter(this));
        new TabLayoutMediator(tabLayout, viewPager, (tab, position) -> {
            switch (position) {
                case 0:
                    tab.setText(R.string.tab_expense);
                    break;
                case 1:
                    tab.setText(R.string.tab_income);
                    break;
                default:
                    tab.setText(R.string.tab_stats);
                    break;
            }
        }).attach();

        FloatingActionButton fab = findViewById(R.id.fab_add);
        fab.setOnClickListener(v ->
                startActivity(new Intent(MainActivity.this, AddBillActivity.class)));
    }

    @Override
    protected void onStart() {
        super.onStart();
        // 只接收应用内广播（发送时已 setPackage），targetSdk 32 下无需额外的导出标记
        registerReceiver(statsReceiver, new IntentFilter(StatsService.ACTION_STATS_UPDATED));
    }

    @Override
    protected void onStop() {
        super.onStop();
        try {
            unregisterReceiver(statsReceiver);
        } catch (IllegalArgumentException ignored) {
            // 没注册成功时解绑会抛，吞掉即可
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // App 挂在前台跨月后，顶部汇总仍按上个月的 currentMonth 算；
        // 列表与统计页每次 onResume 都会重新取当月，这里同步一下，避免两处口径不一致。
        String nowMonth = DateUtil.currentMonth();
        if (!nowMonth.equals(currentMonth)) {
            currentMonth = nowMonth;
            if (tvMonth != null) {
                tvMonth.setText(DateUtil.displayMonth(currentMonth));
            }
        }
        refreshSummary();
    }

    /** 列表增删改之后由 Fragment 调用，保证顶部数字立刻变 */
    public void refreshSummary() {
        long expense = dao.sumByMonth(currentMonth, 0);
        long income = dao.sumByMonth(currentMonth, 1);
        tvTotalExpense.setText(MoneyUtil.format(expense));
        tvTotalIncome.setText(MoneyUtil.format(income));
        tvBalance.setText(MoneyUtil.format(income - expense));
        bindBudget(expense);
    }

    /** 预算没设过就不占位，设过才显示进度；超支时进度满格但数字不为负 */
    private void bindBudget(long expense) {
        long budget = prefs.getBudget(currentMonth);
        if (budget <= 0) {
            budgetBlock.setVisibility(View.GONE);
            return;
        }
        budgetBlock.setVisibility(View.VISIBLE);
        long remain = budget - expense;
        tvBudgetLeft.setText(getString(R.string.budget_left,
                MoneyUtil.format(remain > 0 ? remain : 0L)));
        tvBudgetTotal.setText(getString(R.string.budget_total, MoneyUtil.format(budget)));
        int progress = (int) Math.min(1000L, expense * 1000L / budget);
        pbBudget.setProgress(progress);
    }

    private String greeting() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (hour < 5) {
            return getString(R.string.greeting_night);
        } else if (hour < 11) {
            return getString(R.string.greeting_morning);
        } else if (hour < 14) {
            return getString(R.string.greeting_noon);
        } else if (hour < 18) {
            return getString(R.string.greeting_afternoon);
        }
        return getString(R.string.greeting_evening);
    }

    // ======================= 右上角「⋮」菜单 =======================

    private void showHomeMenu() {
        PopupMenu popup = new PopupMenu(this, tvMenu);
        popup.getMenuInflater().inflate(R.menu.home_menu, popup.getMenu());
        Menu menu = popup.getMenu();

        // 标题带上当前状态，不用点进去就知道现在是什么配置
        if (prefs.isReminderEnabled()) {
            String time = ReminderScheduler.formatTime(
                    prefs.getReminderHour(), prefs.getReminderMinute());
            menu.findItem(R.id.action_reminder_time)
                    .setTitle(getString(R.string.menu_reminder_time, time));
        } else {
            menu.findItem(R.id.action_reminder_time).setTitle(R.string.menu_reminder_off);
        }
        menu.findItem(R.id.action_monthly_job).setTitle(
                prefs.isMonthlyJobEnabled()
                        ? R.string.menu_monthly_job_on
                        : R.string.menu_monthly_job_off);

        popup.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_run_stats) {
                runStatsNow();
                return true;
            }
            if (id == R.id.action_reminder_time) {
                showReminderDialog();
                return true;
            }
            if (id == R.id.action_monthly_job) {
                toggleMonthlyJob();
                return true;
            }
            return false;
        });
        popup.show();
    }

    /** 手动触发一次后台统计：startService → Service 查库 → 写 Prefs → 广播回来后刷新页面 */
    private void runStatsNow() {
        ensureNotificationPermission();
        StatsService.start(this);
        Toast.makeText(this, R.string.stats_started, Toast.LENGTH_SHORT).show();
    }

    // ======================= 每日提醒 =======================

    private void showReminderDialog() {
        final boolean enabled = prefs.isReminderEnabled();
        final String current = ReminderScheduler.formatTime(
                prefs.getReminderHour(), prefs.getReminderMinute());

        final String[] items;
        if (enabled) {
            items = new String[]{
                    getString(R.string.reminder_item_change, current),
                    getString(R.string.reminder_item_disable)
            };
        } else {
            items = new String[]{getString(R.string.reminder_item_enable, current)};
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.reminder_dialog_title)
                .setItems(items, (dialog, which) -> {
                    if (enabled) {
                        if (which == 0) {
                            pickReminderTime();
                        } else {
                            turnOffReminder();
                        }
                    } else {
                        pickReminderTime();
                    }
                })
                .show();
    }

    private void pickReminderTime() {
        TimePickerDialog picker = new TimePickerDialog(this,
                (view, hourOfDay, minute) -> applyReminderTime(hourOfDay, minute),
                prefs.getReminderHour(), prefs.getReminderMinute(), true);
        picker.setTitle(R.string.reminder_time_picker_title);
        picker.show();
    }

    private void applyReminderTime(int hour, int minute) {
        ensureNotificationPermission();
        // setReminder 内部：写 Prefs + 取消旧闹钟 + 排新闹钟
        boolean exact = ReminderScheduler.setReminder(this, hour, minute);
        String time = ReminderScheduler.formatTime(hour, minute);
        String next = ReminderScheduler.describeNext(this, hour, minute);
        Toast.makeText(this,
                exact ? getString(R.string.reminder_set, time, next)
                        : getString(R.string.reminder_set_repeat, time),
                Toast.LENGTH_LONG).show();
        if (!exact) {
            showExactAlarmTip();
        }
    }

    private void turnOffReminder() {
        ReminderScheduler.disable(this);
        Toast.makeText(this, R.string.reminder_off, Toast.LENGTH_SHORT).show();
    }

    /** 没有精确闹钟权限时，给一条「去系统设置开」的路，而不是只留一句 Toast */
    private void showExactAlarmTip() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.exact_alarm_title)
                .setMessage(R.string.exact_alarm_message)
                .setPositiveButton(R.string.exact_alarm_open, (d, w) -> openExactAlarmSettings())
                .setNegativeButton(R.string.exact_alarm_later, null)
                .show();
    }

    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent intent = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + getPackageName()));
            try {
                startActivity(intent);
                return;
            } catch (Exception ignored) {
                // 部分 ROM 没有这个设置页，退回应用详情
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    // ======================= 每月 1 号自动统计（JobScheduler） =======================

    private void toggleMonthlyJob() {
        if (prefs.isMonthlyJobEnabled()) {
            StatsJobScheduler.cancel(this);
            prefs.setMonthlyJobEnabled(false);
            Toast.makeText(this, R.string.job_off, Toast.LENGTH_SHORT).show();
            return;
        }
        boolean ok = StatsJobScheduler.scheduleMonthly(this);
        prefs.setMonthlyJobEnabled(ok);
        Toast.makeText(this, ok ? R.string.job_on : R.string.job_failed, Toast.LENGTH_LONG).show();
    }

    // ======================= 通知权限 =======================

    /**
     * POST_NOTIFICATIONS 是 Android 13（API 33）才有的运行时权限。
     * compileSdk 32 上还没有对应常量，所以用字面量 + 版本判断，以后升 targetSdk 也不会漏。
     */
    private void ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        String permission = "android.permission.POST_NOTIFICATIONS";
        if (ContextCompat.checkSelfPermission(this, permission)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{permission}, REQ_NOTIFICATION);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                          @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATION) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                Toast.makeText(this, R.string.notif_denied, Toast.LENGTH_LONG).show();
            }
        }
    }

    private static class HomePagerAdapter extends FragmentStateAdapter {

        HomePagerAdapter(@NonNull androidx.fragment.app.FragmentActivity activity) {
            super(activity);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            if (position == 2) {
                return new StatsFragment();
            }
            return BillListFragment.newInstance(position == 0 ? 0 : 1);
        }

        @Override
        public int getItemCount() {
            return 3;
        }
    }
}
