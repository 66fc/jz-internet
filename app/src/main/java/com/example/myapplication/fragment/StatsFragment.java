package com.example.myapplication.fragment;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.myapplication.R;
import com.example.myapplication.db.Bill;
import com.example.myapplication.db.BillDao;
import com.example.myapplication.util.Category;
import com.example.myapplication.util.DateUtil;
import com.example.myapplication.util.MoneyUtil;
import com.example.myapplication.util.Prefs;
import com.github.mikephil.charting.charts.BarChart;
import com.github.mikephil.charting.charts.PieChart;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.data.BarData;
import com.github.mikephil.charting.data.BarDataSet;
import com.github.mikephil.charting.data.BarEntry;
import com.github.mikephil.charting.data.PieData;
import com.github.mikephil.charting.data.PieDataSet;
import com.github.mikephil.charting.data.PieEntry;
import com.github.mikephil.charting.formatter.ValueFormatter;

import java.util.ArrayList;
import java.util.List;

/**
 * 统计页：本月分类占比（饼图）+ 分类排行 + 近 6 个月支出（柱状图）+ 预算进度。
 */
public class StatsFragment extends Fragment {

    private PieChart pieChart;
    private BarChart barChart;
    private LinearLayout rankContainer;
    private TextView tvBudgetInfo;
    private ProgressBar pbBudget;

    private BillDao dao;
    private Prefs prefs;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_stats, container, false);
        dao = new BillDao(requireContext());
        prefs = new Prefs(requireContext());

        pieChart = root.findViewById(R.id.pie_chart);
        barChart = root.findViewById(R.id.bar_chart);
        rankContainer = root.findViewById(R.id.rank_container);
        tvBudgetInfo = root.findViewById(R.id.tv_budget_info);
        pbBudget = root.findViewById(R.id.pb_budget);
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        String ym = DateUtil.currentMonth();
        setupPie(ym);
        setupRank(ym);
        setupBar(ym);
        setupBudget(ym);
    }

    private void setupPie(String ym) {
        List<BillDao.CategorySum> sums = dao.sumByCategory(ym, Bill.TYPE_EXPENSE);
        if (sums.isEmpty()) {
            pieChart.clear();
            pieChart.setNoDataText("本月还没有支出");
            pieChart.invalidate();
            return;
        }

        List<PieEntry> entries = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        long total = 0;
        for (BillDao.CategorySum sum : sums) {
            entries.add(new PieEntry(sum.amount / 100f, sum.category));
            colors.add(Category.colorOf(Bill.TYPE_EXPENSE, sum.category));
            total += sum.amount;
        }

        PieDataSet dataSet = new PieDataSet(entries, "");
        dataSet.setColors(colors);
        dataSet.setSliceSpace(2f);
        dataSet.setValueTextSize(11f);
        dataSet.setValueTextColor(Color.WHITE);

        PieData data = new PieData(dataSet);
        data.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                return Math.round(value) + "%";
            }
        });

        pieChart.setUsePercentValues(true);
        pieChart.setData(data);
        pieChart.getDescription().setEnabled(false);
        pieChart.getLegend().setEnabled(false);
        pieChart.setDrawEntryLabels(true);
        pieChart.setEntryLabelColor(Color.parseColor("#333333"));
        pieChart.setCenterText("本月支出\n" + MoneyUtil.format(total));
        pieChart.setCenterTextSize(13f);
        pieChart.setHoleRadius(52f);
        pieChart.animateY(700);
        pieChart.invalidate();
    }

    private void setupRank(String ym) {
        rankContainer.removeAllViews();
        List<BillDao.CategorySum> sums = dao.sumByCategory(ym, Bill.TYPE_EXPENSE);
        if (sums.isEmpty()) {
            TextView empty = new TextView(requireContext());
            empty.setText("本月还没有支出");
            empty.setTextColor(requireContext().getColor(R.color.text_sub));
            empty.setTextSize(13f);
            rankContainer.addView(empty);
            return;
        }

        long total = 0;
        for (BillDao.CategorySum sum : sums) {
            total += sum.amount;
        }

        for (int i = 0; i < sums.size(); i++) {
            BillDao.CategorySum sum = sums.get(i);
            LinearLayout row = new LinearLayout(requireContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(7), 0, dp(7));

            TextView name = new TextView(requireContext());
            name.setText(Category.emojiOf(Bill.TYPE_EXPENSE, sum.category) + "  " + sum.category);
            name.setTextSize(14f);
            name.setTextColor(requireContext().getColor(R.color.text_main));
            LinearLayout.LayoutParams nameLp =
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(name, nameLp);

            TextView value = new TextView(requireContext());
            int percent = total == 0 ? 0 : (int) Math.round(sum.amount * 100.0 / total);
            value.setText(MoneyUtil.format(sum.amount) + "  ·  " + percent + "%");
            value.setTextSize(13f);
            value.setTextColor(requireContext().getColor(R.color.text_sub));
            row.addView(value);

            rankContainer.addView(row);

            if (i < sums.size() - 1) {
                View divider = new View(requireContext());
                divider.setBackgroundColor(requireContext().getColor(R.color.divider));
                rankContainer.addView(divider,
                        new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            }
        }
    }

    private void setupBar(String ym) {
        List<BillDao.MonthPoint> points = dao.lastMonths(ym, 6, Bill.TYPE_EXPENSE);

        List<BarEntry> entries = new ArrayList<>();
        final String[] labels = new String[points.size()];
        for (int i = 0; i < points.size(); i++) {
            entries.add(new BarEntry(i, points.get(i).amount / 100f));
            labels[i] = DateUtil.shortMonth(points.get(i).ym);
        }

        BarDataSet dataSet = new BarDataSet(entries, "支出");
        dataSet.setColor(requireContext().getColor(R.color.brand_primary));
        dataSet.setValueTextSize(10f);
        dataSet.setValueTextColor(requireContext().getColor(R.color.text_sub));

        BarData data = new BarData(dataSet);
        data.setBarWidth(0.45f);
        barChart.setData(data);
        barChart.getDescription().setEnabled(false);
        barChart.getLegend().setEnabled(false);
        barChart.setScaleEnabled(false);
        barChart.setFitBars(true);

        XAxis xAxis = barChart.getXAxis();
        xAxis.setPosition(XAxis.XAxisPosition.BOTTOM);
        xAxis.setDrawGridLines(false);
        xAxis.setGranularity(1f);
        xAxis.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                int index = Math.round(value);
                return (index >= 0 && index < labels.length) ? labels[index] : "";
            }
        });

        barChart.getAxisRight().setEnabled(false);
        barChart.getAxisLeft().setDrawGridLines(true);
        barChart.animateY(700);
        barChart.invalidate();
    }

    private void setupBudget(String ym) {
        long budget = prefs.getBudget(ym);
        long spent = dao.sumByMonth(ym, Bill.TYPE_EXPENSE);

        if (budget <= 0) {
            tvBudgetInfo.setText(R.string.stats_budget_empty);
            pbBudget.setProgress(0);
            pbBudget.setProgressTintList(ColorStateList.valueOf(
                    requireContext().getColor(R.color.brand_primary)));
            return;
        }

        int percent = (int) Math.min(spent * 100 / budget, 100);
        pbBudget.setProgress(percent);
        boolean over = spent > budget;
        int color = requireContext().getColor(over ? R.color.expense_red : R.color.income_green);
        pbBudget.setProgressTintList(ColorStateList.valueOf(color));

        String base = "预算 " + MoneyUtil.format(budget)
                + "，已用 " + MoneyUtil.format(spent) + "（" + (spent * 100 / budget) + "%）";
        if (over) {
            base = base + "\n" + getString(R.string.stats_over_budget, MoneyUtil.fen2yuan(spent - budget));
        } else {
            base = base + "\n" + getString(R.string.stats_left_budget, MoneyUtil.fen2yuan(budget - spent));
        }
        tvBudgetInfo.setText(base);
        tvBudgetInfo.setTypeface(Typeface.DEFAULT);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
