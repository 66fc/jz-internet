package com.jzteam.ledger.fragment;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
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
import android.widget.Toast;

import androidx.core.content.ContextCompat;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.jzteam.ledger.R;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.export.CsvExporter;
import com.jzteam.ledger.service.StatsService;
import com.jzteam.ledger.stats.MonthStats;
import com.jzteam.ledger.stats.StatsStore;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.MoneyUtil;
import com.jzteam.ledger.util.Prefs;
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
import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 统计页：后台统计卡片 + 本月分类占比（饼图）+ 分类排行 + 近 6 个月支出（柱状图）+ 预算进度。
 * <p>
 * 顶部那张「后台统计」卡片显示的是 StatsService 写进 SharedPreferences 的快照，
 * 下面的图表是页面自己查库算的。两者用的是同一套 DAO 口径，
 * 卡片底部还会做一次「口径校验」，直接告诉用户两处数字是否一致。
 */
public class StatsFragment extends Fragment {

    private PieChart pieChart;
    private BarChart barChart;
    private LinearLayout rankContainer;
    private TextView tvBudgetInfo;
    private ProgressBar pbBudget;

    private TextView tvServiceStats;
    private TextView tvServiceCompare;
    private TextView tvServiceMeta;
    private MaterialButton btnExportCsv;

    private BillDao dao;
    private Prefs prefs;

    /** Service 写完之后发广播，这里收到就重读 SharedPreferences */
    private final BroadcastReceiver statsReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && StatsService.ACTION_STATS_UPDATED.equals(intent.getAction())) {
                refreshServiceStats();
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

        pieChart = root.findViewById(R.id.pie_chart);
        barChart = root.findViewById(R.id.bar_chart);
        rankContainer = root.findViewById(R.id.rank_container);
        tvBudgetInfo = root.findViewById(R.id.tv_budget_info);
        pbBudget = root.findViewById(R.id.pb_budget);

        tvServiceStats = root.findViewById(R.id.tv_service_stats);
        tvServiceCompare = root.findViewById(R.id.tv_service_compare);
        tvServiceMeta = root.findViewById(R.id.tv_service_meta);
        btnExportCsv = root.findViewById(R.id.btn_export_csv);
        btnExportCsv.setOnClickListener(v -> exportCsv());
        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        requireContext().registerReceiver(statsReceiver,
                new IntentFilter(StatsService.ACTION_STATS_UPDATED));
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

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        String ym = DateUtil.currentMonth();
        refreshServiceStats();
        setupPie(ym);
        setupRank(ym);
        setupBar(ym);
        setupBudget(ym);
    }

    /**
     * 读 StatsService 的统计结果：本月支出/收入 + 与上月的对比 + 统计时间。
     * 数据来源只有 SharedPreferences，页面绝不自己重复实现 Service 的统计逻辑。
     */
    private void refreshServiceStats() {
        if (tvServiceStats == null) {
            return;
        }
        String ym = DateUtil.currentMonth();
        MonthStats stats = StatsStore.load(requireContext(), ym);
        if (stats == null) {
            tvServiceStats.setText(R.string.stats_service_empty);
            tvServiceCompare.setVisibility(View.GONE);
            tvServiceMeta.setVisibility(View.GONE);
            return;
        }

        tvServiceStats.setText(getString(R.string.stats_service_summary,
                DateUtil.displayMonth(stats.ym),
                MoneyUtil.format(stats.expense),
                MoneyUtil.format(stats.income)));

        tvServiceCompare.setVisibility(View.VISIBLE);
        String rate = stats.expenseRateText();
        if (rate == null) {
            tvServiceCompare.setText(getString(R.string.stats_service_no_prev,
                    DateUtil.displayMonth(stats.prevYm)));
        } else {
            tvServiceCompare.setText(getString(R.string.stats_service_rate,
                    rate, MoneyUtil.format(stats.prevExpense)));
        }

        // 口径校验：用同一套 DAO 现算一遍，和 Service 写下的快照对比。
        // 只有在账单被增删改过之后才会不一致，这时提示用户重新统计。
        long liveExpense = dao.sumByMonth(ym, Bill.TYPE_EXPENSE);
        long liveIncome = dao.sumByMonth(ym, Bill.TYPE_INCOME);
        boolean same = liveExpense == stats.expense && liveIncome == stats.income;

        tvServiceMeta.setVisibility(View.VISIBLE);
        tvServiceMeta.setText(getString(R.string.stats_service_meta,
                new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(stats.updatedAt)),
                StatsStore.keyOf(stats.ym),
                getString(same ? R.string.stats_service_consistent : R.string.stats_service_stale)));
    }

    /**
     * 导出本月 CSV：查库 + 写文件放子线程（别在主线程碰 IO），
     * 写完后回到主线程弹系统分享面板（FileProvider 给的 content:// URI）。
     */
    private void exportCsv() {
        final String ym = DateUtil.currentMonth();
        final FragmentActivity activity = requireActivity();
        final Context app = activity.getApplicationContext();

        btnExportCsv.setEnabled(false);
        Toast.makeText(activity, R.string.csv_export_doing, Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            File file = null;
            String error = null;
            try {
                file = CsvExporter.export(app, ym);
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final File resultFile = file;
            final String resultError = error;

            activity.runOnUiThread(() -> {
                if (!isAdded()) {
                    return;
                }
                btnExportCsv.setEnabled(true);
                if (resultError != null) {
                    Toast.makeText(activity,
                            getString(R.string.csv_export_failed, resultError),
                            Toast.LENGTH_LONG).show();
                } else if (resultFile == null) {
                    Toast.makeText(activity, R.string.csv_export_empty, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(activity,
                            getString(R.string.csv_export_done, resultFile.getName()),
                            Toast.LENGTH_SHORT).show();
                    CsvExporter.share(requireContext(), ym, resultFile);
                }
            });
        }, "csv-export").start();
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
            empty.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_sub));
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
            name.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_main));
            LinearLayout.LayoutParams nameLp =
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            row.addView(name, nameLp);

            TextView value = new TextView(requireContext());
            int percent = total == 0 ? 0 : (int) Math.round(sum.amount * 100.0 / total);
            value.setText(MoneyUtil.format(sum.amount) + "  ·  " + percent + "%");
            value.setTextSize(13f);
            value.setTextColor(ContextCompat.getColor(requireContext(), R.color.text_sub));
            row.addView(value);

            rankContainer.addView(row);

            if (i < sums.size() - 1) {
                View divider = new View(requireContext());
                divider.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.divider));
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
        dataSet.setColor(ContextCompat.getColor(requireContext(), R.color.brand_primary));
        dataSet.setValueTextSize(10f);
        dataSet.setValueTextColor(ContextCompat.getColor(requireContext(), R.color.text_sub));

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
                    ContextCompat.getColor(requireContext(), R.color.brand_primary)));
            return;
        }

        int percent = (int) Math.min(spent * 100 / budget, 100);
        pbBudget.setProgress(percent);
        boolean over = spent > budget;
        int color = ContextCompat.getColor(requireContext(), over ? R.color.expense_red : R.color.income_green);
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
