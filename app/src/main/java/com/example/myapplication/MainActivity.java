package com.example.myapplication;

import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.example.myapplication.db.BillDao;
import com.example.myapplication.fragment.BillListFragment;
import com.example.myapplication.fragment.StatsFragment;
import com.example.myapplication.util.DateUtil;
import com.example.myapplication.util.MoneyUtil;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

/**
 * 首页：顶部汇总 + Tab（支出 / 收入 / 统计）+ FAB 记一笔。
 */
public class MainActivity extends AppCompatActivity {

    private TextView tvTotalExpense;
    private TextView tvTotalIncome;
    private TextView tvBalance;
    private TextView tvMonth;

    private BillDao dao;
    private String currentMonth;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        dao = new BillDao(this);
        currentMonth = DateUtil.currentMonth();

        tvTotalExpense = findViewById(R.id.tv_total_expense);
        tvTotalIncome = findViewById(R.id.tv_total_income);
        tvBalance = findViewById(R.id.tv_balance);
        tvMonth = findViewById(R.id.tv_month);
        tvMonth.setText(DateUtil.displayMonth(currentMonth));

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
