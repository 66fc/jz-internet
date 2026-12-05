package com.jzteam.ledger;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.appcompat.app.AppCompatActivity;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.net.FxRateFetcher;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.FxRateStore;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;
import com.google.android.material.button.MaterialButton;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 记一笔 / 编辑账单。
 * 顶部支出收入切换、大号金额输入、币种（可选外币折算）、Spinner 选类别、日期选择、SeekBar 设本月预算。
 */
public class AddBillActivity extends AppCompatActivity {

    public static final String EXTRA_BILL_ID = "bill_id";

    private static final int BUDGET_STEP_YUAN = 10; // 每格 10 元
    private static final int BUDGET_MAX_STEP = 200; // 最多 2000 元
    private static final int NOTE_MAX_LEN = 20;

    /** 币种代码，顺序与 {@link #currencyLabels()} 一一对应 */
    private static final String[] CURRENCY_CODES = {"CNY", "USD", "HKD", "JPY", "EUR", "GBP"};
    private static final String CURRENCY_CNY = "CNY";

    private RadioGroup rgType;
    private RadioButton rbExpense;
    private RadioButton rbIncome;
    private EditText etAmount;
    private EditText etNote;
    private Spinner spCategory;
    private Spinner spCurrency;
    private TextView tvDate;
    private TextView tvBudgetValue;
    private TextView tvFxHint;
    private SeekBar seekBudget;
    private MaterialButton btnSave;
    private MaterialButton btnDelete;

    private BillDao dao;
    private Prefs prefs;
    private int type = Bill.TYPE_EXPENSE;
    private long billId = -1;
    private String date;
    private String[] categories;
    /** 用户是否真的拖过预算滑块；没拖过就不写库，避免默认值覆盖已设预算 */
    private boolean budgetTouched;

    /** 当前币种代码，默认人民币 */
    private String currency = CURRENCY_CNY;
    /** 是否正在请求汇率，防重复请求 */
    private boolean fxFetching;
    /** 拉汇率失败后的冷却时间，避免失败后无限重试 */
    private static final long FX_RETRY_COOLDOWN_MS = 60_000L;
    /** 上次拉汇率失败的时间戳 */
    private long fxFailedAt;
    /** 本次会话是否拿到过网络汇率（true 显示「刚更新」，false 显示「用上次汇率」） */
    private boolean fxFromNetwork;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_bill);

        dao = new BillDao(this);
        prefs = new Prefs(this);
        billId = getIntent().getLongExtra(EXTRA_BILL_ID, -1);
        date = DateUtil.today();

        rgType = findViewById(R.id.rg_type);
        rbExpense = findViewById(R.id.rb_expense);
        rbIncome = findViewById(R.id.rb_income);
        etAmount = findViewById(R.id.et_amount);
        etNote = findViewById(R.id.et_note);
        spCategory = findViewById(R.id.sp_category);
        spCurrency = findViewById(R.id.sp_currency);
        tvDate = findViewById(R.id.tv_date);
        tvBudgetValue = findViewById(R.id.tv_budget_value);
        tvFxHint = findViewById(R.id.tv_fx_hint);
        seekBudget = findViewById(R.id.seek_budget);
        btnSave = findViewById(R.id.btn_save);
        btnDelete = findViewById(R.id.btn_delete);
        TextView tvTitle = findViewById(R.id.tv_add_title);

        tvDate.setText(date);

        bindCurrencies();
        etAmount.addTextChangedListener(new TextWatcher() {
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

        tvDate.setOnClickListener(v -> pickDate());

        seekBudget.setMax(BUDGET_MAX_STEP);
        seekBudget.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) {
                    budgetTouched = true;
                }
                updateBudgetText();
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
            }
        });

        btnSave.setOnClickListener(v -> save());
        btnDelete.setOnClickListener(v -> confirmDelete());

        if (billId > 0) {
            tvTitle.setText(R.string.edit_title);
            btnDelete.setVisibility(View.VISIBLE);
            loadBill();
        } else {
            applyTypeStyle();
            bindCategories(null);
            syncBudgetFromPrefs();
        }
    }

    /** 新建账单时把该月已存预算回填到滑块；未设过预算则停在 0（不设预算） */
    private void syncBudgetFromPrefs() {
        long stored = prefs.getBudget(DateUtil.monthOf(date));
        seekBudget.setProgress((int) Math.min(stored / (BUDGET_STEP_YUAN * 100L), BUDGET_MAX_STEP));
        updateBudgetText();
    }

    private void applyTypeStyle() {
        boolean expense = type == Bill.TYPE_EXPENSE;
        rbExpense.setBackgroundResource(expense ? R.drawable.bg_tab_selected : 0);
        rbIncome.setBackgroundResource(expense ? 0 : R.drawable.bg_tab_selected);
        rbExpense.setTextColor(ContextCompat.getColor(this, expense ? R.color.brand_primary : R.color.text_sub));
        rbIncome.setTextColor(ContextCompat.getColor(this, expense ? R.color.text_sub : R.color.brand_primary));
    }

    private void bindCategories(String selected) {
        categories = Category.namesOf(type);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, categories);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spCategory.setAdapter(adapter);
        if (selected != null) {
            spCategory.setSelection(Category.indexOf(type, selected));
        }
        spCategory.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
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

    /**
     * 需要汇率时拉一次：有缓存就不重复请求，正在请求也不重复发。
     * 网络失败不影响记账——直接退回缓存（见 {@link FxRateStore}）。
     */
    private void ensureRate() {
        if (CURRENCY_CNY.equals(currency) || fxFetching || fxFromNetwork) {
            return;
        }
        // 刚失败过就先不重试：失败回调里 updateFxHint() 会再次走到这里，
        // 若没有冷却，fxFetching 已置回 false，就会立刻重发请求并一直显示「正在获取」。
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
            tvFxHint.setText(fxFetching
                    ? getString(R.string.fx_hint_loading, currency)
                    : getString(R.string.fx_hint_no_rate, currency));
            return;
        }
        long fen = MoneyUtil.yuan2fen(
                etAmount.getText() == null ? "" : etAmount.getText().toString());
        if (fen <= 0) {
            tvFxHint.setText(R.string.fx_hint_need_amount);
            return;
        }
        long cnyFen = Math.round(fen * rate);
        String when = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                .format(new Date(FxRateStore.updatedAt(this)));
        tvFxHint.setText(getString(
                fxFromNetwork ? R.string.fx_hint_ready : R.string.fx_hint_cached,
                MoneyUtil.format(cnyFen), currency,
                String.format(Locale.CHINA, "%.4f", rate), when));
    }

    private void pickDate() {
        Calendar c = Calendar.getInstance();
        String[] parts = date.split("-");
        if (parts.length == 3) {
            c.set(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]) - 1, Integer.parseInt(parts[2]));
        }
        new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            date = String.format(java.util.Locale.CHINA, "%04d-%02d-%02d", year, month + 1, dayOfMonth);
            tvDate.setText(date);
            updateBudgetText();
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show();
    }

    /** 预算跟随所选月份读取，展示为「¥xxx / 不设预算」 */
    private void updateBudgetText() {
        int progress = seekBudget.getProgress();
        if (progress <= 0) {
            tvBudgetValue.setText("不设预算");
        } else {
            tvBudgetValue.setText("¥" + (progress * BUDGET_STEP_YUAN));
        }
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

        long budget = prefs.getBudget(DateUtil.monthOf(date));
        seekBudget.setProgress((int) Math.min(budget / (BUDGET_STEP_YUAN * 100L), BUDGET_MAX_STEP));
        updateBudgetText();
    }

    private void save() {
        String amountText = etAmount.getText() == null ? "" : etAmount.getText().toString();
        long fen = MoneyUtil.yuan2fen(amountText);
        if (fen <= 0) {
            Toast.makeText(this, R.string.add_error_amount, Toast.LENGTH_SHORT).show();
            return;
        }
        int position = spCategory.getSelectedItemPosition();
        if (position < 0 || categories == null || position >= categories.length) {
            position = 0;
        }
        String note = etNote.getText() == null ? "" : etNote.getText().toString().trim();
        if (TextUtils.isEmpty(note)) {
            note = null;
        }

        // 外币：先按汇率折成人民币再入库，备注里保留原币金额（数据库模型完全不变）
        if (!CURRENCY_CNY.equals(currency)) {
            double rate = FxRateStore.cnyPerUnit(this, currency);
            if (rate > 0) {
                String originalAmount = MoneyUtil.fen2yuan(fen);
                fen = Math.round(fen * rate);
                String suffix = getString(R.string.fx_note_suffix, currency, originalAmount);
                note = (note == null ? "" : note) + suffix;
                if (note.length() > NOTE_MAX_LEN) {
                    note = note.substring(0, NOTE_MAX_LEN);
                }
            } else {
                // 没有汇率就不能入库：外币金额会被当成人民币原值写进账本，且备注里没有币种
                // 标记，事后无法区分、无法修正，统计/预算/CSV 全都会被污染。
                Toast.makeText(this, R.string.fx_toast_no_rate, Toast.LENGTH_LONG).show();
                return;
            }
        }

        Bill bill = new Bill(type, categories[position], fen, date, note, System.currentTimeMillis());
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

        // 只有用户真的拖动过才写回预算：滑块默认值不能覆盖该月已设的预算
        if (budgetTouched) {
            prefs.setBudget(DateUtil.monthOf(date), seekBudget.getProgress() * BUDGET_STEP_YUAN * 100L);
        }

        Toast.makeText(this, R.string.add_toast_saved, Toast.LENGTH_SHORT).show();
        finish();
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this)
                .setMessage(R.string.delete_confirm)
                .setNegativeButton(R.string.delete_confirm_no, null)
                .setPositiveButton(R.string.delete_confirm_yes, (dialog, which) -> {
                    dao.delete(billId);
                    Toast.makeText(this, R.string.deleted, Toast.LENGTH_SHORT).show();
                    finish();
                })
                .show();
    }
}
