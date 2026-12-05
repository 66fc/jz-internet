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
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.MoneyUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 账单列表适配器（ListView）：左边分类色图标块，右边金额按收支着色。
 * 分类底块用分类色的低透明度版本，图标本身用分类色，深浅色模式下都压得住。
 */
public class BillAdapter extends BaseAdapter {

    /** 分类底块的透明度：约 18%，太浅看不清、太深盖住图标 */
    private static final int BACKGROUND_ALPHA = 0x2E000000;
    private static final float ICON_CORNER_DP = 14f;

    private final List<Bill> data = new ArrayList<>();

    public void setData(List<Bill> list) {
        data.clear();
        if (list != null) {
            data.addAll(list);
        }
        notifyDataSetChanged();
    }

    public List<Bill> getData() {
        return data;
    }

    @Override
    public int getCount() {
        return data.size();
    }

    @Override
    public Bill getItem(int position) {
        return data.get(position);
    }

    @Override
    public long getItemId(int position) {
        return data.get(position).id;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_bill, parent, false);
            holder = new ViewHolder();
            holder.iconBox = convertView.findViewById(R.id.icon_box);
            holder.icon = convertView.findViewById(R.id.iv_cat);
            holder.category = convertView.findViewById(R.id.tv_category);
            holder.note = convertView.findViewById(R.id.tv_note);
            holder.amount = convertView.findViewById(R.id.tv_amount);
            holder.date = convertView.findViewById(R.id.tv_date);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        Context ctx = parent.getContext();
        Bill bill = data.get(position);

        int color = Category.colorOf(bill.type, bill.category);
        float density = ctx.getResources().getDisplayMetrics().density;
        GradientDrawable box = new GradientDrawable();
        box.setShape(GradientDrawable.RECTANGLE);
        box.setCornerRadius(ICON_CORNER_DP * density);
        box.setColor((color & 0x00FFFFFF) | BACKGROUND_ALPHA);
        holder.iconBox.setBackground(box);

        holder.icon.setImageResource(Category.iconOf(bill.type, bill.category));
        holder.icon.setColorFilter(color);

        holder.category.setText(bill.category);
        if (bill.note == null || bill.note.isEmpty()) {
            holder.note.setVisibility(View.GONE);
        } else {
            holder.note.setVisibility(View.VISIBLE);
            holder.note.setText(bill.note);
        }

        holder.amount.setText(MoneyUtil.formatWithSign(bill.amount, bill.type));
        holder.amount.setTextColor(ContextCompat.getColor(ctx, 
                bill.isExpense() ? R.color.expense_red : R.color.income_green));
        holder.date.setText(DateUtil.displayDay(bill.date));
        return convertView;
    }

    private static class ViewHolder {
        FrameLayout iconBox;
        ImageView icon;
        TextView category;
        TextView note;
        TextView amount;
        TextView date;
    }
}
