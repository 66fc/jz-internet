package com.jzteam.ledger;

import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.textfield.TextInputEditText;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.Prefs;

import java.util.List;

/**
 * 分类管理：内置分类只读（灰色「内置」标签），自定义分类支持新增 / 重命名 / 删除。
 * 删除分类不会连带删除账单，历史账单的图标会回落到「其他」，数据不丢。
 */
public class CategoryActivity extends AppCompatActivity {

    private Prefs prefs;
    private int type = Bill.TYPE_EXPENSE;
    private String[] names = new String[0];
    private CategoryAdapter adapter;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_category);

        prefs = new Prefs(this);
        Category.refresh(this);

        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_add_category).setOnClickListener(v -> showEditDialog(null));

        TabLayout tab = findViewById(R.id.tab_cat);
        tab.addTab(tab.newTab().setText(R.string.tab_expense));
        tab.addTab(tab.newTab().setText(R.string.tab_income));
        tab.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab t) {
                type = t.getPosition() == 0 ? Bill.TYPE_EXPENSE : Bill.TYPE_INCOME;
                reload();
            }

            @Override
            public void onTabUnselected(TabLayout.Tab t) {
            }

            @Override
            public void onTabReselected(TabLayout.Tab t) {
            }
        });

        ListView list = findViewById(R.id.list_category);
        adapter = new CategoryAdapter();
        list.setAdapter(adapter);
        reload();
    }

    private void reload() {
        Category.refresh(this);
        names = Category.namesOf(type);
        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }
    }

    /** original 为 null 表示新增，否则为重命名 */
    private void showEditDialog(String original) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_input, null);
        dialog.setContentView(view);
        if (view.getParent() instanceof View) {
            ((View) view.getParent()).setBackgroundColor(android.graphics.Color.TRANSPARENT);
        }

        ((TextView) view.findViewById(R.id.tv_input_title)).setText(
                original == null ? R.string.category_add : R.string.category_edit);

        TextInputEditText et = view.findViewById(R.id.et_input);
        if (original != null) {
            et.setText(original);
            et.setSelection(original.length());
        }

        view.findViewById(R.id.btn_input_cancel).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_input_ok).setOnClickListener(v -> {
            String name = et.getText() == null ? "" : et.getText().toString().trim();
            dialog.dismiss();
            saveCategory(original, name);
        });

        dialog.show();
        et.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        }
    }

    private void saveCategory(String original, String name) {
        Prefs.CategoryNameError error = Prefs.checkCategoryName(name);
        if (error == Prefs.CategoryNameError.EMPTY) {
            Toast.makeText(this, R.string.category_name_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        if (error == Prefs.CategoryNameError.TOO_LONG) {
            Toast.makeText(this, getString(R.string.category_name_too_long,
                    Prefs.CATEGORY_NAME_MAX_LENGTH), Toast.LENGTH_SHORT).show();
            return;
        }
        if (error == Prefs.CategoryNameError.ILLEGAL_CHAR) {
            Toast.makeText(this, R.string.category_name_illegal, Toast.LENGTH_SHORT).show();
            return;
        }
        String trimmed = name.trim();
        for (String s : Category.namesOf(type)) {
            if (s.equals(trimmed) && !s.equals(original)) {
                Toast.makeText(this, R.string.category_exists, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        List<String> custom = prefs.getCustomCategories(type);
        int index = original == null ? -1 : custom.indexOf(original);
        if (index >= 0) {
            custom.set(index, trimmed);
        } else {
            custom.add(trimmed);
        }
        prefs.setCustomCategories(type, custom);
        // 重命名要把历史账单一起迁过去，否则统计页会同时冒出「旧名」和「新名」
        // 两个分类，旧账单的图标还会回落成「其他」。
        // 删除分类时不迁移（那是刻意的：保留历史分类名，数据不丢）。
        if (original != null && !original.equals(trimmed)) {
            int moved = new BillDao(this).renameCategory(type, original, trimmed);
            if (moved > 0) {
                Toast.makeText(this, getString(R.string.category_renamed_moved, moved),
                        Toast.LENGTH_SHORT).show();
            }
        }
        reload();
    }

    private void confirmDelete(String name) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.sheet_confirm, null);
        dialog.setContentView(view);
        if (view.getParent() instanceof View) {
            ((View) view.getParent()).setBackgroundColor(android.graphics.Color.TRANSPARENT);
        }

        ((TextView) view.findViewById(R.id.tv_confirm_title)).setText(R.string.category_delete);
        ((TextView) view.findViewById(R.id.tv_confirm_message))
                .setText(getString(R.string.category_delete_confirm, name));
        ((TextView) view.findViewById(R.id.btn_confirm_ok)).setText(R.string.delete_confirm_yes);

        view.findViewById(R.id.btn_confirm_cancel).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_confirm_ok).setOnClickListener(v -> {
            dialog.dismiss();
            List<String> custom = prefs.getCustomCategories(type);
            custom.remove(name);
            prefs.setCustomCategories(type, custom);
            reload();
        });
        dialog.show();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private class CategoryAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return names.length;
        }

        @Override
        public Object getItem(int position) {
            return names[position];
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View view = convertView;
            Holder holder;
            if (view == null) {
                view = getLayoutInflater().inflate(R.layout.item_category, parent, false);
                holder = new Holder(view);
                view.setTag(holder);
            } else {
                // 复用已 inflate 的行：原来每次 getView 都做 6 次 findViewById
                holder = (Holder) view.getTag();
            }
            String name = names[position];
            boolean builtIn = Category.isBuiltIn(type, name);

            holder.tvName.setText(name);
            holder.tvTag.setVisibility(builtIn ? View.VISIBLE : View.GONE);
            holder.btnEdit.setVisibility(builtIn ? View.GONE : View.VISIBLE);
            holder.btnDelete.setVisibility(builtIn ? View.GONE : View.VISIBLE);

            int color = Category.colorOf(type, name);
            // 复用同一个 GradientDrawable，只改颜色：原来每行都 new 一个
            holder.bg.setColor((0x22 << 24) | (color & 0x00FFFFFF));
            holder.box.setBackground(holder.bg);

            holder.icon.setImageResource(Category.iconOf(type, name));
            holder.icon.setColorFilter(color);

            // 监听器要跟着当前行重新绑，否则复用的行会拿到上一行的分类名
            holder.btnEdit.setOnClickListener(v -> showEditDialog(name));
            holder.btnDelete.setOnClickListener(v -> confirmDelete(name));
            return view;
        }

        /** 行内控件缓存 + 一个可复用的圆角背景 */
        private class Holder {
            final TextView tvName;
            final TextView tvTag;
            final ImageButton btnEdit;
            final ImageButton btnDelete;
            final FrameLayout box;
            final ImageView icon;
            final GradientDrawable bg;

            Holder(View view) {
                tvName = view.findViewById(R.id.tv_name);
                tvTag = view.findViewById(R.id.tv_tag);
                btnEdit = view.findViewById(R.id.btn_edit);
                btnDelete = view.findViewById(R.id.btn_delete);
                box = view.findViewById(R.id.icon_box);
                icon = view.findViewById(R.id.iv_cat);
                bg = new GradientDrawable();
                bg.setShape(GradientDrawable.RECTANGLE);
                bg.setCornerRadius(dp(11));
            }
        }
    }
}
