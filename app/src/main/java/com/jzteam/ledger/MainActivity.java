package com.jzteam.ledger;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.net.Uri;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.animation.Keyframe;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputLayout;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.adapter.BillAdapter;
import com.jzteam.ledger.fragment.BillListFragment;
import com.jzteam.ledger.fragment.StatsFragment;
import com.jzteam.ledger.net.AuthClient;
import com.jzteam.ledger.reminder.ReminderScheduler;
import com.jzteam.ledger.service.ScreenshotWatcher;
import com.jzteam.ledger.service.StatsJobScheduler;
import com.jzteam.ledger.service.SyncJobScheduler;
import com.jzteam.ledger.sync.SyncManager;
import com.jzteam.ledger.util.BankPdfTextExtractor;
import com.jzteam.ledger.util.BillImporter;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DateFormat;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.DbExecutor;
import com.jzteam.ledger.auto.BillEvents;
import com.jzteam.ledger.auto.Reconciler;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.PasswordPolicy;
import com.jzteam.ledger.util.PhoneUtil;
import com.jzteam.ledger.util.Prefs;
import com.jzteam.ledger.util.SortSheet;
import com.jzteam.ledger.update.UpdateManager;
import com.jzteam.ledger.update.UpdatePrompt;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Calendar;
import java.util.Locale;
import java.util.List;
import java.util.Set;

/**
 * 首页（方案 B）：顶部汇总 + 快切月份胶囊 + 预算微卡弹窗 + 账号抽屉 + Tab（支出/收入/统计）。
 */
public class MainActivity extends AppCompatActivity {

    private static final int[] BUDGET_PRESETS_YUAN = {300, 500, 1000, 2000};
    private static final int REQ_EXPORT_CSV = 1001;
    private static final int REQ_IMPORT_CSV = 1002;

    /**
     * 导入导出用的后台线程池。
     * <p>
     * 单线程保证顺序（先写后读不会读到旧值）；页面在回调里要自己判断是否还存活
     * （isFinishing / isDestroyed），避免回调到已销毁的界面。
     */
    private static final java.util.concurrent.ExecutorService IO =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "ledger-io");
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    private TextView tvHello;
    private TextView tvUser;
    private TextView tvTotalExpense;
    private TextView tvTotalIncome;
    private TextView tvBalance;
    private TextView tvMonth;
    private TextView tvBudgetLeft;
    private TextView tvBudgetTotal;
    private TextView tvBudgetUsed;
    private TextView tvBudgetRemain;
    private ProgressBar pbBudget;

    private View homeHeader;
    private View fabWrap;
    private View headerDivider;
    /** 悬浮加号的无限浮动动画：退到后台必须暂停，否则一直在空跑耗电 */
    private ObjectAnimator coinFloat;
    private View homeSegment;
    private TextView btnFeedExpense;
    private TextView btnFeedIncome;
    private ViewPager2 viewPager;
    private View statsContainer;
    private View profilePage;
    private android.view.View fab;
    /** 底部导航三个分组：容器、图标、文字 id 一一对应 */
    private static final int[] NAV_ITEMS = {R.id.nav_home, R.id.nav_stats, R.id.nav_profile};
    private static final int[] NAV_ICONS = {R.id.nav_home_icon, R.id.nav_stats_icon, R.id.nav_profile_icon};
    private static final int[] NAV_HALOS = {R.id.nav_home_halo, R.id.nav_stats_halo, R.id.nav_profile_halo};
    private static final int[] NAV_LABELS = {R.id.nav_home_label, R.id.nav_stats_label, R.id.nav_profile_label};
    private TextView tvProfileName;
    private TextView tvProfileAvatar;
    private TextView tvProfileBudget;
    private TextView tvProfileExpense;
    private TextView tvProfileIncome;
    private TextView tvProfileBalance;
    private TextView tvProfileCategoryCount;
    private TextView tvProfileNotifyState;
    private TextView tvProfileAutoState;
    private TextView tvProfileReminderState;
    private TextView tvProfileCloudState;

    private BillDao dao;
    private Prefs prefs;
    private String currentMonth;
    private int currentSection = R.id.nav_home;
    /** 本次页面生命周期里是否已经尝试过让系统重绑通知监听，避免反复请求 */
    private boolean listenerRebindTried;
    /** 本次首页实例是否已经发起过自动更新检查（进程存活时重新进首页也能再查） */
    private boolean updateCheckTried;

    // ---- 统计页「分类账单」弹层 ----
    private BottomSheetDialog categorySheet;
    private BillAdapter categorySheetAdapter;
    private int categorySheetType = Bill.TYPE_EXPENSE;
    private String categorySheetCategory = "";
    /** true = 当前月，false = 全部月份 */
    private boolean categorySheetMonth = true;
    /** 每次重新查库 +1，回来时对不上说明用户已经切了范围/排序，丢弃旧结果 */
    private int categorySheetLoadSeq;

    /**
     * 自动同步拉回新数据时刷新界面。
     * 只在 onResume~onPause 之间注册，避免 SyncManager（单例）长期持有 Activity。
     */
    private final SyncManager.Callback syncObserver = result -> {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        refreshAll();
        if (profilePage != null && profilePage.getVisibility() == View.VISIBLE) {
            bindProfile();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        prefs = new Prefs(this);
        if (!prefs.canAccessLocalLedger()) {
            showLedgerOwnerBlocked();
            return;
        }
        Category.refresh(this);
        // 开机/升级后闹钟会丢，进应用时按 Prefs 恢复一次（幂等）
        ReminderScheduler.applyFromPrefs(this);
        // 云同步的周期任务（每 2 小时、有网时）：幂等，重复排期只会覆盖同一个 JobId
        SyncJobScheduler.schedule(this);
        // 已授权但服务没连上的设备（换 APK、部分 ROM 上很常见）：主动让系统重绑一次，
        // 绑上会回调 onListenerConnected，把「已连接」标记写进 Prefs，界面才不会再显示未开启
        requestListenerRebind();
        // 外观：不再提供手动深色开关，统一跟随系统
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);

        setContentView(R.layout.activity_main);

        dao = new BillDao(this);
        currentMonth = DateUtil.currentMonth();

        tvHello = findViewById(R.id.tv_hello);
        tvUser = findViewById(R.id.tv_user);
        tvTotalExpense = findViewById(R.id.tv_total_expense);
        tvTotalIncome = findViewById(R.id.tv_total_income);
        tvBalance = findViewById(R.id.tv_balance);
        tvMonth = findViewById(R.id.tv_month);
        tvBudgetLeft = findViewById(R.id.tv_budget_left);
        tvBudgetTotal = findViewById(R.id.tv_budget_total);
        tvBudgetUsed = findViewById(R.id.tv_budget_used);
        tvBudgetRemain = findViewById(R.id.tv_budget_remain);
        pbBudget = findViewById(R.id.pb_budget);

        tvMonth.setText(DateFormat.month(this, currentMonth));
        tvHello.setText(greeting());
        tvUser.setText(prefs.getUsername());

        findViewById(R.id.btn_prev_month).setOnClickListener(v ->
                switchMonth(DateUtil.shiftMonth(currentMonth, -1)));
        findViewById(R.id.btn_next_month).setOnClickListener(v ->
                switchMonth(DateUtil.shiftMonth(currentMonth, 1)));
        tvMonth.setOnClickListener(v -> showMonthPickerDialog());
        findViewById(R.id.budget_block).setOnClickListener(v -> showBudgetDialog());
        findViewById(R.id.btn_account_entry).setOnClickListener(v -> showAccountDialog());

        homeHeader = findViewById(R.id.home_header);
        headerDivider = findViewById(R.id.header_divider);
        homeSegment = findViewById(R.id.home_segment);
        btnFeedExpense = findViewById(R.id.btn_feed_expense);
        btnFeedIncome = findViewById(R.id.btn_feed_income);
        viewPager = findViewById(R.id.view_pager);
        statsContainer = findViewById(R.id.stats_container);
        profilePage = findViewById(R.id.profile_page);
        fab = findViewById(R.id.fab_add);
        tvProfileName = profilePage.findViewById(R.id.tv_profile_name);
        tvProfileAvatar = profilePage.findViewById(R.id.tv_profile_avatar);
        tvProfileBudget = profilePage.findViewById(R.id.tv_profile_budget);
        tvProfileExpense = profilePage.findViewById(R.id.tv_profile_expense);
        tvProfileIncome = profilePage.findViewById(R.id.tv_profile_income);
        tvProfileBalance = profilePage.findViewById(R.id.tv_profile_balance);
        tvProfileCategoryCount = profilePage.findViewById(R.id.tv_profile_category_count);
        tvProfileNotifyState = profilePage.findViewById(R.id.tv_profile_notify_state);
        tvProfileAutoState = profilePage.findViewById(R.id.tv_profile_auto_state);
        tvProfileReminderState = profilePage.findViewById(R.id.tv_profile_reminder_state);
        tvProfileCloudState = profilePage.findViewById(R.id.tv_profile_cloud_state);

        viewPager.setAdapter(new HomePagerAdapter(this));
        // 分段与 ViewPager 双向同步：点分段切页，左右滑也能反过来更新高亮
        btnFeedExpense.setOnClickListener(v -> viewPager.setCurrentItem(0, true));
        btnFeedIncome.setOnClickListener(v -> viewPager.setCurrentItem(1, true));
        viewPager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override
            public void onPageSelected(int position) {
                styleSegment(position == 1);
            }
        });
        styleSegment(false);

        // 记一笔：铜币常驻悬浮，按下时先压扁再弹回，回弹的瞬间进记账页
        fab.setOnClickListener(v -> {
            v.animate().cancel();
            v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90)
                    .withEndAction(() -> {
                        v.animate().scaleX(1f).scaleY(1f).setDuration(170)
                                .setInterpolator(new OvershootInterpolator(2.6f)).start();
                        startActivity(new Intent(MainActivity.this, AddBillActivity.class));
                    })
                    .start();
        });
        startCoinFloat();

        // 铜币的落点按底栏实测位置算，不写死 dp：不同屏幕 / 手势条 / 系统栏下
        // 都保证整枚硬币落在底栏上沿之外，一颗像素都不压到导航栏。
        final View bottomNav = findViewById(R.id.bottom_nav);
        fabWrap = findViewById(R.id.fab_wrap);
        if (bottomNav != null && fabWrap != null) {
            final Runnable sitAboveNav = () -> {
                if (bottomNav.getHeight() <= 0 || fabWrap.getParent() == null) {
                    return;
                }
                View host = (View) fabWrap.getParent();
                int[] navPos = new int[2];
                int[] hostPos = new int[2];
                bottomNav.getLocationOnScreen(navPos);
                host.getLocationOnScreen(hostPos);
                int navTopInHost = navPos[1] - hostPos[1];
                android.view.ViewGroup.LayoutParams lp = fabWrap.getLayoutParams();
                if (lp instanceof android.widget.FrameLayout.LayoutParams) {
                    // 64dp 容器就是币体本身（没有光晕留白），容器底 = 底栏上沿 - 6dp，
                    // 整枚硬币完整悬浮在导航栏外面，向上浮动 4dp 也不会碰到栏体
                    ((android.widget.FrameLayout.LayoutParams) lp).bottomMargin =
                            host.getHeight() - navTopInHost + dp(6);
                    fabWrap.setLayoutParams(lp);
                }
            };
            bottomNav.post(sitAboveNav);
            bottomNav.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> sitAboveNav.run());
        }

        profilePage.findViewById(R.id.row_profile_budget)
                .setOnClickListener(v -> showBudgetDialog());
        profilePage.findViewById(R.id.row_profile_logout)
                .setOnClickListener(v -> confirmLogout());
        profilePage.findViewById(R.id.row_profile_export)
                .setOnClickListener(v -> showExportSheet());
        profilePage.findViewById(R.id.row_profile_reminder)
                .setOnClickListener(v -> showReminderSheet());
        profilePage.findViewById(R.id.row_profile_import)
                .setOnClickListener(v -> importCsv());
        profilePage.findViewById(R.id.row_profile_cloud_sync)
                .setOnClickListener(v -> syncNowFromProfile());
        profilePage.findViewById(R.id.row_profile_change_pwd)
                .setOnClickListener(v -> showChangePasswordSheet());
        profilePage.findViewById(R.id.row_profile_phone)
                .setOnClickListener(v -> showBindPhoneSheet());
        profilePage.findViewById(R.id.row_profile_notify)
                .setOnClickListener(v -> showNotifyDialog());
        profilePage.findViewById(R.id.row_profile_auto)
                .setOnClickListener(v -> startActivity(
                        new Intent(MainActivity.this, AutoAccountingActivity.class)));
        // 水彩版首页（真实数据）：阶段 2 起替换阶段 1 的样板
        profilePage.findViewById(R.id.row_profile_ui_sample)
                .setOnClickListener(v -> startActivity(
                        new Intent(MainActivity.this,
                                com.jzteam.ledger.ui.home.HomeActivity.class)));
        // 天气城市：手动选，不申请定位；城市写进 settings，跟着云同步走
        profilePage.findViewById(R.id.row_profile_weather_city)
                .setOnClickListener(v -> startActivity(
                        new Intent(MainActivity.this,
                                com.jzteam.ledger.ui.city.CityPickerActivity.class)));
        // 小满的话：关掉后首页不再主动冒泡（设置跟着云同步走）
        profilePage.findViewById(R.id.row_profile_mascot)
                .setOnClickListener(v -> {
                    prefs.setMascotTalkEnabled(!prefs.isMascotTalkEnabled());
                    com.jzteam.ledger.sync.SyncManager.get(this).requestSync();
                    bindProfile();
                    android.widget.Toast.makeText(this,
                            prefs.isMascotTalkEnabled() ? "小满会继续和你说话" : "小满先安静一会儿",
                            android.widget.Toast.LENGTH_SHORT).show();
                });
        profilePage.findViewById(R.id.row_profile_privacy)
                .setOnClickListener(v -> showPrivacyPolicy());
        profilePage.findViewById(R.id.row_profile_clear)
                .setOnClickListener(v -> confirmClearAll());
        profilePage.findViewById(R.id.row_profile_category)
                .setOnClickListener(v -> startActivity(
                        new Intent(MainActivity.this, CategoryActivity.class)));
        profilePage.findViewById(R.id.row_profile_about)
                .setOnClickListener(v -> showInfoSheet(getString(R.string.profile_about),
                        getString(R.string.profile_about_message, BuildConfig.VERSION_NAME),
                        R.string.check_update,
                        () -> UpdatePrompt.check(this, true),
                        R.string.notify_dialog_ok, null));
        profilePage.findViewById(R.id.row_profile_tip)
                .setOnClickListener(v -> showTipSheet());
        ((TextView) profilePage.findViewById(R.id.tv_profile_version))
                .setText(getString(R.string.profile_version, BuildConfig.VERSION_NAME));

        // 每月 1 号自动统计：JobScheduler 在后台算上月收支，结果给统计页展示
        SwitchMaterial swJob = profilePage.findViewById(R.id.sw_monthly_job);
        swJob.setChecked(prefs.isMonthlyJobEnabled());
        swJob.setOnCheckedChangeListener((button, checked) -> {
            prefs.setMonthlyJobEnabled(checked);
            SyncManager.get(this).requestSync();
            if (checked) {
                StatsJobScheduler.scheduleMonthly(this);
                Toast.makeText(this, R.string.stats_service_scheduled, Toast.LENGTH_SHORT).show();
            } else {
                StatsJobScheduler.cancel(this);
                Toast.makeText(this, R.string.stats_service_unscheduled, Toast.LENGTH_SHORT).show();
            }
        });

        for (int i = 0; i < NAV_ITEMS.length; i++) {
            final int section = NAV_ITEMS[i];
            View nav = findViewById(section);
            nav.setOnClickListener(v -> {
                selectSection(section);
                if (section == R.id.nav_home) playCoinDrop();
            });
            // 未选中项只剩 22dp 图标 + 内边距，整条底栏里会留下两段点不动的空白。
            // 把同一个点击也挂到外层占位列上：视觉仍是「选中才展开的胶囊」，
            // 热区却是三等分的整列，符合图标台「热区 ≥48dp、热区间距 ≥8dp」。
            if (nav.getParent() instanceof View) {
                ((View) nav.getParent()).setOnClickListener(v -> {
                    selectSection(section);
                    if (section == R.id.nav_home) playCoinDrop();
                });
            }
        }
        int startSection = savedInstanceState != null
                ? savedInstanceState.getInt("section", R.id.nav_home) : R.id.nav_home;
        selectSection(startSection);
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("section", currentSection);
    }

    /**
     * 本机账本已经属于另一个云账号：不能继续加载账单，否则 B 能直接看到 A 的数据。
     * 退出当前账号并回到登录页，只允许原账号重新登录。
     */
    private void showLedgerOwnerBlocked() {
        prefs.logout();
        new AlertDialog.Builder(this)
                .setTitle(R.string.ledger_owner_blocked_title)
                .setMessage(R.string.ledger_owner_blocked_message)
                .setCancelable(false)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    Intent intent = new Intent(this, LoginActivity.class);
                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(intent);
                    finish();
                })
                .show();
    }

    /**
     * 切换底部导航：三枚写实徽章（金猪存钱罐 / 镶钻统计章 / 镶钻人像章）。
     * 未选中压暗并熄掉金晕，选中点亮金晕并做一次"抬起"回弹，让徽章有被拿起来的分量。
     */
    private void selectSection(int itemId) {
        int labelOn = ContextCompat.getColor(this, R.color.gold);
        int labelOff = ContextCompat.getColor(this, R.color.text_sub);
        for (int i = 0; i < NAV_ITEMS.length; i++) {
            boolean active = NAV_ITEMS[i] == itemId;
            findViewById(NAV_ITEMS[i]).setSelected(active);
            ImageView navIcon = findViewById(NAV_ICONS[i]);
            if (navIcon != null) {
                // 三枚都是写实图，染色会毁掉金属与钻石：只用透明度表达选中
                navIcon.setImageTintList(null);
                navIcon.setAlpha(active ? 1f : 0.55f);
                if (active) popEmblem(navIcon);
            }
            View halo = findViewById(NAV_HALOS[i]);
            if (halo != null) halo.setAlpha(active ? 1f : 0.12f);
            TextView label = findViewById(NAV_LABELS[i]);
            label.setTextColor(active ? labelOn : labelOff);
            label.setVisibility(View.VISIBLE);
        }
        showSection(itemId);
    }

    /** 选中徽章的"抬起"回弹：先微缩再弹到 1.12，落回 1，像把徽章从托盘里拈起来 */
    private void popEmblem(View v) {
        v.animate().cancel();
        v.setScaleX(0.88f);
        v.setScaleY(0.88f);
        v.animate()
                .scaleX(1.12f).scaleY(1.12f)
                .setDuration(150)
                .setInterpolator(new OvershootInterpolator(3f))
                .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(130).start())
                .start();
    }

    /**
     * 分段选中态：选中项实心胶囊 + 主色，另一项透明 + 次色。
     * 只有「选中/未选中」两种状态，不再有下划线滑动的中间态，读起来就是筛选器而不是页签。
     */
    private void styleSegment(boolean incomeSelected) {
        setSegment(btnFeedExpense, !incomeSelected);
        setSegment(btnFeedIncome, incomeSelected);
    }

    private void setSegment(TextView v, boolean selected) {
        v.setBackgroundResource(selected ? R.drawable.bg_pill_selected : 0);
        v.setTextColor(ContextCompat.getColor(this,
                selected ? R.color.on_pill_selected : R.color.text_sub));
    }

    /** 底部导航：首页（汇总 + 支出/收入） / 统计 / 我的 */
    private void showSection(int itemId) {
        currentSection = itemId;
        boolean home = itemId == R.id.nav_home;
        boolean stats = itemId == R.id.nav_stats;

        homeHeader.setVisibility(home ? View.VISIBLE : View.GONE);
        headerDivider.setVisibility(home ? View.VISIBLE : View.GONE);
        homeSegment.setVisibility(home ? View.VISIBLE : View.GONE);
        // 记一笔只在首页出现：统计页/我的页里它没有归属，而且会压住排行金额
        if (fabWrap != null) {
            fabWrap.setVisibility(home ? View.VISIBLE : View.GONE);
        }
        viewPager.setVisibility(home ? View.VISIBLE : View.GONE);
        statsContainer.setVisibility(stats ? View.VISIBLE : View.GONE);
        profilePage.setVisibility(itemId == R.id.nav_profile ? View.VISIBLE : View.GONE);

        // 统计页只创建一次，之后靠可见性切换，避免来回重建丢状态
        if (stats && getSupportFragmentManager().findFragmentById(R.id.stats_container) == null) {
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.stats_container, new StatsFragment(), "stats_page")
                    .commitNowAllowingStateLoss();
        }
        if (stats) {
            Fragment f = getSupportFragmentManager().findFragmentById(R.id.stats_container);
            if (f instanceof StatsFragment) {
                ((StatsFragment) f).refresh();
            }
        }
        if (itemId == R.id.nav_profile) {
            bindProfile();
        }
    }

    private void bindProfile() {
        String user = prefs.getUsername();
        tvProfileName.setText(user);
        tvProfileAvatar.setText(user.isEmpty() ? "U" : user.substring(0, 1).toUpperCase(Locale.ROOT));
        tvProfileBudget.setText(prefs.getBudget(currentMonth) > 0
                ? MoneyUtil.format(prefs.getBudget(currentMonth))
                : getString(R.string.budget_clear));

        long expense = dao.sumByMonth(currentMonth, Bill.TYPE_EXPENSE);
        long income = dao.sumByMonth(currentMonth, Bill.TYPE_INCOME);
        tvProfileExpense.setText(MoneyUtil.format(expense));
        tvProfileIncome.setText(MoneyUtil.format(income));
        tvProfileBalance.setText(MoneyUtil.format(income - expense));

        int customCount = Category.customOf(0).size() + Category.customOf(1).size();
        tvProfileCategoryCount.setText(customCount == 0
                ? getString(R.string.category_builtin_only)
                : getString(R.string.category_custom_count, customCount));

        // 天气城市 / 小满的话：两行都是 v2.1 新增，控件可能还没 inflate 完，判空再写
        TextView tvCity = profilePage.findViewById(R.id.tv_profile_city);
        if (tvCity != null) {
            String city = prefs.getWeatherCityName();
            tvCity.setText(city == null || city.isEmpty() ? "未设置" : city);
        }
        TextView tvMascot = profilePage.findViewById(R.id.tv_profile_mascot);
        if (tvMascot != null) {
            tvMascot.setText(prefs.isMascotTalkEnabled() ? "开" : "关");
        }

        boolean notifyOn = isNotificationListenerEnabled();
        tvProfileNotifyState.setText(notifyOn
                ? R.string.profile_notify_on : R.string.profile_notify_off);
        if (!notifyOn && !listenerRebindTried) {
            // 可能刚在系统设置里勾选完、服务还没重连：主动重绑一次，1.2 秒后再读状态。
            // 只在本页面生命周期里试一次，避免每次刷新都请求系统。
            listenerRebindTried = true;
            requestListenerRebind();
            profilePage.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    bindProfile();
                }
            }, 1200);
        }

        // 自动记账入口只显示最要紧的数字：还有几笔等用户确认，以及几笔只有通知没有账单
        int pendingCount = dao.countByStatus(Bill.STATUS_PENDING);
        int unreconCount = dao.countUnreconciled();
        final String autoState;
        if (pendingCount > 0 && unreconCount > 0) {
            autoState = getString(R.string.auto_status_both, pendingCount, unreconCount);
        } else if (pendingCount > 0) {
            autoState = getString(R.string.auto_status_pending_count, pendingCount);
        } else if (unreconCount > 0) {
            autoState = getString(R.string.auto_status_unrecon_only, unreconCount);
        } else {
            autoState = getString(R.string.auto_status_none);
        }
        tvProfileAutoState.setText(autoState);

        tvProfileReminderState.setText(prefs.isReminderEnabled()                ? getString(R.string.reminder_on, timeText(prefs.getReminderHour(), prefs.getReminderMinute()))
                : getString(R.string.profile_notify_off));
        tvProfileCloudState.setText(cloudStateText());
    }

    // ==================== 修改密码 ====================

    /**
     * 修改密码弹层。
     *
     * <p>服务端改密成功后会作废该账号所有设备的令牌，只补发一枚给当前设备。
     * 所以这里必须把本地 token 换成返回的新值——否则下一次同步就是 401，
     * 用户刚改完密码就看到「登录已过期」，会以为改坏了。
     */
    private void showChangePasswordSheet() {
        if (!prefs.hasValidCloudToken()) {
            Toast.makeText(this, R.string.pwd_need_login, Toast.LENGTH_SHORT).show();
            return;
        }
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_change_password, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        TextInputLayout tilOld = view.findViewById(R.id.til_pwd_old);
        TextInputLayout tilNew = view.findViewById(R.id.til_pwd_new);
        TextInputLayout tilConfirm = view.findViewById(R.id.til_pwd_confirm);
        EditText etOld = view.findViewById(R.id.et_pwd_old);
        EditText etNew = view.findViewById(R.id.et_pwd_new);
        EditText etConfirm = view.findViewById(R.id.et_pwd_confirm);
        MaterialButton confirm = view.findViewById(R.id.btn_pwd_confirm);
        MaterialButton cancel = view.findViewById(R.id.btn_pwd_cancel);

        view.findViewById(R.id.btn_pwd_cancel).setOnClickListener(v -> dialog.dismiss());
        // 忘了旧密码：不开新页面，直接换成「手机号 + 新密码」的重置弹层
        view.findViewById(R.id.tv_pwd_forgot).setOnClickListener(v -> {
            dialog.dismiss();
            showResetPasswordSheet();
        });

        // 失焦时才校验：不打断输入，也不会在输入框下面常驻一堆小字
        etNew.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus || etNew.length() == 0) {
                return;
            }
            List<String> problems = PasswordPolicy.check(etNew.getText().toString(), prefs.getUsername());
            tilNew.setError(problems.isEmpty() ? null : problems.get(0));
        });
        etConfirm.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus || etConfirm.length() == 0) {
                return;
            }
            tilConfirm.setError(etConfirm.getText().toString().equals(etNew.getText().toString())
                    ? null : getString(R.string.pwd_mismatch));
        });
        // 只要改动就清掉上一次的红色报错，避免用户改对了还挂着旧提示
        etOld.addTextChangedListener(new SimpleWatcher(() -> tilOld.setError(null)));
        etNew.addTextChangedListener(new SimpleWatcher(() -> {
            tilNew.setError(null);
            tilConfirm.setError(null);
        }));
        etConfirm.addTextChangedListener(new SimpleWatcher(() -> {
            if (etConfirm.getText().toString().equals(etNew.getText().toString())) {
                tilConfirm.setError(null);
            }
        }));
        // 键盘上的「完成」等同于点确认，不用先收起键盘再找按钮
        etConfirm.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                confirm.performClick();
                return true;
            }
            return false;
        });

        confirm.setOnClickListener(v -> {
            tilOld.setError(null);
            tilNew.setError(null);
            tilConfirm.setError(null);

            String oldPwd = etOld.getText().toString();
            String newPwd = etNew.getText().toString();
            String again = etConfirm.getText().toString();

            if (oldPwd.isEmpty()) {
                tilOld.setError(getString(R.string.pwd_empty_old));
                etOld.requestFocus();
                return;
            }
            if (newPwd.isEmpty()) {
                tilNew.setError(getString(R.string.pwd_empty_new));
                etNew.requestFocus();
                return;
            }
            // 和服务端同一套规则，先在本地拦掉，省一次往返
            List<String> problems = PasswordPolicy.check(newPwd, prefs.getUsername());
            if (!problems.isEmpty()) {
                tilNew.setError(problems.get(0));
                etNew.requestFocus();
                return;
            }
            if (newPwd.equals(oldPwd)) {
                tilNew.setError(getString(R.string.pwd_same));
                etNew.requestFocus();
                return;
            }
            if (!newPwd.equals(again)) {
                tilConfirm.setError(getString(R.string.pwd_mismatch));
                etConfirm.requestFocus();
                return;
            }

            hideKeyboard(v);
            // 提交期间两个按钮都锁住：既防重复提交，也避免用户以为「取消」能中止
            confirm.setEnabled(false);
            cancel.setEnabled(false);
            confirm.setText(R.string.pwd_changing);
            String token = prefs.getCloudToken();
            IO.execute(() -> {
                try {
                    AuthClient.AuthResult r = new AuthClient(AuthClient.DEFAULT_BASE_URL)
                            .changePassword(token, oldPwd, newPwd);
                    // 服务端会作废所有旧令牌，只给当前设备发新的，这里必须换成新令牌
                    prefs.saveCloudSession(r.userId, r.username, r.token, r.expiresAt);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        dialog.dismiss();
                        Toast.makeText(this, R.string.pwd_changed_note, Toast.LENGTH_LONG).show();
                    });
                } catch (AuthClient.AuthException e) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        confirm.setEnabled(true);
                        cancel.setEnabled(true);
                        confirm.setText(R.string.pwd_action_confirm);
                        String msg = e.getMessage() == null ? "" : e.getMessage();
                        if (e.status == 401 && msg.contains("旧密码")) {
                            tilOld.setError(msg);
                            etOld.requestFocus();
                        } else if (e.status == 401) {
                            // 令牌已失效：本地这份会话其实也废了，继续留在这个弹窗没有意义
                            prefs.logout();
                            dialog.dismiss();
                            bindProfile();
                            Toast.makeText(MainActivity.this,
                                    R.string.pwd_need_login, Toast.LENGTH_LONG).show();
                        } else if (e.status == 400 && !msg.isEmpty()) {
                            tilNew.setError(msg);
                            etNew.requestFocus();
                        } else {
                            Toast.makeText(MainActivity.this,
                                    getString(R.string.pwd_fail, msg), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            });
        });
        dialog.show();
        etOld.requestFocus();
    }

    /**
     * 「忘了旧密码」重置弹层：手机号 + 新密码。
     *
     * <p>不验证旧密码，改为核对注册时留的手机号——服务端解密比对，客户端只发号码本身。
     * 重置成功会作废该账号所有令牌，所以这里直接清本地登录态并退回登录页，
     * 让用户用新密码重新登，避免界面停在一个已经失效的会话上。
     */
    private void showResetPasswordSheet() {
        if (!prefs.hasValidCloudToken()) {
            Toast.makeText(this, R.string.pwd_need_login, Toast.LENGTH_SHORT).show();
            return;
        }
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_reset_password, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        TextView sub = view.findViewById(R.id.tv_rs_sub);
        sub.setText(getString(R.string.reset_sub_account, prefs.getUsername()));

        TextInputLayout tilPhone = view.findViewById(R.id.til_rs_phone);
        TextInputLayout tilNew = view.findViewById(R.id.til_rs_new);
        TextInputLayout tilConfirm = view.findViewById(R.id.til_rs_confirm);
        EditText etPhone = view.findViewById(R.id.et_rs_phone);
        EditText etNew = view.findViewById(R.id.et_rs_new);
        EditText etConfirm = view.findViewById(R.id.et_rs_confirm);
        MaterialButton submit = view.findViewById(R.id.btn_rs_submit);
        MaterialButton cancel = view.findViewById(R.id.btn_rs_cancel);

        cancel.setOnClickListener(v -> dialog.dismiss());
        etPhone.addTextChangedListener(new SimpleWatcher(() -> tilPhone.setError(null)));
        etNew.addTextChangedListener(new SimpleWatcher(() -> {
            tilNew.setError(null);
            tilConfirm.setError(null);
        }));
        etConfirm.addTextChangedListener(new SimpleWatcher(() -> {
            if (textOf(etConfirm).equals(textOf(etNew))) {
                tilConfirm.setError(null);
            }
        }));
        etConfirm.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.performClick();
                return true;
            }
            return false;
        });

        submit.setOnClickListener(v -> {
            tilPhone.setError(null);
            tilNew.setError(null);
            tilConfirm.setError(null);

            final String phone = PhoneUtil.normalize(textOf(etPhone));
            final String newPwd = textOf(etNew);
            final String again = textOf(etConfirm);

            if (phone.isEmpty()) {
                tilPhone.setError(getString(R.string.phone_empty));
                etPhone.requestFocus();
                return;
            }
            if (!PhoneUtil.isValid(phone)) {
                tilPhone.setError(getString(R.string.phone_invalid));
                etPhone.requestFocus();
                return;
            }
            List<String> problems = PasswordPolicy.check(newPwd, prefs.getUsername());
            if (!problems.isEmpty()) {
                tilNew.setError(problems.get(0));
                etNew.requestFocus();
                return;
            }
            if (!newPwd.equals(again)) {
                tilConfirm.setError(getString(R.string.pwd_mismatch));
                etConfirm.requestFocus();
                return;
            }

            hideKeyboard(v);
            submit.setEnabled(false);
            cancel.setEnabled(false);
            submit.setText(R.string.forgot_resetting);
            final String token = prefs.getCloudToken();
            IO.execute(() -> {
                try {
                    new AuthClient(AuthClient.DEFAULT_BASE_URL).resetWithToken(token, phone, newPwd);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        dialog.dismiss();
                        prefs.logout();
                        Toast.makeText(this, R.string.reset_ok, Toast.LENGTH_LONG).show();
                        startActivity(new Intent(this, LoginActivity.class));
                        finish();
                    });
                } catch (AuthClient.AuthException e) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        submit.setEnabled(true);
                        cancel.setEnabled(true);
                        submit.setText(R.string.forgot_action);
                        String msg = e.getMessage() == null ? "" : e.getMessage();
                        if (e.isNetworkError()) {
                            tilPhone.setError(getString(R.string.login_error_network));
                        } else if (e.status == 401 && msg.contains("手机号")) {
                            tilPhone.setError(msg);
                            etPhone.requestFocus();
                        } else if (e.status == 401) {
                            // 令牌失效：本地会话也没用了，回登录页重新登
                            prefs.logout();
                            dialog.dismiss();
                            Toast.makeText(MainActivity.this,
                                    R.string.pwd_need_login, Toast.LENGTH_LONG).show();
                            startActivity(new Intent(MainActivity.this, LoginActivity.class));
                            finish();
                        } else if (msg.contains("手机号") || msg.contains("绑定")) {
                            tilPhone.setError(msg);
                            etPhone.requestFocus();
                        } else if (msg.contains("密码")) {
                            tilNew.setError(msg);
                            etNew.requestFocus();
                        } else {
                            Toast.makeText(MainActivity.this,
                                    getString(R.string.pwd_old_forgot_fail, msg), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            });
        });

        dialog.show();
        etPhone.requestFocus();
    }

    /**
     * 绑定 / 换绑找回手机号。老账号（这个功能上线前注册的）从「我的」补一条。
     *
     * <p>要输登录密码：手机号是找回密码的凭据，光拿到一台没锁屏的手机不该能改它。
     * 打开时问一次服务端「有没有绑」，只拿布尔值，界面不显示号码本身。
     */
    private void showBindPhoneSheet() {
        if (!prefs.hasValidCloudToken()) {
            Toast.makeText(this, R.string.pwd_need_login, Toast.LENGTH_SHORT).show();
            return;
        }
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_bind_phone, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        TextView sub = view.findViewById(R.id.tv_bind_sub);
        TextInputLayout tilPhone = view.findViewById(R.id.til_bind_phone);
        TextInputLayout tilPwd = view.findViewById(R.id.til_bind_pwd);
        EditText etPhone = view.findViewById(R.id.et_bind_phone);
        EditText etPwd = view.findViewById(R.id.et_bind_pwd);
        MaterialButton submit = view.findViewById(R.id.btn_bind_submit);

        etPhone.addTextChangedListener(new SimpleWatcher(() -> tilPhone.setError(null)));
        etPwd.addTextChangedListener(new SimpleWatcher(() -> tilPwd.setError(null)));
        etPwd.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit.performClick();
                return true;
            }
            return false;
        });

        // 先按「未绑定」显示，问到服务端再改文案；问到之前不影响填表
        final String token = prefs.getCloudToken();
        IO.execute(() -> {
            try {
                boolean bound = new AuthClient(AuthClient.DEFAULT_BASE_URL).isPhoneBound(token);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    sub.setText(bound ? R.string.bind_sub_bound : R.string.bind_sub_unbound);
                });
            } catch (AuthClient.AuthException ignored) {
                // 状态问不到就保持默认文案，不打断用户操作
            }
        });

        submit.setOnClickListener(v -> {
            tilPhone.setError(null);
            tilPwd.setError(null);
            final String phone = PhoneUtil.normalize(textOf(etPhone));
            final String pwd = textOf(etPwd);

            if (phone.isEmpty()) {
                tilPhone.setError(getString(R.string.phone_empty));
                etPhone.requestFocus();
                return;
            }
            if (!PhoneUtil.isValid(phone)) {
                tilPhone.setError(getString(R.string.phone_invalid));
                etPhone.requestFocus();
                return;
            }
            if (pwd.isEmpty()) {
                tilPwd.setError(getString(R.string.login_error_password_empty));
                etPwd.requestFocus();
                return;
            }

            hideKeyboard(v);
            submit.setEnabled(false);
            submit.setText(R.string.pwd_changing);
            IO.execute(() -> {
                try {
                    new AuthClient(AuthClient.DEFAULT_BASE_URL).bindPhone(token, phone, pwd);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        dialog.dismiss();
                        Toast.makeText(this, R.string.bind_ok, Toast.LENGTH_SHORT).show();
                    });
                } catch (AuthClient.AuthException e) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        submit.setEnabled(true);
                        submit.setText(R.string.bind_action);
                        String msg = e.getMessage() == null ? "" : e.getMessage();
                        if (e.isNetworkError()) {
                            tilPwd.setError(getString(R.string.login_error_network));
                        } else if (e.status == 401 && msg.contains("密码")) {
                            tilPwd.setError(msg);
                            etPwd.requestFocus();
                        } else if (e.status == 401) {
                            prefs.logout();
                            dialog.dismiss();
                            Toast.makeText(MainActivity.this,
                                    R.string.pwd_need_login, Toast.LENGTH_LONG).show();
                            startActivity(new Intent(MainActivity.this, LoginActivity.class));
                            finish();
                        } else if (msg.contains("手机号")) {
                            tilPhone.setError(msg);
                            etPhone.requestFocus();
                        } else {
                            Toast.makeText(MainActivity.this,
                                    getString(R.string.bind_fail, msg), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            });
        });

        dialog.show();
        etPhone.requestFocus();
    }

    private static String textOf(EditText et) {
        return et.getText() == null ? "" : et.getText().toString();
    }

    private void hideKeyboard(View anchor) {        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(anchor.getWindowToken(), 0);
        }
    }

    /** 只关心「内容变了」，用来清掉过期报错 */
    private static class SimpleWatcher implements TextWatcher {
        private final Runnable action;

        SimpleWatcher(Runnable action) {
            this.action = action;
        }

        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            action.run();
        }
    }
    // ==================== 云同步 ====================

    /** 「我的」页右上角那行小字：没登录 / 同步中 / 几点同步过 / 失败 */
    private String cloudStateText() {
        if (!prefs.hasValidCloudToken()) {
            return getString(R.string.cloud_state_off);
        }
        String error = prefs.getLastSyncError();
        long at = prefs.getLastSyncAt();
        if (!error.isEmpty() && at == 0) {
            return getString(R.string.cloud_state_failed);
        }
        if (at <= 0) {
            return getString(R.string.cloud_state_never);
        }
        String time = new java.text.SimpleDateFormat("HH:mm", Locale.CHINA)
                .format(new java.util.Date(at));
        return !error.isEmpty()
                ? getString(R.string.cloud_state_failed)
                : getString(R.string.cloud_state_done, time);
    }

    /** 点「云同步」：立刻同步一次，结果用 Toast 告诉用户 */
    private void syncNowFromProfile() {
        if (!prefs.hasValidCloudToken()) {
            Toast.makeText(this, R.string.cloud_sync_need_login, Toast.LENGTH_SHORT).show();
            return;
        }
        tvProfileCloudState.setText(R.string.cloud_state_syncing);
        Toast.makeText(this, R.string.cloud_sync_running, Toast.LENGTH_SHORT).show();
        SyncManager.get(this).syncNow(result -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (result.ok) {
                String msg = result.applied > 0
                        ? getString(R.string.cloud_sync_done, result.pushed, result.applied)
                        : getString(R.string.cloud_sync_up_to_date, result.pushed);
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                refreshAll();
            } else {
                Toast.makeText(this, getString(R.string.cloud_sync_failed, result.message),
                        Toast.LENGTH_LONG).show();
            }
            tvProfileCloudState.setText(cloudStateText());
        });
    }

    private void confirmLogout() {
        showConfirmSheet(R.string.account_logout, R.string.account_logout_confirm,
                R.string.account_logout_yes, true, () -> {
                    // 令牌要在 prefs.logout() 清掉之前取出来
                    final String token = prefs.getCloudToken();
                    // 退出登录必须把每日提醒与月度统计 Job 一起停掉：
                    // 闹钟只认 isReminderEnabled()，不认登录态——不取消的话，
                    // 之后每天仍会把「本月还剩 ¥xxx」推到锁屏通知栏，
                    // 多用户共用设备时等于泄露账单金额，而且此时点通知也进不去首页。
                    // 注意顺序：先写当前账号的 Prefs，再 logout；分账号后 logout 会切到 guest。
                    ReminderScheduler.disable(this);
                    // Job 同理；开关也一起关掉，否则重新登录后 UI 显示「已开启」
                    // 而 Job 早已被取消，状态对不上
                    prefs.setMonthlyJobEnabled(false);
                    SyncManager.get(this).requestSync();
                    StatsJobScheduler.cancel(this);
                    // 云同步的周期任务也要停：没令牌时它每次都会立刻失败，白唤醒
                    SyncJobScheduler.cancel(this);
                    prefs.logout();
                    // 顺带把服务端这条令牌作废：只删本地的话，令牌还能用满 30 天。
                    // 异步执行，失败也不拦退出流程。
                    if (!token.isEmpty()) {
                        new Thread(() ->
                                new com.jzteam.ledger.net.AuthClient(
                                        com.jzteam.ledger.net.AuthClient.DEFAULT_BASE_URL)
                                        .logout(token)).start();
                    }
                    Intent intent = new Intent(MainActivity.this, LoginActivity.class);
                    intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    startActivity(intent);
                    finish();
                });
    }

    private String timeText(int hour, int minute) {
        return String.format(java.util.Locale.CHINA, "%02d:%02d", hour, minute);
    }

    /** 导出弹层：保存到文件 或 直接分享 */
    private void showExportSheet() {
        showInfoSheet(getString(R.string.export_sheet_title, currentMonth),
                getString(R.string.export_sheet_desc),
                R.string.export_share, this::shareCsv,
                R.string.export_save, this::exportCsv);
    }

    /** 分享：写缓存文件 → 系统分享面板（FileProvider，不申请存储权限） */
    private void shareCsv() {
        final String ym = currentMonth;
        // 用 applicationContext：子线程里拿着 Activity 引用容易泄漏
        final android.content.Context appCtx = getApplicationContext();
        IO.execute(() -> {
            try {
                java.io.File file = com.jzteam.ledger.export.CsvExporter.export(appCtx, ym);
                runOnUiThread(() -> {
                    // 期间用户可能已经退出页面，Toast 与 startActivity 都会抛
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    if (file == null) {
                        Toast.makeText(this, R.string.export_share_empty, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    com.jzteam.ledger.export.CsvExporter.share(this, ym, file);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    Toast.makeText(this, R.string.export_share_failed,
                            Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    /** 每日提醒：开关 + 时间（半小时步进），保存即排闹钟 */
    private void showReminderSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_reminder, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        final boolean[] enabled = {prefs.isReminderEnabled()};
        final int[] time = {prefs.getReminderHour(), prefs.getReminderMinute()};

        SwitchMaterial sw = view.findViewById(R.id.sw_reminder);
        TextView tvTime = view.findViewById(R.id.tv_reminder_time);
        Runnable render = () -> {
            sw.setChecked(enabled[0]);
            tvTime.setText(timeText(time[0], time[1]));
            tvTime.setAlpha(enabled[0] ? 1f : 0.35f);
        };

        sw.setOnCheckedChangeListener((b, checked) -> {
            enabled[0] = checked;
            render.run();
        });
        view.findViewById(R.id.btn_reminder_minus).setOnClickListener(v -> {
            shiftTime(time, -30);
            render.run();
        });
        view.findViewById(R.id.btn_reminder_plus).setOnClickListener(v -> {
            shiftTime(time, 30);
            render.run();
        });
        view.findViewById(R.id.btn_reminder_cancel).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_reminder_save).setOnClickListener(v -> {
            dialog.dismiss();
            if (enabled[0]) {
                boolean exact = ReminderScheduler.setReminder(this, time[0], time[1]);
                Toast.makeText(this, exact ? R.string.reminder_saved : R.string.reminder_no_exact,
                        Toast.LENGTH_LONG).show();
            } else {
                ReminderScheduler.disable(this);
                Toast.makeText(this, R.string.reminder_saved, Toast.LENGTH_SHORT).show();
            }
            bindProfile();
        });
        render.run();
        dialog.show();
    }

    private void shiftTime(int[] time, int deltaMinutes) {
        int total = (time[0] * 60 + time[1] + deltaMinutes + 24 * 60) % (24 * 60);
        time[0] = total / 60;
        time[1] = total % 60;
    }

    /** 导出：走系统文件选择器，不需要存储权限，用户自己决定存哪 */
    private void exportCsv() {
        // 判空用 COUNT(*)，不必为此把全表拉进内存（原来这里查一次全表，
        // onActivityResult 里又查一次，两次结果第一次还直接丢掉）
        IO.execute(() -> {
            final int total = dao.count();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (total == 0) {
                    Toast.makeText(this, R.string.profile_export_empty, Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("text/csv");
                intent.putExtra(Intent.EXTRA_TITLE, "小账本账单_" + currentMonth + ".csv");
                startActivityForResult(intent, REQ_EXPORT_CSV);
            });
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQ_EXPORT_CSV) {
            exportToUri(uri);
        } else if (requestCode == REQ_IMPORT_CSV) {
            handleImport(uri);
        }
    }

    /** 查库 + 拼 CSV + 写文件全在子线程；主线程只弹结果 */
    private void exportToUri(Uri uri) {
        Toast.makeText(this, R.string.csv_export_doing, Toast.LENGTH_SHORT).show();
        final android.content.Context appCtx = getApplicationContext();
        IO.execute(() -> {
            try {
                List<Bill> all = dao.queryAll();
                String csv = com.jzteam.ledger.export.CsvExporter.buildCsv(appCtx, all);
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    if (os == null) {
                        throw new IllegalStateException("empty stream");
                    }
                    os.write(csv.getBytes("UTF-8"));
                    os.flush();
                }
                final int size = all.size();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    Toast.makeText(this, getString(R.string.profile_export_done, size),
                            Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    Toast.makeText(this, R.string.profile_export_fail, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    /** 导入上限：8MB。超过就明确报错，而不是静默截断后照常提示「已导入 N 笔」 */
    private static final int IMPORT_MAX_BYTES = 8 * 1024 * 1024;

    /** 导入：系统文件选择器 → 解析 → 预览 → 确认后落库 */
    private void importCsv() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "text/csv", "text/comma-separated-values", "text/plain",
                "application/csv", "application/vnd.ms-excel", "application/octet-stream",
                // 银行导出的流水通常是 PDF
                "application/pdf",
                // 微信新版账单是 xlsx，不列出来的话部分机型的选择器里是灰的
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"});
        startActivityForResult(intent, REQ_IMPORT_CSV);
    }

    /**
     * 读文件 + 查已有单号 + 全量解析都在子线程。
     * <p>
     * 原来这一整段跑在主线程：读 8MB 文件、拉全表、解析成 {@code List<List<String>>}，
     * 导入支付宝/微信一年账单时必然 ANR。
     */
    private void handleImport(Uri uri) {
        Toast.makeText(this, R.string.import_parsing, Toast.LENGTH_SHORT).show();
        IO.execute(() -> {
            byte[] data;
            try (InputStream is = getContentResolver().openInputStream(uri);
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                if (is == null) {
                    throw new IllegalStateException("no stream");
                }
                byte[] buffer = new byte[8192];
                int read;
                while ((read = is.read(buffer)) > 0) {
                    bos.write(buffer, 0, read);
                    if (bos.size() > IMPORT_MAX_BYTES) {
                        // 明确中止并告知用户，绝不能截断后照常解析——
                        // 那会让用户以为「已导入 N 笔」是完整结果
                        runOnUiThread(() -> {
                            if (!isFinishing() && !isDestroyed()) {
                                Toast.makeText(this, R.string.import_too_large,
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                        return;
                    }
                }
                data = bos.toByteArray();
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, R.string.import_fail, Toast.LENGTH_SHORT).show();
                    }
                });
                return;
            }

            Set<String> existing = dao.allExtIds();
            final BillImporter.Result result;
            try {
                if (BillImporter.isPdf(data)) {
                    String text = BankPdfTextExtractor.extract(getApplicationContext(), data);
                    result = BillImporter.parseBankText(text, existing);
                } else if (BillImporter.isXlsx(data)) {
                    // 微信新版账单是 xlsx（zip 包），按文件头判断，不依赖后缀和 MIME——
                    // 用户从邮箱下载时文件名经常被改成 download、download(1) 这种
                    result = BillImporter.parseXlsx(data, existing);
                } else {
                    result = BillImporter.parse(BillImporter.decode(data), existing);
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    Toast.makeText(this, R.string.import_fail, Toast.LENGTH_LONG).show();
                });
                return;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (result.bills.isEmpty()) {
                    int msg = result.duplicates > 0
                            ? R.string.import_all_dup
                            : "pdf_empty".equals(result.error)
                            ? R.string.import_pdf_empty
                            : "no_bank_rows".equals(result.error)
                            ? R.string.import_bank_none
                            : R.string.import_none;
                    Toast.makeText(this, result.duplicates > 0
                                    ? getString(msg, result.duplicates) : getString(msg),
                            Toast.LENGTH_LONG).show();
                    return;
                }
                // 先只读地算一遍对账：预览里要能看出「其中多少笔其实已经记过了」
                Reconciler.Plan plan = Reconciler.plan(dao, result.bills,
                        result.dateFrom, result.dateTo);
                showImportSheet(result, plan);
            });
        });
    }

    /** 导入结果用底部弹层呈现：大号合计 + 一行明细，比系统白框更贴整体风格 */
    private void showImportSheet(BillImporter.Result result, Reconciler.Plan plan) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_import, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        ((TextView) view.findViewById(R.id.tv_import_source))
                .setText(getString(R.string.import_source, result.source));
        ((TextView) view.findViewById(R.id.tv_import_expense))
                .setText(MoneyUtil.format(result.expenseSum));
        ((TextView) view.findViewById(R.id.tv_import_income))
                .setText(MoneyUtil.format(result.incomeSum));
        ((TextView) view.findViewById(R.id.tv_import_expense_count))
                .setText(getString(R.string.import_count, result.expenseCount));
        ((TextView) view.findViewById(R.id.tv_import_income_count))
                .setText(getString(R.string.import_count, result.incomeCount));
        ((TextView) view.findViewById(R.id.tv_import_skipped)).setText(
                result.duplicates + result.skipped == 0 && result.internalTransfers == 0
                        ? getString(R.string.import_clean_line)
                        : result.internalTransfers > 0
                        ? getString(R.string.import_skipped_line_internal,
                        result.duplicates, result.skipped, result.internalTransfers)
                        : getString(R.string.import_skipped_line, result.duplicates, result.skipped));

        TextView reconView = view.findViewById(R.id.tv_import_recon);
        if (plan == null || plan.total() == 0) {
            reconView.setVisibility(View.GONE);
        } else {
            reconView.setText(getString(R.string.import_recon_preview,
                    plan.matched, plan.inserted, plan.conflicts));
        }

        view.findViewById(R.id.btn_import_cancel).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_import_confirm).setOnClickListener(v -> {
            dialog.dismiss();
            // 批量写库放子线程 + 单事务：要么全成功，要么一条不写，
            // 中途失败不会留下「导入了一半」的中间状态
            IO.execute(() -> {
                // 补单号 / 新增 / 冲突退回待确认，全部在同一个子线程里按计划执行
                final Reconciler.Result rr = Reconciler.apply(dao, plan);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    Toast.makeText(this, getString(R.string.import_done_recon,
                                    rr.inserted, rr.matched, rr.conflicts + rr.notifyOnly),
                            Toast.LENGTH_LONG).show();
                    refreshAll();
                    bindProfile();
                    BillEvents.notifyChanged();
                    // 导入的几十上百条不该等用户手动同步
                    SyncManager.get(this).requestSync();
                });
            });
        });
        dialog.show();
    }

    /** 打赏：收款码 + 说明，单独弹层，避免和普通提示共用纯文字布局 */
    private void showTipSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_tip, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);
        view.findViewById(R.id.btn_tip_close).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.tv_tip_issue).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://gitee.com/jz-team-dev/jz-internet/issues")));
            } catch (Exception e) {
                Toast.makeText(this, R.string.tip_sheet_issue_error, Toast.LENGTH_SHORT).show();
            }
        });
        dialog.show();
        dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    /** 通用信息弹层：一个或两个按钮 */
    private void showInfoSheet(int titleRes, String body, int secondaryRes, int primaryRes,
                              Runnable onPrimary) {
        showInfoSheet(getString(titleRes), body, secondaryRes, null, primaryRes, onPrimary);
    }

    /** 额外支持次按钮自己的动作（导出：保存 / 分享） */
    private void showInfoSheet(String title, String body, int secondaryRes, Runnable onSecondary,
                               int primaryRes, Runnable onPrimary) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_info, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        ((TextView) view.findViewById(R.id.tv_sheet_title)).setText(title);
        ((TextView) view.findViewById(R.id.tv_sheet_body)).setText(body);

        TextView secondary = view.findViewById(R.id.btn_sheet_secondary);
        if (secondaryRes == 0) {
            secondary.setVisibility(View.GONE);
        } else {
            secondary.setText(secondaryRes);
            secondary.setOnClickListener(v -> {
                dialog.dismiss();
                if (onSecondary != null) {
                    onSecondary.run();
                }
            });
        }

        TextView primary = view.findViewById(R.id.btn_sheet_primary);
        primary.setText(primaryRes);
        primary.setOnClickListener(v -> {
            dialog.dismiss();
            if (onPrimary != null) {
                onPrimary.run();
            }
        });
        dialog.show();

        // 正文过长时限制高度，让弹层内部滚动，按钮始终可见
        ScrollView scroll = view.findViewById(R.id.scroll_sheet);
        int maxHeight = Math.round(getResources().getDisplayMetrics().heightPixels * 0.52f);
        scroll.post(() -> {
            if (scroll.getHeight() > maxHeight) {
                ViewGroup.LayoutParams lp = scroll.getLayoutParams();
                lp.height = maxHeight;
                scroll.setLayoutParams(lp);
            }
        });
    }

    /** 通用确认弹层：危险操作按钮为红色 */
    private void showConfirmSheet(int titleRes, int messageRes, int okRes, boolean danger,
                                  Runnable onConfirm) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_confirm, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        ((TextView) view.findViewById(R.id.tv_confirm_title)).setText(titleRes);
        ((TextView) view.findViewById(R.id.tv_confirm_message)).setText(messageRes);

        com.google.android.material.button.MaterialButton ok = view.findViewById(R.id.btn_confirm_ok);
        ok.setText(okRes);
        if (!danger) {
            ok.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.brand_primary)));
        }
        view.findViewById(R.id.btn_confirm_cancel).setOnClickListener(v -> dialog.dismiss());
        ok.setOnClickListener(v -> {
            dialog.dismiss();
            if (onConfirm != null) {
                onConfirm.run();
            }
        });
        dialog.show();
    }

    /** 主动请求系统重新绑定监听服务；未授权时请求是无害的，系统不会绑 */
    private void requestListenerRebind() {
        try {
            // requestRebind 是 API 24 才有的静态方法，minSdk 21 必须先判版本
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                NotificationListenerService.requestRebind(new ComponentName(
                        this, com.jzteam.ledger.service.PayNotificationService.class));
            }
        } catch (Exception ignored) {
            // 个别 ROM 上这个调用会抛，忽略即可，不影响手动去设置里授权
        }
    }

    /**
     * 通知使用权是否生效。
     * <p>
     * 判定分两层，任一成立就算已开启：
     * 1）系统设置里勾选了本应用（官方 API + 直接读 Settings.Secure，兼容部分 ROM
     *    上 {@code getEnabledListenerPackages} 返回空的情况）；
     * 2）监听服务真的连上过——系统只会在授权后才绑定它，连上就是铁证。
     * 只看第 1 层就会出现「明明授权了却显示未开启」。
     */
    private boolean isNotificationListenerEnabled() {
        return isListenerEnabledInSettings() || prefs.isNotifyListenerConnected();
    }

    private boolean isListenerEnabledInSettings() {
        try {
            Set<String> packages = NotificationManagerCompat.from(this)
                    .getEnabledListenerPackages(this);
            if (packages != null && packages.contains(getPackageName())) {
                return true;
            }
        } catch (Exception ignored) {
            // 个别 ROM 上这个 API 本身会抛，继续走下面的兜底
        }
        try {
            String flat = Settings.Secure.getString(getContentResolver(),
                    "enabled_notification_listeners");
            if (flat != null && !flat.isEmpty()) {
                String me = com.jzteam.ledger.service.PayNotificationService.class.getName();
                for (String item : flat.split(":")) {
                    String trimmed = item.trim();
                    // 标准写法是「包名/服务全名」；有的 ROM 只写包名
                    if (trimmed.equals(getPackageName())
                            || (trimmed.startsWith(getPackageName() + "/") && trimmed.contains(me))) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void showNotifyDialog() {
        boolean enabled = isNotificationListenerEnabled();
        String body = getString(R.string.notify_dialog_desc)
                + "\n\n" + getString(R.string.notify_dialog_status,
                        getString(enabled ? R.string.profile_notify_on : R.string.profile_notify_off))
                + "\n\n" + getString(R.string.notify_dialog_path);
        showInfoSheet(R.string.notify_dialog_title, body,
                R.string.notify_dialog_cancel,
                enabled ? R.string.notify_dialog_disable : R.string.notify_dialog_open,
                this::openNotificationListenerSettings);
    }

    /**
     * 打开「通知使用权」系统设置页。
     * <p>
     * {@code Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS} 是 API 22 才有的 action，
     * 而本应用 minSdk 21——在 Android 5.0 上直接 start 会抛
     * {@code ActivityNotFoundException}，用户点一下「去授权」就闪退。
     * API 21 上没有这个独立设置页，退回应用详情页（同样能进到权限设置）。
     */
    private void openNotificationListenerSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } else {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        }
    }

    private void showPrivacyPolicy() {
        showInfoSheet(R.string.privacy_title, getString(R.string.privacy_body),
                0, R.string.notify_dialog_ok, null);
    }

    private void confirmClearAll() {
        showConfirmSheet(R.string.profile_clear_data, R.string.profile_clear_confirm,
                R.string.delete_confirm_yes, true, () -> {
                    int count = dao.deleteAll();
                    Toast.makeText(this, getString(R.string.profile_cleared) + " · " + count,
                            Toast.LENGTH_SHORT).show();
                    refreshAll();
                    bindProfile();
                    BillEvents.notifyChanged();
                    // 清空也要同步：deleteAll 记的是墓碑，推上去云端才会一起清掉
                    SyncManager.get(this).requestSync();
                });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 分类可能在分类管理页被改过，回来先刷新静态表再刷界面
        Category.refresh(this);
        refreshAll();
        // 首页可见时兜底启动截图监听：如果通知监听服务没在运行（比如被系统回收），
        // 截图监听会跟着失效；这里至少让用户回到 App 时立刻扫描最近一小时的截图。
        ScreenshotWatcher.sync(this);
        // 从编辑页回来时分类账单还开着：账可能改了/删了，重查一次
        if (categorySheet != null && categorySheet.isShowing()) {
            loadCategoryBills();
        }
        if (profilePage.getVisibility() == View.VISIBLE) {
            bindProfile();
        }
        // 回到前台补一次云同步：5 分钟内不重复拉，失败不弹窗（状态显示在「我的」页）
        SyncManager.get(this).syncIfStale();
        // 自动同步是后台发生的，没有等待者；注册观察者，拉回数据后立刻刷新界面
        SyncManager.get(this).addObserver(syncObserver);
        // 同理：自动记账也在后台落库，前台可见时要立刻跟上，不能等下次 onResume
        BillEvents.register(billsChanged);
        // 应用内更新：从“安装未知应用”设置页回来时继续安装；
        // 每个首页实例检查一次，退出后重新进首页会再查（同一版本仍只弹一次）
        UpdateManager.get(this).resumePendingInstall(this);
        if (!updateCheckTried) {
            updateCheckTried = true;
            UpdatePrompt.check(this, false);
        }
        // 悬浮加号的浮动动画在后台被暂停，回前台接着跑
        if (coinFloat != null && coinFloat.isPaused()) {
            coinFloat.resume();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        SyncManager.get(this).removeObserver(syncObserver);
        // 截图/通知可能在后台继续入账；页面已经不可见，必须注销，
        // 否则 BillEvents 会在已销毁的 Activity 上 refreshAll，直接闪退。
        BillEvents.unregister(billsChanged);
        // 页面不可见时停掉无限动画：后台空跑只耗电不产生任何画面
        if (coinFloat != null && coinFloat.isRunning()) {
            coinFloat.pause();
        }
    }

    public String getCurrentMonth() {
        return currentMonth;
    }

    public void switchMonth(String ym) {
        currentMonth = ym;
        tvMonth.setText(DateFormat.month(this, currentMonth));
        refreshAll();
    }

    /** 列表增删改之后由 Fragment 调用，保证顶部数字立刻变 */
    public void refreshSummary() {
        final String ym = currentMonth;
        // 两次 SUM 放后台：onResume 会频繁调用，账单多时主线程查库会掉帧
        DbExecutor.io(() -> {
            final long expense = dao.sumByMonth(ym, Bill.TYPE_EXPENSE);
            final long income = dao.sumByMonth(ym, Bill.TYPE_INCOME);
            DbExecutor.main(() -> {
                // 期间可能已经切月/页面销毁，拿到的旧结果直接丢弃
                if (isFinishing() || isDestroyed() || !ym.equals(currentMonth)) {
                    return;
                }
                tvTotalExpense.setText(MoneyUtil.format(expense));
                tvTotalIncome.setText(MoneyUtil.format(income));
                tvBalance.setText(MoneyUtil.format(income - expense));
                bindBudget(expense);
            });
        });
    }

    /** 后台落账的回调：主线程，直接刷 */
    private final BillEvents.Listener billsChanged = this::refreshAll;

    private void refreshAll() {
        // BillEvents 的回调可能比 onPause/onDestroy 晚到；页面已销毁时不再碰 FragmentManager
        if (isFinishing() || isDestroyed()) {
            return;
        }
        refreshSummary();
        for (Fragment f : getSupportFragmentManager().getFragments()) {
            if (f instanceof BillListFragment) {
                ((BillListFragment) f).refresh();
            } else if (f instanceof StatsFragment) {
                ((StatsFragment) f).refresh();
            }
        }
    }

    /**
     * 预算卡：总额 / 已用 / 已用比例 / 剩余，四者与进度条同一份数值。
     * 之前的写法只把「剩余」和「49% / ¥1000」拼在一行里，用户看不出百分比是谁的比例；
     * 现在顶部说总额，中部一条进度条，底部左右分别是已用（带比例）与剩余。
     */
    private void bindBudget(long expense) {
        long budget = prefs.getBudget(currentMonth);
        if (budget <= 0) {
            tvBudgetLeft.setText(R.string.budget_set_prompt);
            tvBudgetLeft.setTextColor(ContextCompat.getColor(this, R.color.text_sub));
            tvBudgetTotal.setText(R.string.budget_card_edit);
            tvBudgetUsed.setText("");
            tvBudgetRemain.setText("");
            pbBudget.setProgress(0);
            pbBudget.setProgressTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.brand_primary)));
            return;
        }
        long remain = budget - expense;
        boolean over = remain < 0;

        tvBudgetLeft.setText(getString(R.string.budget_card_title, MoneyUtil.format(budget)));
        tvBudgetLeft.setTextColor(ContextCompat.getColor(this, R.color.text_main));
        tvBudgetTotal.setText(R.string.budget_card_edit);

        // 千分位百分比，保留一位小数：493/1000 读作 49.3%，和进度条的 49.3% 完全一致
        long tenth = Math.min(99999L, expense * 1000L / budget);
        String pctText = (tenth / 10) + "." + (tenth % 10);
        tvBudgetUsed.setText(getString(R.string.budget_used_format, MoneyUtil.format(expense), pctText));
        tvBudgetUsed.setTextColor(ContextCompat.getColor(this, over ? R.color.expense_red : R.color.text_sub));

        tvBudgetRemain.setText(over
                ? getString(R.string.budget_over_format, MoneyUtil.format(-remain))
                : getString(R.string.budget_remain_format, MoneyUtil.format(remain)));
        tvBudgetRemain.setTextColor(ContextCompat.getColor(this, over ? R.color.expense_red : R.color.text_main));

        int progress = (int) Math.min(1000L, expense * 1000L / budget);
        pbBudget.setProgress(progress);
        // 超支时用 40% 透明度的红，避免一条满格大红条抢走整页注意力
        int barColor = ContextCompat.getColor(this, over ? R.color.expense_red : R.color.brand_primary);
        if (over) {
            barColor = (0x66 << 24) | (barColor & 0x00FFFFFF);
        }
        pbBudget.setProgressTintList(ColorStateList.valueOf(barColor));
    }

    /**
     * 年月选择面板：顶部切年份，下面 4×3 十个月，点月份直接跳转。
     * <p>
     * 旧版本只列最近 6 个月且不能换年份，导入更早的账单后没法回看；
     * 现在年份可任意前后翻，任何年月都能一步跳到。
     */
    private void showMonthPickerDialog() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.dialog_month_picker, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        final TextView tvYear = view.findViewById(R.id.tv_picker_year);
        final GridLayout grid = view.findViewById(R.id.grid_months);
        final MaterialButton btnBack = view.findViewById(R.id.btn_back_current);
        final int[] year = {DateUtil.parseYear(currentMonth)};

        view.findViewById(R.id.btn_year_prev).setOnClickListener(v -> {
            year[0]--;
            renderMonthPicker(dialog, tvYear, grid, year[0]);
        });
        view.findViewById(R.id.btn_year_next).setOnClickListener(v -> {
            year[0]++;
            renderMonthPicker(dialog, tvYear, grid, year[0]);
        });
        btnBack.setText(getString(R.string.month_picker_back,
                DateFormat.month(this, DateUtil.currentMonth())));
        btnBack.setOnClickListener(v -> {
            dialog.dismiss();
            switchMonth(DateUtil.currentMonth());
        });

        renderMonthPicker(dialog, tvYear, grid, year[0]);
        dialog.show();
    }

    /** 渲染某一年的 12 个月：选中月用实心胶囊，本月但不是选中月时用主色文字提示 */
    private void renderMonthPicker(BottomSheetDialog dialog, TextView tvYear,
                                   GridLayout grid, int year) {
        tvYear.setText(getString(R.string.month_picker_year, year));
        grid.removeAllViews();

        String anchor = DateUtil.currentMonth();
        int padV = dp(10);
        int margin = dp(4);

        for (int m = 1; m <= 12; m++) {
            String ym = year + "-" + (m < 10 ? "0" : "") + m;
            boolean selected = ym.equals(currentMonth);
            boolean isCurrentMonth = ym.equals(anchor);

            TextView chip = new TextView(this);
            chip.setText(getString(R.string.month_cell, m));
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, padV, 0, padV);
            chip.setTextSize(13f);
            chip.setBackgroundResource(selected ? R.drawable.bg_chip_brand : R.drawable.bg_chip_soft);
            chip.setTextColor(ContextCompat.getColor(this,
                    selected ? R.color.glyph_on
                            : isCurrentMonth ? R.color.brand_primary : R.color.text_main));

            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = 0;
            lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            lp.setMargins(margin, margin, margin, margin);
            chip.setLayoutParams(lp);

            chip.setOnClickListener(v -> {
                dialog.dismiss();
                switchMonth(ym);
            });
            grid.addView(chip);
        }
    }
    /** 统计页「分类账单」弹层的内容视图，范围切换/排序后要在它上面找控件 */
    private View categorySheetView;

    // ==================== 统计页：分类账单 ====================

    /**
     * 点统计页的分类排行后弹出该分类的账单。
     * <p>
     * 默认只看当前月（统计页本身就是月维度），可以切「全部」看历史；
     * 排序与首页列表共用 {@link Prefs#getBillOrder()}，改一边另一边也跟着变。
     */
    public void showCategoryBillsSheet(int type, String category) {
        if (category == null || category.isEmpty()) {
            return;
        }
        if (categorySheet != null && categorySheet.isShowing()) {
            categorySheet.dismiss();
        }

        final BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_category_bills, null);
        // 留出顶部一小条统计页做背景，和效果图一致；过高会盖住状态栏
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        view.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(screenHeight * 0.92f)));
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        categorySheet = dialog;
        categorySheetView = view;
        categorySheetType = type;
        categorySheetCategory = category;
        categorySheetMonth = true;
        categorySheetLoadSeq = 0;

        ((TextView) view.findViewById(R.id.tv_cat_bills_name)).setText(category);

        // 图标现在是水彩贴纸位图，染色会把它压成单色剪影；底板改走主题 token
        ImageView icon = view.findViewById(R.id.iv_cat_bills_icon);
        icon.setImageResource(Category.iconOf(type, category));
        icon.setColorFilter(null);
        GradientDrawable iconBox = new GradientDrawable();
        iconBox.setShape(GradientDrawable.RECTANGLE);
        iconBox.setCornerRadius(dp(14));
        iconBox.setColor(ContextCompat.getColor(this, R.color.chip_bg));
        view.findViewById(R.id.box_cat_bills_icon).setBackground(iconBox);

        categorySheetAdapter = new BillAdapter();
        ListView list = view.findViewById(R.id.list_cat_bills);
        list.setAdapter(categorySheetAdapter);
        list.setOnItemClickListener((parent, row, position, id) -> {
            Bill bill = categorySheetAdapter.getBillAt(position);
            if (bill == null) {
                return;
            }
            Intent intent = new Intent(this, AddBillActivity.class);
            intent.putExtra(AddBillActivity.EXTRA_BILL_ID, bill.id);
            startActivity(intent);
        });

        view.findViewById(R.id.btn_cat_bills_close).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_scope_month).setOnClickListener(v -> setCategoryScope(true));
        view.findViewById(R.id.btn_scope_all).setOnClickListener(v -> setCategoryScope(false));

        TextView sortLabel = view.findViewById(R.id.tv_cat_bills_sort);
        sortLabel.setText(SortSheet.label(this, prefs.getBillOrder()));
        view.findViewById(R.id.btn_cat_bills_sort).setOnClickListener(v ->
                SortSheet.show(this, prefs.getBillOrder(), order -> {
                    prefs.setBillOrder(order);
                    SyncManager.get(this).requestSync();
                    sortLabel.setText(SortSheet.label(this, order));
                    // 首页两个列表也跟随同一个排序
                    refreshAll();
                    loadCategoryBills();
                }));

        dialog.setOnDismissListener(d -> {
            if (categorySheet == dialog) {
                categorySheet = null;
                categorySheetView = null;
                categorySheetAdapter = null;
                // 作废还在路上的查询结果
                categorySheetLoadSeq++;
            }
        });

        applyCategoryScope();
        loadCategoryBills();
        dialog.show();

        // BottomSheetDialog 默认只展开到 peekHeight，这里显式撑到 92% 屏高，
        // 否则列表只剩半屏，看起来像被压扁了
        View bottomSheet = dialog.findViewById(
                com.google.android.material.R.id.design_bottom_sheet);
        if (bottomSheet != null) {
            int target = Math.round(screenHeight * 0.92f);
            ViewGroup.LayoutParams lp = bottomSheet.getLayoutParams();
            lp.height = target;
            bottomSheet.setLayoutParams(lp);
            com.google.android.material.bottomsheet.BottomSheetBehavior<View> behavior =
                    com.google.android.material.bottomsheet.BottomSheetBehavior.from(bottomSheet);
            behavior.setState(
                    com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED);
            // ListView 不是 NestedScrollingChild，BottomSheet 会先把竖向手势当拖拽截走，
            // 表现为分类账单列表怎么划都不动。弹层固定 92% 高，关掉拖拽让列表自己滚；
            // 关闭仍有右上角 X、返回键和点外部。
            behavior.setDraggable(false);
        }
    }

    private void setCategoryScope(boolean month) {
        if (categorySheetMonth == month) {
            return;
        }
        categorySheetMonth = month;
        applyCategoryScope();
        loadCategoryBills();
    }

    /** 本月 / 全部 两个胶囊的选中态 */
    private void applyCategoryScope() {
        if (categorySheetView == null) {
            return;
        }
        TextView month = categorySheetView.findViewById(R.id.btn_scope_month);
        TextView all = categorySheetView.findViewById(R.id.btn_scope_all);
        int on = ContextCompat.getColor(this, R.color.on_pill_selected);
        int off = ContextCompat.getColor(this, R.color.text_sub);
        month.setBackgroundResource(categorySheetMonth ? R.drawable.bg_pill_selected : 0);
        month.setTextColor(categorySheetMonth ? on : off);
        month.setTypeface(null, categorySheetMonth
                ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        all.setBackgroundResource(categorySheetMonth ? 0 : R.drawable.bg_pill_selected);
        all.setTextColor(categorySheetMonth ? off : on);
        all.setTypeface(null, categorySheetMonth
                ? android.graphics.Typeface.NORMAL : android.graphics.Typeface.BOLD);
    }

    /** 按当前范围/排序重查分类账单，并刷新头部合计与占比 */
    private void loadCategoryBills() {
        if (categorySheetView == null || categorySheetAdapter == null) {
            return;
        }
        final int seq = ++categorySheetLoadSeq;
        final String ym = categorySheetMonth ? currentMonth : null;
        final int type = categorySheetType;
        final String category = categorySheetCategory;
        final int order = prefs.getBillOrder();
        DbExecutor.io(() -> {
            final List<Bill> bills = dao.queryByCategory(ym, type, category, order);
            final long monthTotal = ym == null ? 0L : dao.sumByMonth(ym, type);
            DbExecutor.main(() -> {
                if (seq != categorySheetLoadSeq || categorySheetView == null
                        || categorySheetAdapter == null) {
                    return;
                }
                String meta = ym == null
                        ? getString(R.string.cat_bills_meta_all, bills.size())
                        : getString(R.string.cat_bills_meta_month, DateFormat.month(this, ym),
                        bills.size());
                ((TextView) categorySheetView.findViewById(R.id.tv_cat_bills_meta)).setText(meta);

                long total = 0L;
                for (Bill bill : bills) {
                    total += bill.amount;
                }
                ((TextView) categorySheetView.findViewById(R.id.tv_cat_bills_total))
                        .setText(MoneyUtil.format(total));

                TextView share = categorySheetView.findViewById(R.id.tv_cat_bills_share);
                if (ym == null || monthTotal <= 0) {
                    // 全部月份没有「占本月多少」这个概念，直接收起
                    share.setVisibility(View.GONE);
                } else {
                    int percent = (int) Math.round(total * 100.0 / monthTotal);
                    share.setText(getString(type == Bill.TYPE_EXPENSE
                                    ? R.string.cat_bills_share_expense
                                    : R.string.cat_bills_share_income,
                            percent));
                    share.setVisibility(View.VISIBLE);
                }

                boolean grouped = order == BillDao.ORDER_DATE_DESC
                        || order == BillDao.ORDER_DATE_ASC;
                categorySheetAdapter.setData(this, bills, type, grouped);
                ListView list = categorySheetView.findViewById(R.id.list_cat_bills);
                View empty = categorySheetView.findViewById(R.id.tv_cat_bills_empty);
                boolean isEmpty = bills.isEmpty();
                list.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
                empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
            });
        });
    }

    public void showBudgetDialog() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.dialog_budget, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        TextView tvTitle = view.findViewById(R.id.tv_budget_dialog_title);
        tvTitle.setText(getString(R.string.budget_dialog_title, DateFormat.month(this, currentMonth)));

        EditText etBudget = view.findViewById(R.id.et_budget_amount);
        long existing = prefs.getBudget(currentMonth);
        if (existing > 0) {
            etBudget.setText(String.valueOf(existing / 100L));
            etBudget.setSelection(etBudget.getText().length());
        }

        LinearLayout presetRow = view.findViewById(R.id.ll_budget_presets);
        for (int yuan : BUDGET_PRESETS_YUAN) {
            boolean match = existing == yuan * 100L;
            TextView chip = new TextView(this);
            chip.setText(getString(R.string.budget_preset_chip, yuan));
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setTextSize(12.5f);
            chip.setBackgroundResource(match ? R.drawable.bg_chip_brand : R.drawable.bg_chip_soft);
            chip.setTextColor(ContextCompat.getColor(this, match ? R.color.glyph_on : R.color.text_main));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(8));
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                etBudget.setText(String.valueOf(yuan));
                etBudget.setSelection(etBudget.getText().length());
            });
            presetRow.addView(chip);
        }

        view.findViewById(R.id.btn_budget_clear).setOnClickListener(v -> {
            prefs.setBudget(currentMonth, 0L);
            SyncManager.get(this).requestSync();
            Toast.makeText(this, R.string.budget_cleared_toast, Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            refreshAll();
        });

        view.findViewById(R.id.btn_budget_confirm).setOnClickListener(v -> {
            String raw = etBudget.getText() == null ? "" : etBudget.getText().toString().trim();
            long fen = MoneyUtil.yuan2fen(raw);
            if (fen <= 0) {
                Toast.makeText(this, R.string.add_error_amount, Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.setBudget(currentMonth, fen);
            SyncManager.get(this).requestSync();
            Toast.makeText(this, R.string.budget_saved_toast, Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            refreshAll();
        });
        dialog.show();
    }

    private void showAccountDialog() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.dialog_account, null);
        dialog.setContentView(view);
        makeSheetTransparent(dialog, view);

        String user = prefs.getUsername();
        TextView tvAvatar = view.findViewById(R.id.tv_account_avatar);
        TextView tvName = view.findViewById(R.id.tv_account_name);
        TextView tvBudgetVal = view.findViewById(R.id.tv_account_budget_value);

        tvName.setText(user);
        tvAvatar.setText(user.isEmpty() ? "U" : user.substring(0, 1).toUpperCase(Locale.ROOT));
        long budget = prefs.getBudget(currentMonth);
        tvBudgetVal.setText(getString(R.string.account_budget_value,
                budget > 0 ? MoneyUtil.format(budget) : getString(R.string.budget_clear)));

        view.findViewById(R.id.row_account_budget).setOnClickListener(v -> {
            dialog.dismiss();
            showBudgetDialog();
        });

        view.findViewById(R.id.row_account_logout).setOnClickListener(v -> {
            dialog.dismiss();
            confirmLogout();
        });
        dialog.show();
    }

    /**
     * BottomSheetDialog 的外层 FrameLayout 自带一块方角白底，并且在 show() 之后才由
     * Material 主题重新套上，所以只能在弹窗显示完成后把外层换成同样的 24dp 圆角背景，
     * 否则内容布局的圆角会被方角白边包住，看上去就是直角。
     */
    private void makeSheetTransparent(BottomSheetDialog dialog, View contentView) {
        final View sheet = (View) contentView.getParent();
        sheet.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(
                    new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        dialog.setOnShowListener(d -> sheet.setBackgroundResource(R.drawable.bg_bottom_sheet));
    }
    /** 点击首页：三枚小金币落进金猪的投币口，金猪轻轻一顶。 */
    private void playCoinDrop() {
        final android.widget.FrameLayout layer = findViewById(R.id.nav_home_coin_layer);
        final View pig = findViewById(R.id.nav_home_icon);
        if (layer == null || pig == null) {
            return;
        }
        layer.removeAllViews();
        final int size = dp(11);
        for (int i = 0; i < 3; i++) {
            final ImageView coin = new ImageView(this);
            coin.setImageResource(R.drawable.ic_coin_star);
            android.widget.FrameLayout.LayoutParams lp =
                    new android.widget.FrameLayout.LayoutParams(size, size);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = -dp(6);
            coin.setLayoutParams(lp);
            coin.setTranslationX(dp(i * 6 - 6));
            layer.addView(coin);

            PropertyValuesHolder alpha = PropertyValuesHolder.ofKeyframe("alpha",
                    Keyframe.ofFloat(0f, 0f),
                    Keyframe.ofFloat(0.3f, 1f),
                    Keyframe.ofFloat(1f, 0f));
            PropertyValuesHolder dropY = PropertyValuesHolder.ofFloat("translationY",
                    -dp(4), dp(13));
            PropertyValuesHolder scale = PropertyValuesHolder.ofFloat("scaleX", 1f, 0.62f);
            PropertyValuesHolder scaleY = PropertyValuesHolder.ofFloat("scaleY", 1f, 0.62f);
            ObjectAnimator anim = ObjectAnimator.ofPropertyValuesHolder(coin,
                    alpha, dropY, scale, scaleY);
            anim.setStartDelay(i * 95L);
            anim.setDuration(420);
            anim.start();
        }
        pig.animate().scaleX(1.09f).scaleY(1.09f).setDuration(110)
                .withEndAction(() -> pig.animate().scaleX(1f).scaleY(1f)
                        .setDuration(170).start())
                .start();
    }

    /** 记一笔：铜币长期悬浮在底栏上方，缓慢起伏，像被托在掌心 */
    private void startCoinFloat() {
        if (fab == null) {
            return;
        }
        if (coinFloat != null) {
            coinFloat.cancel();
        }
        coinFloat = ObjectAnimator.ofFloat(fab, "translationY", 0f, -dp(4), 0f);
        coinFloat.setDuration(2600);
        coinFloat.setRepeatCount(ObjectAnimator.INFINITE);
        coinFloat.setInterpolator(new AccelerateDecelerateInterpolator());
        coinFloat.start();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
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

    private static class HomePagerAdapter extends FragmentStateAdapter {

        HomePagerAdapter(@NonNull androidx.fragment.app.FragmentActivity activity) {
            super(activity);
        }

        @NonNull
        @Override
        public Fragment createFragment(int position) {
            return BillListFragment.newInstance(
                    position == 0 ? Bill.TYPE_EXPENSE : Bill.TYPE_INCOME);
        }

        @Override
        public int getItemCount() {
            return 2;
        }
    }
}
