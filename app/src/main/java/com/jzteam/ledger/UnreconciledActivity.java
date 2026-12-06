package com.jzteam.ledger;

import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DbExecutor;
import com.jzteam.ledger.util.MoneyUtil;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 未对账清单。
 * <p>
 * 状态页上原来只有一个「未对账交易 12 笔」的数字：用户看得到问题，却看不到是哪 12 笔，
 * 也无法处理，只能一直带着这个数字。这个页面把数字背后的账单列出来，并给出唯一的动作
 * 「标记已核对」——它只改对账状态，不动金额、分类和统计。
 * <p>
 * 为什么不在这里做「一键导入账单」：导入是文件级操作（要选文件、要预览、可能冲突），
 * 塞进清单页会把一个只读列表变成有副作用的入口。清单页只负责解释和处理存量。
 */
public class UnreconciledActivity extends AppCompatActivity {

    private static final int LIMIT = 500;

    private BillDao dao;
    private RecyclerView rv;
    private View empty;
    private TextView tvTotal;
    private TextView tvClear;
    private com.google.android.material.button.MaterialButton btnMarkAll;
    private final List<Bill> data = new ArrayList<>();
    private Adapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_unreconciled);
        dao = new BillDao(this);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        rv = findViewById(R.id.rv_unrecon);
        empty = findViewById(R.id.ll_empty);
        tvTotal = findViewById(R.id.tv_unrecon_total);
        tvClear = findViewById(R.id.tv_unrecon_clear);
        btnMarkAll = findViewById(R.id.btn_mark_all);

        adapter = new Adapter();
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);

        btnMarkAll.setOnClickListener(v -> confirmMarkAll());
        tvClear.setOnClickListener(v -> confirmMarkAll());
        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        DbExecutor.io(() -> {
            List<Bill> list = dao.queryUnreconciled(LIMIT);
            DbExecutor.main(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                data.clear();
                data.addAll(list);
                adapter.notifyDataSetChanged();
                bindChrome();
            });
        });
    }

    private void bindChrome() {
        boolean isEmpty = data.isEmpty();
        empty.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        rv.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        // 空的时候别再解释「这些交易为什么只有通知」——那是在给不存在的行做注解
        findViewById(R.id.tv_unrecon_desc).setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        tvTotal.setText(isEmpty ? "" : getString(R.string.auto_status_count, data.size()));
        tvClear.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        btnMarkAll.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        btnMarkAll.setText(getString(R.string.auto_unrecon_mark_all, data.size()));
    }

    private void confirmMarkAll() {
        if (data.isEmpty()) {
            return;
        }
        final int n = data.size();
        new AlertDialog.Builder(this)
                .setTitle(R.string.auto_unrecon_mark_title)
                .setMessage(getString(R.string.auto_unrecon_mark_msg, n))
                .setNegativeButton(R.string.auto_unrecon_cancel, null)
                .setPositiveButton(R.string.auto_unrecon_confirm, (d, w) -> {
                    List<Long> ids = new ArrayList<>(n);
                    for (Bill b : data) {
                        ids.add(b.id);
                    }
                    mark(ids, R.string.auto_unrecon_mark_done);
                })
                .show();
    }

    /** 批量标记：一次 update，不分 N 次点击；失败时如实说没改成，而不是照样刷新成空列表 */
    private void mark(final List<Long> ids, final int toastRes) {
        DbExecutor.io(() -> {
            int updated = dao.markReconciled(ids);
            DbExecutor.main(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (updated > 0) {
                    Toast.makeText(this, getString(toastRes, updated), Toast.LENGTH_SHORT).show();
                }
                load();
            });
        });
    }

    private class Adapter extends RecyclerView.Adapter<Adapter.Holder> {

        class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView merchant;
            final TextView meta;
            final TextView amount;
            final View mark;

            Holder(View v) {
                super(v);
                icon = v.findViewById(R.id.iv_cat);
                merchant = v.findViewById(R.id.tv_merchant);
                meta = v.findViewById(R.id.tv_meta);
                amount = v.findViewById(R.id.tv_amount);
                mark = v.findViewById(R.id.btn_mark);
            }
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new Holder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_unrecon_bill, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            final Bill bill = data.get(position);
            h.icon.setImageResource(Category.iconOf(bill.type, bill.category));
            h.icon.setImageTintList(null);

            String name = bill.merchant != null && !bill.merchant.isEmpty()
                    ? bill.merchant
                    : (bill.note == null || bill.note.isEmpty()
                    ? getString(R.string.auto_status_none) : bill.note);
            h.merchant.setText(name);

            // meta 里显式写出「仅通知」：这一行就是用户理解「为什么它在未对账里」的全部依据
            String when = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(bill.txnTime > 0 ? bill.txnTime : bill.createdAt));
            h.meta.setText(bill.category + " · " + when + " · "
                    + getString(R.string.auto_unrecon_tag));

            h.amount.setText(MoneyUtil.formatWithSign(bill.amount, bill.type));
            h.amount.setTextColor(ContextCompat.getColor(UnreconciledActivity.this,
                    bill.isExpense() ? R.color.expense_red : R.color.income_green));

            h.mark.setOnClickListener(v -> {
                List<Long> one = new ArrayList<>(1);
                one.add(bill.id);
                mark(one, R.string.auto_unrecon_marked_one);
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }
}
