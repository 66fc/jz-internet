package com.jzteam.ledger.fragment;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.github.mikephil.charting.charts.BarChart;
import com.github.mikephil.charting.charts.PieChart;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.components.YAxis;
import com.github.mikephil.charting.data.BarData;
import com.github.mikephil.charting.data.BarDataSet;
import com.github.mikephil.charting.data.BarEntry;
import com.github.mikephil.charting.data.PieData;
import com.github.mikephil.charting.data.PieDataSet;
import com.github.mikephil.charting.data.PieEntry;
import com.github.mikephil.charting.formatter.ValueFormatter;
import com.jzteam.ledger.MainActivity;
import com.jzteam.ledger.R;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DateFormat;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 统计页（方案 B）：
 * 置顶预算微卡（点击弹设置窗）+ 细环分类占比与右侧图例 + 圆角进度条排行 + 近 6 月趋势。
 * 全部采用语义色 Token，浅/深色模式下图表与文字对比度均清晰。
 */
public class StatsFragment extends Fragment {

    private TextView tvSubtitle;
    private TextView btnDimExpense;
    private TextView btnDimIncome;
    private TextView tvBudgetInfo;
    private TextView tvBudgetPctBadge;
    /** 6.0 金环：一条金色阶梯，从金高光到深铜，不再用 12 色分类盘。 */
    private static final int[] GOLD_RAMP = {
            0xFFF2D98F, 0xFFD2AC45, 0xFFA9862F, 0xFF7A5A18, 0xFF4A3A14
    };

    private PieChart pieChart;
    private BarChart barChart;
    private LinearLayout legendContainer;
    private LinearLayout rankContainer;

    private TextView tvServiceMeta;
    private TextView tvServiceCompare;
    private TextView tvServiceExpense;
    private TextView tvServicePrevExpense;
    private TextView tvServiceIncome;
    private TextView tvServicePrevIncome;
    private com.google.android.material.button.MaterialButton btnRunStats;

    private BillDao dao;
    private Prefs prefs;
    private int statsType = Bill.TYPE_EXPENSE;

    /** 后台统计跑完会发应用内广播，页面据此刷新卡片 */
    private final android.content.BroadcastReceiver statsReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, android.content.Intent intent) {
            if (intent != null
                    && com.jzteam.ledger.service.StatsService.ACTION_STATS_UPDATED
                    .equals(intent.getAction())) {
                String ym = intent.getStringExtra(com.jzteam.ledger.service.StatsService.EXTRA_YM);
                if (ym == null || ym.equals(currentYm())) {
                    refreshServiceCard();
                }
            }
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_stats, container, false);
        dao = new BillDao(requireContext());
        prefs = new Prefs(requireContext());

        tvSubtitle = root.findViewById(R.id.tv_stats_subtitle);
        btnDimExpense = root.findViewById(R.id.btn_dim_expense);
        btnDimIncome = root.findViewById(R.id.btn_dim_income);
        tvBudgetInfo = root.findViewById(R.id.tv_budget_info);
        tvBudgetPctBadge = root.findViewById(R.id.tv_budget_pct_badge);
        pieChart = root.findViewById(R.id.pie_chart);
        barChart = root.findViewById(R.id.bar_chart);
        legendContainer = root.findViewById(R.id.legend_container);
        rankContainer = root.findViewById(R.id.rank_container);

        tvServiceMeta = root.findViewById(R.id.tv_service_meta);
        tvServiceCompare = root.findViewById(R.id.tv_service_compare);
        tvServiceExpense = root.findViewById(R.id.tv_service_expense);
        tvServicePrevExpense = root.findViewById(R.id.tv_service_prev_expense);
        tvServiceIncome = root.findViewById(R.id.tv_service_income);
        tvServicePrevIncome = root.findViewById(R.id.tv_service_prev_income);
        btnRunStats = root.findViewById(R.id.btn_run_stats);
        btnRunStats.setOnClickListener(v -> {
            com.jzteam.ledger.service.StatsService.start(requireContext(), currentYm());
            Toast.makeText(requireContext(), R.string.stats_service_running,
                    Toast.LENGTH_SHORT).show();
            btnRunStats.setEnabled(false);
            btnRunStats.postDelayed(() -> btnRunStats.setEnabled(true), 2500);
        });

        root.findViewById(R.id.budget_stats_card).setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).showBudgetDialog();
            }
        });

        btnDimExpense.setOnClickListener(v -> switchDimension(Bill.TYPE_EXPENSE));
        btnDimIncome.setOnClickListener(v -> switchDimension(Bill.TYPE_INCOME));
        applyDimensionTabs();
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
        refreshServiceCard();
    }

    @Override
    public void onStart() {
        super.onStart();
        requireContext().registerReceiver(statsReceiver,
                new android.content.IntentFilter(
                        com.jzteam.ledger.service.StatsService.ACTION_STATS_UPDATED));
    }

    @Override
    public void onStop() {
        super.onStop();
        try {
            requireContext().unregisterReceiver(statsReceiver);
        } catch (IllegalArgumentException ignored) {
            // 未注册成功时解绑会抛，忽略
        }
    }

    /** 读后台算好的月度快照（SharedPreferences），没有就显示引导文案 */
    private void refreshServiceCard() {
        if (tvServiceMeta == null) {
            return;
        }
        com.jzteam.ledger.stats.MonthStats stats =
                com.jzteam.ledger.stats.StatsStore.load(requireContext(), currentYm());
        if (stats == null) {
            tvServiceMeta.setText(R.string.stats_service_meta_none);
            tvServiceCompare.setText(R.string.stats_service_empty);
            tvServiceExpense.setText("—");
            tvServicePrevExpense.setText("—");
            tvServiceIncome.setText("—");
            tvServicePrevIncome.setText("—");
            return;
        }
        String time = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                .format(new Date(stats.updatedAt));
        tvServiceMeta.setText(getString(R.string.stats_service_meta_time, time));
        tvServiceExpense.setText(MoneyUtil.format(stats.expense));
        tvServicePrevExpense.setText(MoneyUtil.format(stats.prevExpense));
        tvServiceIncome.setText(MoneyUtil.format(stats.income));
        tvServicePrevIncome.setText(MoneyUtil.format(stats.prevIncome));
        if (stats.prevExpense <= 0d) {
            tvServiceCompare.setText(R.string.stats_service_no_prev);
        } else {
            double pct = (stats.expense - stats.prevExpense) / stats.prevExpense * 100d;
            if (Math.abs(pct) < 0.05d) {
                tvServiceCompare.setText(R.string.stats_service_delta_flat);
            } else {
                String val = String.format(Locale.CHINA, "%.1f%%", Math.abs(pct));
                tvServiceCompare.setText(getString(pct > 0
                        ? R.string.stats_service_delta_up
                        : R.string.stats_service_delta_down, val));
            }
        }
    }

    private String currentYm() {
        androidx.fragment.app.FragmentActivity activity = getActivity();
        if (activity instanceof MainActivity) {
            return ((MainActivity) activity).getCurrentMonth();
        }
        return DateUtil.monthOf(DateUtil.today());
    }

    private void switchDimension(int type) {
        if (statsType == type) {
            return;
        }
        statsType = type;
        applyDimensionTabs();
        refresh();
    }

    private void applyDimensionTabs() {
        boolean isExp = statsType == Bill.TYPE_EXPENSE;
        btnDimExpense.setBackgroundResource(isExp ? R.drawable.bg_pill_selected : 0);
        btnDimIncome.setBackgroundResource(isExp ? 0 : R.drawable.bg_pill_selected);
        btnDimExpense.setTextColor(ContextCompat.getColor(requireContext(), 
                isExp ? R.color.glyph_on : R.color.text_sub));
        btnDimIncome.setTextColor(ContextCompat.getColor(requireContext(), 
                isExp ? R.color.text_sub : R.color.income_green));
    }

    public void refresh() {
        if (dao == null || getContext() == null) {
            return;
        }
        String ym = (getActivity() instanceof MainActivity)
                ? ((MainActivity) getActivity()).getCurrentMonth()
                : DateUtil.currentMonth();
        tvSubtitle.setText(DateFormat.month(requireContext(), ym).toUpperCase());
        setupBudget(ym);
        setupPieAndLegend(ym);
        setupRank(ym);
        setupBar(ym);
    }

    private void setupBudget(String ym) {
        long budget = prefs.getBudget(ym);
        long spent = dao.sumByMonth(ym, Bill.TYPE_EXPENSE);

        if (budget <= 0) {
            tvBudgetInfo.setText(R.string.stats_budget_empty);
            tvBudgetPctBadge.setText(R.string.profile_section_settings);
            tvBudgetPctBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.glyph_on));
            return;
        }

        long remain = budget - spent;
        boolean over = remain < 0;
        int pct = (int) Math.min(999L, spent * 100L / budget);
        tvBudgetInfo.setText(getString(over ? R.string.budget_info_over : R.string.budget_info_left,
                MoneyUtil.format(Math.abs(remain)),
                MoneyUtil.format(budget)));
        tvBudgetPctBadge.setText(getString(R.string.percent_value, pct));
        tvBudgetPctBadge.setTextColor(ContextCompat.getColor(requireContext(), 
                over ? R.color.expense_red : R.color.glyph_on));
    }

    private void setupPieAndLegend(String ym) {
        legendContainer.removeAllViews();
        List<BillDao.CategorySum> sums = dao.sumByCategory(ym, statsType);
        String emptyMsg = getString(statsType == Bill.TYPE_EXPENSE
                ? R.string.stats_empty_expense : R.string.stats_empty_income);

        if (sums.isEmpty()) {
            pieChart.clear();
            pieChart.setNoDataText(emptyMsg);
            pieChart.setNoDataTextColor(ContextCompat.getColor(requireContext(), R.color.text_sub));
            pieChart.invalidate();

            TextView tv = new TextView(requireContext());
            tv.setText(emptyMsg);
            tv.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_sub));
            tv.setTextSize(12.5f);
            legendContainer.addView(tv);
            return;
        }

        List<PieEntry> entries = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        long total = 0;
        int idx = 0;
        for (BillDao.CategorySum sum : sums) {
            entries.add(new PieEntry(sum.amount / 100f, sum.category));
            colors.add(GOLD_RAMP[idx % GOLD_RAMP.length]);
            idx++;
            total += sum.amount;
        }

        PieDataSet dataSet = new PieDataSet(entries, "");
        dataSet.setColors(colors);
        dataSet.setSliceSpace(2.5f);
        dataSet.setDrawValues(false);

        pieChart.setData(new PieData(dataSet));
        pieChart.getDescription().setEnabled(false);
        pieChart.getLegend().setEnabled(false);
        pieChart.setDrawEntryLabels(false);
        pieChart.setHoleRadius(76f);
        pieChart.setTransparentCircleRadius(0f);
        pieChart.setHoleColor(android.graphics.Color.TRANSPARENT);
        pieChart.setCenterText((statsType == Bill.TYPE_EXPENSE ? "总支出\n" : "总收入\n")
                + MoneyUtil.format(total));
        pieChart.setCenterTextSize(18f);
        pieChart.setCenterTextColor(ContextCompat.getColor(requireContext(), R.color.gold_hi));
        pieChart.setRotationAngle(-90f);
        pieChart.animateY(500);
        pieChart.invalidate();

        LayoutInflater inflater = LayoutInflater.from(requireContext());
        int limit = Math.min(sums.size(), 5);
        for (int i = 0; i < limit; i++) {
            BillDao.CategorySum sum = sums.get(i);
            View row = inflater.inflate(R.layout.item_stats_legend, legendContainer, false);
            View dot = row.findViewById(R.id.v_legend_dot);
            TextView tvName = row.findViewById(R.id.tv_legend_name);
            TextView tvPct = row.findViewById(R.id.tv_legend_pct);

            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(GOLD_RAMP[i % GOLD_RAMP.length]);
            dot.setBackground(circle);

            int percent = total == 0 ? 0 : (int) Math.round(sum.amount * 100.0 / total);
            tvName.setText(sum.category);
            tvPct.setText(getString(R.string.percent_value, percent));
            legendContainer.addView(row);
        }
    }

    private void setupRank(String ym) {
        rankContainer.removeAllViews();
        List<BillDao.CategorySum> sums = dao.sumByCategory(ym, statsType);
        if (sums.isEmpty()) {
            TextView empty = new TextView(requireContext());
            empty.setText(statsType == Bill.TYPE_EXPENSE
                    ? R.string.stats_empty_expense : R.string.stats_empty_income);
            empty.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_sub));
            empty.setTextSize(12.5f);
            rankContainer.addView(empty);
            return;
        }

        long total = 0;
        for (BillDao.CategorySum sum : sums) {
            total += sum.amount;
        }

        LayoutInflater inflater = LayoutInflater.from(requireContext());
        for (BillDao.CategorySum sum : sums) {
            View row = inflater.inflate(R.layout.item_stats_rank, rankContainer, false);
            ImageView ivIcon = row.findViewById(R.id.iv_rank_icon);
            TextView tvName = row.findViewById(R.id.tv_rank_name);
            TextView tvValue = row.findViewById(R.id.tv_rank_value);
            ProgressBar pb = row.findViewById(R.id.pb_rank);

            int catColor = GOLD_RAMP[sums.indexOf(sum) % GOLD_RAMP.length];
            int percent = total == 0 ? 0 : (int) Math.round(sum.amount * 100.0 / total);

            ivIcon.setImageResource(Category.iconOf(statsType, sum.category));
            ivIcon.setColorFilter(catColor);
            tvName.setText(sum.category);
            tvValue.setText(getString(R.string.amount_with_percent,
                    MoneyUtil.format(sum.amount), percent));
            pb.setProgress(Math.max(2, percent));
            pb.setProgressTintList(ColorStateList.valueOf(catColor));

            final String category = sum.category;
            row.setOnClickListener(v -> {
                if (getActivity() instanceof MainActivity) {
                    ((MainActivity) getActivity()).showCategoryBillsSheet(statsType, category);
                }
            });
            rankContainer.addView(row);
        }
    }

    private void setupBar(String ym) {
        List<BillDao.MonthPoint> points = dao.lastMonths(ym, 6, statsType);
        int baseColor = ContextCompat.getColor(requireContext(), 
                statsType == Bill.TYPE_EXPENSE ? R.color.brand_primary : R.color.income_green);
        int mutedColor = (baseColor & 0x00FFFFFF) | 0x59000000;
        int subColor = ContextCompat.getColor(requireContext(), R.color.text_sub);
        int gridColor = ContextCompat.getColor(requireContext(), R.color.divider);

        List<BarEntry> entries = new ArrayList<>();
        List<Integer> barColors = new ArrayList<>();
        final String[] labels = new String[points.size()];
        for (int i = 0; i < points.size(); i++) {
            entries.add(new BarEntry(i, points.get(i).amount / 100f));
            labels[i] = DateFormat.shortMonth(requireContext(), points.get(i).ym);
            barColors.add(i == points.size() - 1 ? baseColor : mutedColor);
        }

        BarDataSet dataSet = new BarDataSet(entries, "");
        dataSet.setColors(barColors);
        dataSet.setValueTextSize(9.5f);
        dataSet.setValueTextColor(subColor);
        dataSet.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                return value < 1f ? "" : String.valueOf(Math.round(value));
            }
        });

        BarData data = new BarData(dataSet);
        data.setBarWidth(0.5f);
        barChart.setData(data);
        barChart.getDescription().setEnabled(false);
        barChart.getLegend().setEnabled(false);
        barChart.setScaleEnabled(false);
        barChart.setFitBars(true);

        XAxis xAxis = barChart.getXAxis();
        xAxis.setPosition(XAxis.XAxisPosition.BOTTOM);
        xAxis.setDrawGridLines(false);
        xAxis.setDrawAxisLine(false);
        xAxis.setTextColor(subColor);
        xAxis.setGranularity(1f);
        xAxis.setValueFormatter(new ValueFormatter() {
            @Override
            public String getFormattedValue(float value) {
                int index = Math.round(value);
                return (index >= 0 && index < labels.length) ? labels[index] : "";
            }
        });

        YAxis leftAxis = barChart.getAxisLeft();
        leftAxis.setDrawAxisLine(false);
        leftAxis.setDrawGridLines(false);
        leftAxis.setDrawLabels(false);
        leftAxis.setAxisMinimum(0f);

        barChart.getAxisRight().setEnabled(false);
        barChart.animateY(500);
        barChart.invalidate();
    }
}
