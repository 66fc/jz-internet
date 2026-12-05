package com.jzteam.ledger;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.fragment.BillListFragment;
import com.jzteam.ledger.fragment.StatsFragment;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import java.util.Calendar;

/**
 * 首页：顶部汇总 + Tab（支出 / 收入 / 统计）+ FAB 记一笔。
 */
public class MainActivity extends AppCompatActivity {

    private TextView tvHello;
    private TextView tvUser;
    private TextView tvTotalExpense;
    private TextView tvTotalIncome;
    private TextView tvBalance;
    private TextView tvMonth;
    private View budgetBlock;
    private TextView tvBudgetLeft;
    private TextView tvBudgetTotal;
    private ProgressBar pbBudget;

    private BillDao dao;
    private Prefs prefs;
    private String currentMonth;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        dao = new BillDao(this);
        prefs = new Prefs(this);
        currentMonth = DateUtil.currentMonth();

        tvHello = findViewById(R.id.tv_hello);
        tvUser = findViewById(R.id.tv_user);
        tvTotalExpense = findViewById(R.id.tv_total_expense);
        tvTotalIncome = findViewById(R.id.tv_total_income);
        tvBalance = findViewById(R.id.tv_balance);
        tvMonth = findViewById(R.id.tv_month);
        budgetBlock = findViewById(R.id.budget_block);
        tvBudgetLeft = findViewById(R.id.tv_budget_left);
        tvBudgetTotal = findViewById(R.id.tv_budget_total);
        pbBudget = findViewById(R.id.pb_budget);

        tvMonth.setText(DateUtil.displayMonth(currentMonth));
        tvHello.setText(greeting());
        tvUser.setText(prefs.getUsername());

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
    protected void onResume() {
        super.onResume();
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
