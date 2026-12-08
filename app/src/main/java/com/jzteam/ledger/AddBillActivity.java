package com.jzteam.ledger;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.view.animation.DecelerateInterpolator;

import androidx.core.content.ContextCompat;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.net.FxRateFetcher;
import com.jzteam.ledger.sync.SyncManager;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.FxRateStore;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

/**
 * 记一笔 / 编辑账单（方案 A）：
 * 顶部返回 + 支出/收入胶囊切换 + 大号金额 + 2×4 矢量图标网格 + 极简日期/备注。
 * 预算设置已拆出至首页与统计页弹窗，本页专注 3 秒记账。
 */
public class AddBillActivity extends AppCompatActivity {

    public static final String EXTRA_BILL_ID = "bill_id";
    /** 通知监听带过来的预填参数 */
    public static final String EXTRA_PREFILL_AMOUNT = "prefill_amount";
    public static final String EXTRA_PREFILL_NOTE = "prefill_note";
    public static final String EXTRA_PREFILL_TYPE = "prefill_type";

    /** 币种代码，顺序与 currency_* 文案一一对应 */
    private static final String[] CURRENCY_CODES = {"CNY", "USD", "HKD", "JPY", "EUR", "GBP"};
    private static final String CURRENCY_CNY = "CNY";
    /** 备注上限（与输入框提示一致） */
    private static final int NOTE_MAX_LEN = 20;
    /** 拉汇率失败后的冷却，避免离线时反复请求 */
    private static final long FX_RETRY_COOLDOWN_MS = 60_000L;

    private RadioGroup rgType;
    private RadioButton rbExpense;
    private RadioButton rbIncome;
    private TextView tvAmountLabel;
    private EditText etAmount;
    private EditText etNote;
    private TextView tvDate;
    private GridLayout gridCategories;
    private MaterialButton btnSave;
    private TextView btnDelete;

    private BillDao dao;
    private Prefs prefs;
    /** 内置数字键盘整块（include 的根视图），备注输入时收起 */
    private View keypad;
    private int type = Bill.TYPE_EXPENSE;
    private long billId = -1;
    private String date;
    private String[] categories;
    private String selectedCategory;
    private Spinner spCurrency;
    private TextView tvFxHint;
    private String currency = CURRENCY_CNY;
    private boolean fxFetching;
    private long fxFailedAt;
    private boolean fxFromNetwork;
    private static final String STATE_TYPE = "state_type";
    private static final String STATE_DATE = "state_date";
    private static final String STATE_CURRENCY = "state_currency";
    private static final String STATE_CATEGORY = "state_category";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_bill);

        dao = new BillDao(this);
        prefs = new Prefs(this);
        Category.refresh(this);
        billId = getIntent().getLongExtra(EXTRA_BILL_ID, -1);
        date = DateUtil.today();

        // 旋转屏幕 / 切换深浅色会重建 Activity：不恢复的话日期会跳回今天、收支类型/币种/分类回默认
        String restoreCurrency = null;
        String restoreCategory = null;
        if (savedInstanceState != null) {
            date = savedInstanceState.getString(STATE_DATE, date);
            type = savedInstanceState.getInt(STATE_TYPE, type);
            restoreCurrency = savedInstanceState.getString(STATE_CURRENCY);
            restoreCategory = savedInstanceState.getString(STATE_CATEGORY);
        }

        rgType = findViewById(R.id.rg_type);
        rbExpense = findViewById(R.id.rb_expense);
        rbIncome = findViewById(R.id.rb_income);
        tvAmountLabel = findViewById(R.id.tv_amount_label);
        etAmount = findViewById(R.id.et_amount);
        etNote = findViewById(R.id.et_note);
        tvDate = findViewById(R.id.tv_date);
        gridCategories = findViewById(R.id.grid_categories);
        btnSave = findViewById(R.id.btn_save);
        btnDelete = findViewById(R.id.btn_delete);
        spCurrency = findViewById(R.id.sp_currency);
        tvFxHint = findViewById(R.id.tv_fx_hint);
        keypad = findViewById(R.id.keypad_include);

        // 金额改由内置数字键盘输入：屏蔽系统输入法，避免两套键盘同时弹
        etAmount.setShowSoftInputOnFocus(false);
        etAmount.setOnClickListener(v -> etAmount.setSelection(
                etAmount.getText() == null ? 0 : etAmount.getText().length()));
        // 备注要打字：聚焦时把数字键盘整块收起来，位置让给系统键盘
        etNote.setOnFocusChangeListener((v, hasFocus) -> {
            if (keypad != null) {
                keypad.setVisibility(hasFocus ? View.GONE : View.VISIBLE);
            }
        });
        bindKeypad();

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.row_date).setOnClickListener(v -> pickDate());
        tvDate.setText(date);

        bindCurrencies();
        if (restoreCurrency != null) {
            for (int i = 0; i < CURRENCY_CODES.length; i++) {
                if (CURRENCY_CODES[i].equals(restoreCurrency)) {
                    spCurrency.setSelection(i);
                    break;
                }
            }
        }
        etAmount.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateFxHint();
            }
        });
        updateFxHint();

        rgType.setOnCheckedChangeListener((group, checkedId) -> {
            type = checkedId == R.id.rb_income ? Bill.TYPE_INCOME : Bill.TYPE_EXPENSE;
            applyTypeStyle();
            bindCategories(null);
        });

        btnSave.setOnClickListener(v -> save());
        btnDelete.setOnClickListener(v -> confirmDelete());

        if (billId > 0) {
            btnDelete.setVisibility(View.VISIBLE);
            loadBill();
        } else {
            rgType.check(type == Bill.TYPE_INCOME ? R.id.rb_income : R.id.rb_expense);
            applyTypeStyle();
            bindCategories(restoreCategory);
            applyPrefill();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TYPE, type);
        outState.putString(STATE_DATE, date);
        outState.putString(STATE_CURRENCY, currency);
        outState.putString(STATE_CATEGORY, selectedCategory);
    }

    /** 从「检测到支付」通知进来时预填金额、备注与类型，用户仍可修改 */
    private void applyPrefill() {
        String amount = getIntent().getStringExtra(EXTRA_PREFILL_AMOUNT);
        if (TextUtils.isEmpty(amount)) {
            return;
        }
        type = getIntent().getIntExtra(EXTRA_PREFILL_TYPE, Bill.TYPE_EXPENSE);
        rgType.check(type == Bill.TYPE_INCOME ? R.id.rb_income : R.id.rb_expense);
        applyTypeStyle();
        bindCategories(null);
        etAmount.setText(amount);
        etAmount.setSelection(etAmount.getText().length());
        String note = getIntent().getStringExtra(EXTRA_PREFILL_NOTE);
        if (!TextUtils.isEmpty(note)) {
            etNote.setText(note);
        }
    }

    /** 内置数字键盘：1-9 / . / 0 / ⌫，长按 ⌫ 清空 */
    private void bindKeypad() {
        int[] digitIds = {R.id.key_0, R.id.key_1, R.id.key_2, R.id.key_3, R.id.key_4,
                R.id.key_5, R.id.key_6, R.id.key_7, R.id.key_8, R.id.key_9};
        for (int digit = 0; digit <= 9; digit++) {
            final String piece = String.valueOf(digit);
            findViewById(digitIds[digit]).setOnClickListener(v -> appendAmount(piece));
        }
        findViewById(R.id.key_dot).setOnClickListener(v -> appendAmount("."));
        View del = findViewById(R.id.key_del);
        del.setOnClickListener(v -> backspaceAmount());
        del.setOnLongClickListener(v -> {
            setAmountText("");
            return true;
        });
    }

    /**
     * 追加一位数字或小数点。
     * <p>
     * 约束与输入法版本保持一致：整数最多 8 位、小数最多 2 位、只允许一个小数点；
     * 前导 0 直接替换，避免出现「007」这种金额。
     * 超限时静默忽略，不打断连续输入的手感。
     */
    private void appendAmount(String piece) {
        String cur = currentAmount();
        String next;
        if (".".equals(piece)) {
            if (cur.contains(".")) {
                return;
            }
            next = cur.isEmpty() ? "0." : cur + ".";
        } else if ("0".equals(cur)) {
            next = piece;
        } else if (cur.isEmpty() && "0".equals(piece)) {
            next = "0";
        } else {
            int dot = cur.indexOf('.');
            if (dot >= 0) {
                if (cur.length() - dot - 1 >= 2) {
                    return;
                }
            } else if (cur.length() >= 8) {
                return;
            }
            next = cur + piece;
        }
        setAmountText(next);
    }

    private void backspaceAmount() {
        String cur = currentAmount();
        if (cur.isEmpty()) {
            return;
        }
        setAmountText(cur.substring(0, cur.length() - 1));
    }

    private String currentAmount() {
        return etAmount.getText() == null ? "" : etAmount.getText().toString();
    }

    private void setAmountText(String text) {
        etAmount.setText(text);
        etAmount.setSelection(text.length());
    }

    private void applyTypeStyle() {
        boolean expense = type == Bill.TYPE_EXPENSE;
        rbExpense.setBackgroundResource(expense ? R.drawable.bg_pill_selected : 0);
        rbIncome.setBackgroundResource(expense ? 0 : R.drawable.bg_pill_selected);
        rbExpense.setTextColor(ContextCompat.getColor(this,
                expense ? R.color.on_pill_selected : R.color.text_sub));
        rbIncome.setTextColor(ContextCompat.getColor(this,
                expense ? R.color.text_sub : R.color.on_pill_income));
    }

    private void bindCategories(String preferred) {
        categories = Category.namesOf(type);
        if (preferred != null) {
            // 分类可能已被删除：找不到时保留原值，别悄悄改成第一个分类
            int index = Category.indexOf(type, preferred);
            selectedCategory = index >= 0 ? categories[index] : preferred;
        } else if (categories.length > 0) {
            selectedCategory = categories[0];
        }
        renderCategoryGrid();
    }

    /**
     * 图标台 §03「按压」：整块缩到 93%，120ms 缓出；抬起回弹。
     * <p>
     * 监听挂在整格上、返回 false，点击事件照常向下传给 OnClickListener——
     * 只借一次触摸信号做动效，不抢点击。scale 作用在 56dp 的图版上，
     * 分类名不跟着抖，否则 8 个格子同时按下去时会像在打嗝。
     */
    private void pressFeedback(View cell, View plate) {
        cell.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    plate.animate().scaleX(0.93f).scaleY(0.93f)
                            .setDuration(120)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    plate.animate().scaleX(1f).scaleY(1f)
                            .setDuration(120)
                            .setInterpolator(new DecelerateInterpolator())
                            .start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    private void renderCategoryGrid() {
        gridCategories.removeAllViews();
        if (categories == null) {
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(this);

        for (String catName : categories) {
            View cell = inflater.inflate(R.layout.item_category_grid, gridCategories, false);
            FrameLayout iconBox = cell.findViewById(R.id.cat_icon_box);
            ImageView ivIcon = cell.findViewById(R.id.iv_cat_icon);
            TextView tvName = cell.findViewById(R.id.tv_cat_name);
            View dot = cell.findViewById(R.id.cat_sel_dot);

            // 选中「其他」弹层里的细分时，把选中态留在「其他」格上，
            // 金额标题会显示具体细分名（记一笔 · 外卖）。
            boolean selected = catName.equals(selectedCategory)
                    || ("其他".equals(catName) && Category.isMore(selectedCategory));

            // 图标台 §01：只有两种底——未选中纸槽、选中金箔。
            // 不用分类色做底，否则 8 个分类各带一种底色，选中态反而看不出来。
            iconBox.setBackgroundResource(
                    selected ? R.drawable.bg_cat_plate_on : R.drawable.bg_cat_plate_off);
            // 全部走顶奢 3D 轨：自定义分类（如「外卖」「停车」）也带自己的 3D 图标，
            // 不再回落成金线矢量，更不做 tint——染色会把手办压成一块金色剪影。
            int icon3d = Category.icon3dOf(type, catName);
            ivIcon.setImageResource(icon3d != 0 ? icon3d : Category.iconOf(type, catName));
            ivIcon.setImageTintList(null);
            int side = getResources().getDimensionPixelSize(R.dimen.cat_plate_icon_3d);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) ivIcon.getLayoutParams();
            lp.width = side;
            lp.height = side;
            lp.gravity = Gravity.CENTER;
            ivIcon.setLayoutParams(lp);
            dot.setVisibility(selected ? View.VISIBLE : View.GONE);
            tvName.setText(catName);
            tvName.setTextColor(ContextCompat.getColor(
                    this, selected ? R.color.text_main : R.color.text_sub));
            tvName.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);

            pressFeedback(cell, iconBox);

            cell.setOnClickListener(v -> {
                // 「其他」不是终点：点开二级分类，选完自动加入列表
                if (type == Bill.TYPE_EXPENSE && "其他".equals(catName)) {
                    showMoreCategories();
                    return;
                }
                selectedCategory = catName;
                renderCategoryGrid();
            });
            gridCategories.addView(cell);
        }

        tvAmountLabel.setText(getString(R.string.add_amount_label,
                selectedCategory == null ? "" : selectedCategory));
    }

    /** 「其他」的二级分类：点一个就加入自定义分类并立即选中 */
    private void showMoreCategories() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheet = getLayoutInflater().inflate(R.layout.dialog_more_category, null);
        dialog.setContentView(sheet);
        if (sheet.getParent() instanceof View) {
            ((View) sheet.getParent()).setBackgroundColor(android.graphics.Color.TRANSPARENT);
        }

        GridLayout grid = sheet.findViewById(R.id.grid_more);
        LayoutInflater inflater = LayoutInflater.from(this);

        for (int i = 0; i < Category.MORE_NAMES.length; i++) {
            String name = Category.MORE_NAMES[i];
            View cell = inflater.inflate(R.layout.item_category_grid, grid, false);
            FrameLayout iconBox = cell.findViewById(R.id.cat_icon_box);
            ImageView ivIcon = cell.findViewById(R.id.iv_cat_icon);
            TextView tvName = cell.findViewById(R.id.tv_cat_name);

            // 二级分类也走同一条轨道：纸槽底 + 金线。这里没有选中态，
            // 所以统一用未选中底，避免用户在弹层里又看到一片彩色格子。
            iconBox.setBackgroundResource(R.drawable.bg_cat_plate_off);
            ivIcon.setImageResource(Category.MORE_ICONS[i]);
            // 二级分类也换成顶奢 3D 图标：与主分类同规格，不染色
            ivIcon.setImageTintList(null);
            int side = getResources().getDimensionPixelSize(R.dimen.cat_plate_icon_3d);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) ivIcon.getLayoutParams();
            lp.width = side;
            lp.height = side;
            lp.gravity = Gravity.CENTER;
            ivIcon.setLayoutParams(lp);
            tvName.setText(name);

            pressFeedback(cell, iconBox);

            cell.setOnClickListener(v -> {
                addCustomCategory(name);
                dialog.dismiss();
            });
            grid.addView(cell);
        }
        dialog.show();
    }

    private void addCustomCategory(String name) {
        // 细分（外卖/停车…）只借用名字记账，不再往自定义列表里塞一份：
        // 一塞就会在主分类格末尾多出一个和弹层重复的格子。
        if (!Category.isMore(name)) {
            List<String> custom = prefs.getCustomCategories(type);
            if (!custom.contains(name)) {
                custom.add(name);
                prefs.setCustomCategories(type, custom);
            }
        }
        Category.refresh(this);
        categories = Category.namesOf(type);
        selectedCategory = name;
        renderCategoryGrid();
    }

    /** 自绘日历弹层：周一起始、今天高亮、点一下即回填并关闭 */
    private void pickDate() {
        final BottomSheetDialog dialog = new BottomSheetDialog(this);
        final View sheet = getLayoutInflater().inflate(R.layout.sheet_date_picker, null);
        dialog.setContentView(sheet);
        if (sheet.getParent() instanceof View) {
            ((View) sheet.getParent()).setBackgroundColor(android.graphics.Color.TRANSPARENT);
        }

        final int[] ym = new int[2];
        String[] parts = date.split("-");
        if (parts.length == 3) {
            ym[0] = Integer.parseInt(parts[0]);
            ym[1] = Integer.parseInt(parts[1]) - 1;
        } else {
            Calendar now = Calendar.getInstance();
            ym[0] = now.get(Calendar.YEAR);
            ym[1] = now.get(Calendar.MONTH);
        }

        renderDateGrid(sheet, ym, dialog);
        sheet.findViewById(R.id.btn_pick_prev).setOnClickListener(v -> {
            if (--ym[1] < 0) {
                ym[1] = 11;
                ym[0]--;
            }
            renderDateGrid(sheet, ym, dialog);
        });
        sheet.findViewById(R.id.btn_pick_next).setOnClickListener(v -> {
            if (++ym[1] > 11) {
                ym[1] = 0;
                ym[0]++;
            }
            renderDateGrid(sheet, ym, dialog);
        });
        sheet.findViewById(R.id.btn_pick_today).setOnClickListener(v -> {
            date = DateUtil.today();
            tvDate.setText(date);
            dialog.dismiss();
        });
        dialog.show();
    }

    private void renderDateGrid(View sheet, int[] ym, BottomSheetDialog dialog) {
        ((TextView) sheet.findViewById(R.id.tv_pick_month))
                .setText(getString(R.string.date_month, ym[0], ym[1] + 1));

        GridLayout grid = sheet.findViewById(R.id.grid_days);
        grid.removeAllViews();

        Calendar cal = Calendar.getInstance();
        cal.set(ym[0], ym[1], 1);
        int offset = (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7;
        int days = cal.getActualMaximum(Calendar.DAY_OF_MONTH);
        String today = DateUtil.today();

        for (int i = 0; i < offset; i++) {
            grid.addView(dateCell(""), dateCellParams());
        }
        for (int day = 1; day <= days; day++) {
            String ds = String.format(java.util.Locale.CHINA, "%04d-%02d-%02d", ym[0], ym[1] + 1, day);
            TextView cell = dateCell(String.valueOf(day));
            if (ds.equals(date)) {
                cell.setBackgroundResource(R.drawable.bg_circle);
                cell.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                        ContextCompat.getColor(this, R.color.brand_primary)));
                cell.setTextColor(ContextCompat.getColor(this, R.color.gold_ink));
            } else if (ds.equals(today)) {
                cell.setTextColor(ContextCompat.getColor(this, R.color.brand_primary));
                cell.setTypeface(null, android.graphics.Typeface.BOLD);
            } else {
                cell.setTextColor(ContextCompat.getColor(this, R.color.text_main));
            }
            cell.setOnClickListener(v -> {
                date = ds;
                tvDate.setText(date);
                dialog.dismiss();
            });
            grid.addView(cell, dateCellParams());
        }
    }

    private TextView dateCell(String text) {
        TextView cell = new TextView(this);
        cell.setText(text);
        cell.setGravity(android.view.Gravity.CENTER);
        cell.setTextSize(14f);
        return cell;
    }

    private GridLayout.LayoutParams dateCellParams() {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.width = 0;
        lp.height = Math.round(getResources().getDisplayMetrics().density * 44);
        lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        return lp;
    }

    // ===================== 币种 / 汇率折算 =====================

    private void bindCurrencies() {
        int[] resIds = {R.string.currency_cny, R.string.currency_usd, R.string.currency_hkd,
                R.string.currency_jpy, R.string.currency_eur, R.string.currency_gbp};
        String[] labels = new String[resIds.length];
        for (int i = 0; i < resIds.length; i++) {
            labels[i] = getString(resIds[i]);
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spCurrency.setAdapter(adapter);
        spCurrency.setSelection(0);
        spCurrency.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                currency = CURRENCY_CODES[position];
                // 换币种是一次新的尝试，清掉上次失败的冷却
                fxFailedAt = 0;
                updateFxHint();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    /** 需要汇率时拉一次：已从网络拿到就不重复请求；刚失败过则冷却一段时间 */
    private void ensureRate() {
        if (CURRENCY_CNY.equals(currency) || fxFetching) {
            return;
        }
        // 缓存过期时即使本次会话已从网络拿到过，也还要再刷一次——
        // 但那说明刚拉成功过，缓存不可能过期，所以这里只需要看「本次是否已成功」
        if (fxFromNetwork) {
            return;
        }
        if (System.currentTimeMillis() - fxFailedAt < FX_RETRY_COOLDOWN_MS) {
            return;
        }
        fxFetching = true;
        FxRateFetcher.fetchAsync(this, (ok, message) -> {
            fxFetching = false;
            if (ok) {
                fxFromNetwork = true;
            } else {
                fxFailedAt = System.currentTimeMillis();
            }
            if (!isFinishing() && !isDestroyed()) {
                updateFxHint();
            }
        });
    }

    /** 折算提示：金额 × (1 外币 = ? CNY) = 人民币 */
    private void updateFxHint() {
        if (tvFxHint == null) {
            return;
        }
        if (CURRENCY_CNY.equals(currency)) {
            tvFxHint.setText(R.string.fx_hint_cny);
            return;
        }
        double rate = FxRateStore.cnyPerUnit(this, currency);
        if (rate <= 0) {
            ensureRate();
            // 缓存过期与「从没拉到过」要分开提示：前者是「该联网刷新了」，
            // 后者是「完全没数据」，用户下一步动作不一样
            if (fxFetching) {
                tvFxHint.setText(getString(R.string.fx_hint_loading, currency));
            } else if (FxRateStore.isStale(this) && FxRateStore.updatedAt(this) > 0) {
                tvFxHint.setText(getString(R.string.fx_hint_stale, currency,
                        FxRateStore.ageDays(this)));
            } else {
                tvFxHint.setText(getString(R.string.fx_hint_no_rate, currency));
            }
            return;
        }
        long fen = MoneyUtil.yuan2fen(
                etAmount.getText() == null ? "" : etAmount.getText().toString());
        if (fen <= 0) {
            tvFxHint.setText(R.string.fx_hint_need_amount);
            return;
        }
        long cnyFen = Math.round(fen * rate);
        String when = new SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                .format(new Date(FxRateStore.updatedAt(this)));
        tvFxHint.setText(getString(
                fxFromNetwork ? R.string.fx_hint_ready : R.string.fx_hint_cached,
                MoneyUtil.format(cnyFen), currency,
                String.format(java.util.Locale.CHINA, "%.4f", rate), when));
    }

    private void loadBill() {
        Bill bill = dao.findById(billId);
        if (bill == null) {
            finish();
            return;
        }
        type = bill.type;
        rgType.check(bill.isExpense() ? R.id.rb_expense : R.id.rb_income);
        applyTypeStyle();
        bindCategories(bill.category);
        etAmount.setText(MoneyUtil.fen2yuan(bill.amount));
        etAmount.setSelection(etAmount.getText().length());
        etNote.setText(bill.note == null ? "" : bill.note);
        date = bill.date;
        tvDate.setText(date);
    }

    private void save() {
        String amountText = etAmount.getText() == null ? "" : etAmount.getText().toString();
        long fen = MoneyUtil.yuan2fen(amountText);
        if (fen <= 0) {
            Toast.makeText(this, R.string.add_error_amount, Toast.LENGTH_SHORT).show();
            return;
        }
        String category = selectedCategory != null
                ? selectedCategory
                : (categories != null && categories.length > 0 ? categories[0] : "其他");
        String note = etNote.getText() == null ? "" : etNote.getText().toString().trim();
        if (TextUtils.isEmpty(note)) {
            note = null;
        }

        // 外币：没有汇率就不入库（否则外币金额会被当人民币原值记账、备注也没有币种标记）
        if (!CURRENCY_CNY.equals(currency)) {
            double rate = FxRateStore.cnyPerUnit(this, currency);
            if (rate <= 0) {
                // 缓存过期与「从没拉到过」要分开提示：过期是「该联网刷新了」，
                // 金额一旦按错误汇率写库就再也纠正不回来，所以必须拦下
                String tip = FxRateStore.isStale(this) && FxRateStore.updatedAt(this) > 0
                        ? getString(R.string.fx_toast_stale, FxRateStore.ageDays(this))
                        : getString(R.string.fx_toast_no_rate);
                Toast.makeText(this, tip, Toast.LENGTH_LONG).show();
                return;
            }
            // 先按备注上限截断用户备注，再补币种标记，保证标记不会被截掉
            String suffix = getString(R.string.fx_note_suffix, currency, MoneyUtil.fen2yuan(fen));
            String base = note == null ? "" : note;
            int keep = Math.max(0, NOTE_MAX_LEN - suffix.length());
            if (base.length() > keep) {
                base = base.substring(0, keep);
            }
            note = base + suffix;
            fen = Math.round(fen * rate);
        }

        Bill bill = new Bill(type, category, fen, date, note, System.currentTimeMillis());
        long rowId;
        if (billId > 0) {
            bill.id = billId;
            rowId = dao.update(bill);
        } else {
            rowId = dao.insert(bill);
        }
        if (rowId <= 0) {
            // insert 返回 -1、update 返回 0 都表示没写进库，不能提示"已保存"
            Toast.makeText(this, R.string.add_toast_save_failed, Toast.LENGTH_SHORT).show();
            return;
        }

        Toast.makeText(this, R.string.add_toast_saved, Toast.LENGTH_SHORT).show();
        // 记完这一笔就把同步排上（1.5 秒防抖，连续记几笔只推一次）
        SyncManager.get(this).requestSync();
        // 游戏化：打卡 / 成长阶段 / 徽章 / 挑战。里面有 DB 查询，放子线程；失败绝不能影响记账
        final Bill savedBill = bill;
        new Thread(() -> {
            try {
                com.jzteam.ledger.gamify.GamifyEngine.Result result =
                        com.jzteam.ledger.gamify.GamifyEngine.onBillSaved(getApplicationContext(), savedBill);
                if (!result.isEmpty()) {
                    // 打卡、徽章、挑战都进了云同步，有新东西就再排一次
                    SyncManager.get(getApplicationContext()).requestSync();
                }
                String tip = buildGamifyTip(result);
                if (tip != null) {
                    runOnUiThread(() -> Toast.makeText(getApplicationContext(), tip, Toast.LENGTH_SHORT).show());
                }
            } catch (Exception e) {
                android.util.Log.w("AddBillActivity", "gamify failed: " + e);
            }
        }).start();
        finish();
    }

    /** 记完这一笔的游戏化反馈；没有新东西返回 null */
    private String buildGamifyTip(com.jzteam.ledger.gamify.GamifyEngine.Result result) {
        if (result.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (result.newStage > 0) {
            sb.append("小满长到「")
                    .append(com.jzteam.ledger.gamify.GamifyEngine.stageName(result.newStage))
                    .append("」啦");
        }
        for (String code : result.newBadges) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append("新徽章：").append(com.jzteam.ledger.gamify.GamifyEngine.badgeName(code));
        }
        for (String title : result.completedChallenges) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append("完成挑战「").append(title).append("」");
        }
        if (sb.length() == 0 && result.checkedIn) {
            sb.append("今日打卡成功");
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setMessage(R.string.delete_confirm)
                .setNegativeButton(R.string.delete_confirm_no, null)
                .setPositiveButton(R.string.delete_confirm_yes, (dialog, which) -> {
                    dao.delete(billId);
                    Toast.makeText(this, R.string.deleted, Toast.LENGTH_SHORT).show();
                    // 删除记的是墓碑，同样要推给云端
                    SyncManager.get(this).requestSync();
                    finish();
                })
                .show();
    }
}
