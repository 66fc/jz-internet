package com.jzteam.ledger;

import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputFilter;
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
import com.jzteam.ledger.util.Category;
import com.jzteam.ledger.util.Prefs;

import java.util.List;

/**
 * 分类管理：内置分类只读（灰色「内置」标签），自定义分类支持新增 / 重命名 / 删除。
 * 删除分类不会连带删除账单，历史账单的图标会回落到「其他」，数据不丢。
 */
public class CategoryActivity extends AppCompatActivity {

    private static final int MAX_NAME_LENGTH = 6;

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
        if (name.isEmpty()) {
            Toast.makeText(this, R.string.category_name_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        for (String s : Category.namesOf(type)) {
            if (s.equals(name) && !s.equals(original)) {
                Toast.makeText(this, R.string.category_exists, Toast.LENGTH_SHORT).show();
                return;
            }
        }
        List<String> custom = prefs.getCustomCategories(type);
        int index = original == null ? -1 : custom.indexOf(original);
        if (index >= 0) {
            custom.set(index, name);
        } else {
            custom.add(name);
        }
        prefs.setCustomCategories(type, custom);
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
            if (view == null) {
                view = getLayoutInflater().inflate(R.layout.item_category, parent, false);
            }
            String name = names[position];
            boolean builtIn = Category.isBuiltIn(type, name);

            TextView tvName = view.findViewById(R.id.tv_name);
            TextView tvTag = view.findViewById(R.id.tv_tag);
            ImageButton btnEdit = view.findViewById(R.id.btn_edit);
            ImageButton btnDelete = view.findViewById(R.id.btn_delete);
            FrameLayout box = view.findViewById(R.id.icon_box);
            ImageView icon = view.findViewById(R.id.iv_cat);

            tvName.setText(name);
            tvTag.setVisibility(builtIn ? View.VISIBLE : View.GONE);
            btnEdit.setVisibility(builtIn ? View.GONE : View.VISIBLE);
            btnDelete.setVisibility(builtIn ? View.GONE : View.VISIBLE);

            int color = Category.colorOf(type, name);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(dp(11));
            bg.setColor((0x22 << 24) | (color & 0x00FFFFFF));
            box.setBackground(bg);

            icon.setImageResource(Category.iconOf(type, name));
            icon.setColorFilter(color);

            btnEdit.setOnClickListener(v -> showEditDialog(name));
            btnDelete.setOnClickListener(v -> confirmDelete(name));
            return view;
        }
    }
}
