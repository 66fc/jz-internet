package com.jzteam.ledger.util;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.jzteam.ledger.R;
import com.jzteam.ledger.db.BillDao;

/**
 * 排序选择弹层：首页账单列表与统计页的分类账单共用。
 * <p>
 * 选项顺序固定为「日期倒序 / 日期正序 / 金额从高到低 / 金额从低到高」，
 * 顺序对应 {@link BillDao} 的 ORDER_* 常量，不要单独改一边。
 */
public final class SortSheet {

    public interface OnPick {
        void onPick(int order);
    }

    private static final int[] ORDERS = {
            BillDao.ORDER_DATE_DESC,
            BillDao.ORDER_DATE_ASC,
            BillDao.ORDER_AMOUNT_DESC,
            BillDao.ORDER_AMOUNT_ASC
    };

    private static final int[] ROW_IDS = {
            R.id.row_sort_date_desc,
            R.id.row_sort_date_asc,
            R.id.row_sort_amount_desc,
            R.id.row_sort_amount_asc
    };

    private static final int[] LABEL_IDS = {
            R.id.tv_sort_date_desc,
            R.id.tv_sort_date_asc,
            R.id.tv_sort_amount_desc,
            R.id.tv_sort_amount_asc
    };

    private static final int[] CHECK_IDS = {
            R.id.iv_check_date_desc,
            R.id.iv_check_date_asc,
            R.id.iv_check_amount_desc,
            R.id.iv_check_amount_asc
    };

    private SortSheet() {
    }

    /** 当前排序在胶囊上显示的文字 */
    public static String label(Context context, int order) {
        switch (order) {
            case BillDao.ORDER_DATE_ASC:
                return context.getString(R.string.sort_date_asc);
            case BillDao.ORDER_AMOUNT_DESC:
                return context.getString(R.string.sort_amount_desc);
            case BillDao.ORDER_AMOUNT_ASC:
                return context.getString(R.string.sort_amount_asc);
            case BillDao.ORDER_DATE_DESC:
            default:
                return context.getString(R.string.sort_date_desc);
        }
    }

    public static void show(Context context, int current, OnPick onPick) {
        final BottomSheetDialog dialog = new BottomSheetDialog(context);
        View view = LayoutInflater.from(context).inflate(R.layout.sheet_sort, null);
        dialog.setContentView(view);

        final View sheet = (View) view.getParent();
        sheet.setBackgroundColor(Color.TRANSPARENT);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        dialog.setOnShowListener(d -> sheet.setBackgroundResource(R.drawable.bg_bottom_sheet));

        final int colorOn = ContextCompat.getColor(context, R.color.brand_primary);
        final int colorOff = ContextCompat.getColor(context, R.color.text_main);
        for (int i = 0; i < ROW_IDS.length; i++) {
            final int order = ORDERS[i];
            boolean checked = order == current;
            View row = view.findViewById(ROW_IDS[i]);
            TextView label = view.findViewById(LABEL_IDS[i]);
            ImageView check = view.findViewById(CHECK_IDS[i]);
            label.setTextColor(checked ? colorOn : colorOff);
            label.setTypeface(null, checked
                    ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            check.setVisibility(checked ? View.VISIBLE : View.INVISIBLE);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (onPick != null) {
                    onPick.onPick(order);
                }
            });
        }
        dialog.show();
    }
}
