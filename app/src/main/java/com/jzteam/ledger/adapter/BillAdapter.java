package com.jzteam.ledger.adapter;

import androidx.core.content.ContextCompat;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.jzteam.ledger.R;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.DateUtil;
import com.jzteam.ledger.util.MoneyUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 账单列表适配器（ListView）：左边 emoji 圆底，右边金额按收支着色。
 */
public class BillAdapter extends BaseAdapter {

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
            holder.emoji = convertView.findViewById(R.id.tv_emoji);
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

        holder.emoji.setText(Category.emojiOf(bill.type, bill.category));
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Category.colorOf(bill.type, bill.category));
        holder.emoji.setBackground(circle);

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
        TextView emoji;
        TextView category;
        TextView note;
        TextView amount;
        TextView date;
    }
}
