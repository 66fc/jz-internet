package com.jzteam.ledger.adapter;

import androidx.core.content.ContextCompat;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import com.jzteam.ledger.R;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DateFormat;
import com.jzteam.ledger.util.MoneyUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 账单列表适配器（方案 B 按日分组）：
 * 每天先显示一行日期 + 当日小计，组内账单用 1dp 发丝线分隔，组尾隐藏分割线。
 */
public class BillAdapter extends BaseAdapter {

    private static final int TYPE_HEADER = 0;
    private static final int TYPE_BILL = 1;

    /** 分类底块的透明度：约 18%，浅深色下都柔和耐看 */
    private static final int BACKGROUND_ALPHA = 0x2E000000;
    private static final float ICON_CORNER_DP = 12f;

    private final List<RowItem> rows = new ArrayList<>();
    /** 分类圆角底块缓存：key = 类型|分类，避免每次 bind 都 new GradientDrawable */
    private final Map<String, GradientDrawable> boxCache = new HashMap<>();
    private float density;
    private int expenseColor;
    private int incomeColor;
    private boolean initialized;

    public void setData(Context context, List<Bill> list, int billType) {
        setData(context, list, billType, true);
    }

    /**
     * @param groupByDay 按日分组（默认）。按金额排序时传 false：金额顺序和日期顺序本来
     *                   就不一致，再插日期头会出现「12月06日」下面跟着 12月02日 的账，
     *                   所以改成平铺，日期挪到每行副标题里。
     */
    public void setData(Context context, List<Bill> list, int billType, boolean groupByDay) {
        rows.clear();
        if (list != null && !list.isEmpty()) {
            if (!groupByDay) {
                for (int i = 0; i < list.size(); i++) {
                    rows.add(RowItem.bill(list.get(i), i == list.size() - 1, true));
                }
                notifyDataSetChanged();
                return;
            }
            Map<String, List<Bill>> grouped = new LinkedHashMap<>();
            for (Bill b : list) {
                String key = b.date == null ? "" : b.date;
                List<Bill> bucket = grouped.get(key);
                if (bucket == null) {
                    bucket = new ArrayList<>();
                    grouped.put(key, bucket);
                }
                bucket.add(b);
            }
            for (Map.Entry<String, List<Bill>> entry : grouped.entrySet()) {
                List<Bill> dayBills = entry.getValue();
                long daySum = 0L;
                for (Bill b : dayBills) {
                    // 日合计必须和月合计同一口径：待确认/已忽略/转账红包不计，退款按负数抵消。
                    // 直接累加 amount 会得到「日合计 556.50、月合计 323.50」这种对不上的数。
                    if (!b.countsInStats()) {
                        continue;
                    }
                    daySum += b.kind == Bill.KIND_REFUND ? -b.amount : b.amount;
                }
                rows.add(RowItem.header(DateFormat.day(context, entry.getKey()), daySum, billType));
                for (int i = 0; i < dayBills.size(); i++) {
                    rows.add(RowItem.bill(dayBills.get(i), i == dayBills.size() - 1, false));
                }
            }
        }
        notifyDataSetChanged();
    }

    public Bill getBillAt(int position) {
        if (position < 0 || position >= rows.size()) {
            return null;
        }
        return rows.get(position).bill;
    }

    /**
     * 按账单 id 取，位置无关。
     * <p>
     * 长按菜单弹出后列表可能被刷新，position 已经不可靠（会删错账单），
     * 所以菜单操作统一走 id 查。
     */
    public Bill getBillById(long id) {
        for (RowItem row : rows) {
            if (row.bill != null && row.bill.id == id) {
                return row.bill;
            }
        }
        return null;
    }

    @Override
    public int getCount() {
        return rows.size();
    }

    @Override
    public Object getItem(int position) {
        return rows.get(position);
    }

    @Override
    public long getItemId(int position) {
        Bill b = rows.get(position).bill;
        return b != null ? b.id : -position - 1L;
    }

    @Override
    public int getViewTypeCount() {
        return 2;
    }

    @Override
    public int getItemViewType(int position) {
        return rows.get(position).isHeader ? TYPE_HEADER : TYPE_BILL;
    }

    @Override
    public boolean isEnabled(int position) {
        return !rows.get(position).isHeader;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        RowItem item = rows.get(position);
        Context ctx = parent.getContext();

        if (item.isHeader) {
            HeaderHolder hh;
            if (convertView == null) {
                convertView = LayoutInflater.from(ctx)
                        .inflate(R.layout.item_bill_day_header, parent, false);
                hh = new HeaderHolder();
                hh.dayTitle = convertView.findViewById(R.id.tv_day_title);
                hh.daySum = convertView.findViewById(R.id.tv_day_sum);
                convertView.setTag(hh);
            } else {
                hh = (HeaderHolder) convertView.getTag();
            }
            hh.dayTitle.setText(item.dayTitle);
            int resId = item.billType == Bill.TYPE_EXPENSE
                    ? R.string.day_sum_expense : R.string.day_sum_income;
            hh.daySum.setText(ctx.getString(resId, MoneyUtil.format(item.daySum)));
            return convertView;
        }

        BillHolder holder;
        if (convertView == null) {
            convertView = LayoutInflater.from(ctx)
                    .inflate(R.layout.item_bill, parent, false);
            holder = new BillHolder();
            holder.iconBox = convertView.findViewById(R.id.icon_box);
            holder.icon = convertView.findViewById(R.id.iv_cat);
            holder.category = convertView.findViewById(R.id.tv_category);
            holder.note = convertView.findViewById(R.id.tv_note);
            holder.amount = convertView.findViewById(R.id.tv_amount);
            holder.divider = convertView.findViewById(R.id.v_divider);
            convertView.setTag(holder);
        } else {
            holder = (BillHolder) convertView.getTag();
        }

        Bill bill = item.bill;
        int color = Category.colorOf(bill.type, bill.category);
        if (!initialized) {
            density = ctx.getResources().getDisplayMetrics().density;
            expenseColor = ContextCompat.getColor(ctx, R.color.expense_red);
            incomeColor = ContextCompat.getColor(ctx, R.color.income_green);
            initialized = true;
        }
        // 圆角底色按「类型|分类」缓存，避免每次 bind 都 new GradientDrawable
        String boxKey = bill.type + "|" + bill.category;
        GradientDrawable box = boxCache.get(boxKey);
        if (box == null) {
            box = new GradientDrawable();
            box.setShape(GradientDrawable.RECTANGLE);
            box.setCornerRadius(ICON_CORNER_DP * density);
            box.setColor((color & 0x00FFFFFF) | BACKGROUND_ALPHA);
            boxCache.put(boxKey, box);
        }
        holder.iconBox.setBackground(box);

        // 复用 View 的图标只在分类变化时才重新 setImageResource，省掉滚动时的重复解码
        int iconRes = Category.iconOf(bill.type, bill.category);
        if (holder.iconRes != iconRes) {
            holder.icon.setImageResource(iconRes);
            holder.iconRes = iconRes;
        }
        holder.icon.setColorFilter(color);

        holder.category.setText(bill.category);
        String note = bill.note == null ? "" : bill.note.trim();
        // 自动入账 / 导入产生的账单要能一眼认出来源，否则用户会怀疑「我没记过这笔」
        String srcTag = null;
        if (bill.source == Bill.SOURCE_NOTIFY) {
            srcTag = ctx.getString(R.string.auto_source_notify);
        } else if (bill.source == Bill.SOURCE_IMPORT) {
            srcTag = ctx.getString(R.string.auto_source_import);
        } else if (bill.status == Bill.STATUS_PENDING) {
            srcTag = ctx.getString(R.string.auto_pending_title);
        }
        if (item.showDate) {
            // 平铺排序时没有日期头，副标题补上日期，否则看不出这笔是哪天的
            String day = DateFormat.day(ctx, bill.date);
            String tail = srcTag == null ? note
                    : (note.isEmpty() ? srcTag : note + " · " + srcTag);
            holder.note.setText(tail.isEmpty() ? day : day + " · " + tail);
            holder.note.setVisibility(View.VISIBLE);
        } else if (note.isEmpty() && srcTag == null) {
            holder.note.setVisibility(View.GONE);
        } else {
            holder.note.setVisibility(View.VISIBLE);
            holder.note.setText(note.isEmpty() ? srcTag : note + " · " + srcTag);
        }

        holder.amount.setText(MoneyUtil.formatWithSign(bill.amount, bill.type));
        holder.amount.setTextColor(bill.isExpense() ? expenseColor : incomeColor);
        holder.divider.setVisibility(item.lastInGroup ? View.INVISIBLE : View.VISIBLE);
        return convertView;
    }

    private static class RowItem {
        final boolean isHeader;
        final String dayTitle;
        final long daySum;
        final int billType;
        final Bill bill;
        final boolean lastInGroup;
        /** 平铺模式下把日期写进副标题 */
        final boolean showDate;

        private RowItem(boolean isHeader, String dayTitle, long daySum, int billType,
                        Bill bill, boolean lastInGroup, boolean showDate) {
            this.isHeader = isHeader;
            this.dayTitle = dayTitle;
            this.daySum = daySum;
            this.billType = billType;
            this.bill = bill;
            this.lastInGroup = lastInGroup;
            this.showDate = showDate;
        }

        static RowItem header(String dayTitle, long daySum, int billType) {
            return new RowItem(true, dayTitle, daySum, billType, null, false, false);
        }

        static RowItem bill(Bill bill, boolean lastInGroup, boolean showDate) {
            return new RowItem(false, null, 0L, bill.type, bill, lastInGroup, showDate);
        }
    }

    private static class HeaderHolder {
        TextView dayTitle;
        TextView daySum;
    }

    private static class BillHolder {
        FrameLayout iconBox;
        ImageView icon;
        /** 当前绑定的图标资源 id，用于跳过重复 setImageResource */
        int iconRes;
        TextView category;
        TextView note;
        TextView amount;
        View divider;
    }
}
