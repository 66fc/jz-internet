package com.jzteam.ledger.fragment;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.ContextMenu;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.jzteam.ledger.AddBillActivity;
import com.jzteam.ledger.MainActivity;
import com.jzteam.ledger.R;
import com.jzteam.ledger.adapter.BillAdapter;
import com.jzteam.ledger.db.Bill;
import com.jzteam.ledger.db.BillDao;
import com.jzteam.ledger.util.DbExecutor;
import com.jzteam.ledger.util.DateUtil;

import java.util.List;

/**
 * 收支列表页：支出/收入两种类型共用这一个 Fragment。
 * 点击进入编辑，长按列表项弹出上下文菜单（编辑 / 删除）。
 */
public class BillListFragment extends Fragment {

    private static final String ARG_TYPE = "arg_type";

    private int type;
    private BillDao dao;
    private BillAdapter adapter;
    private ListView listView;
    private View emptyView;
    private TextView tvEmptyTitle;

    public static BillListFragment newInstance(int type) {
        Bundle args = new Bundle();
        args.putInt(ARG_TYPE, type);
        BillListFragment fragment = new BillListFragment();
        fragment.setArguments(args);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        type = getArguments() == null ? Bill.TYPE_EXPENSE : getArguments().getInt(ARG_TYPE);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_bill_list, container, false);
        dao = new BillDao(requireContext());
        adapter = new BillAdapter();

        listView = root.findViewById(R.id.list_bill);
        emptyView = root.findViewById(R.id.empty_view);
        tvEmptyTitle = root.findViewById(R.id.tv_empty_title);
        listView.setAdapter(adapter);
        tvEmptyTitle.setText(type == Bill.TYPE_EXPENSE ? R.string.empty_expense : R.string.empty_income);
        registerForContextMenu(listView);

        listView.setOnItemClickListener((parent, view, position, id) -> {
            Bill bill = adapter.getBillAt(position);
            if (bill == null) {
                return;
            }
            Intent intent = new Intent(requireContext(), AddBillActivity.class);
            intent.putExtra(AddBillActivity.EXTRA_BILL_ID, bill.id);
            startActivity(intent);
        });
        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    /** 读取宿主 MainActivity 当前月份并刷新按日分组列表 */
    public void refresh() {
        if (dao == null || adapter == null) {
            return;
        }
        final String ym = (getActivity() instanceof MainActivity)
                ? ((MainActivity) getActivity()).getCurrentMonth()
                : DateUtil.currentMonth();
        final int queryType = type;
        // 查库放后台，回主线程再改视图；Fragment 已 detach 就丢弃结果
        DbExecutor.io(() -> {
            final List<Bill> bills = dao.queryByMonth(ym, queryType);
            DbExecutor.main(() -> {
                if (!isAdded() || adapter == null || emptyView == null) {
                    return;
                }
                adapter.setData(bills, queryType);
                boolean empty = bills.isEmpty();
                emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
                listView.setVisibility(empty ? View.GONE : View.VISIBLE);
            });
        });
    }

    @Override
    public void onCreateContextMenu(@NonNull ContextMenu menu, @NonNull View v,
                                    @Nullable ContextMenu.ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);
        AdapterView.AdapterContextMenuInfo info =
                (AdapterView.AdapterContextMenuInfo) menuInfo;
        if (info == null || adapter.getBillAt(info.position) == null) {
            return;
        }
        requireActivity().getMenuInflater().inflate(R.menu.bill_context, menu);
        menu.setHeaderTitle(R.string.app_name);
    }

    @Override
    public boolean onContextItemSelected(@NonNull MenuItem item) {
        AdapterView.AdapterContextMenuInfo info =
                (AdapterView.AdapterContextMenuInfo) item.getMenuInfo();
        if (info == null) {
            return super.onContextItemSelected(item);
        }
        Bill bill = adapter.getBillAt(info.position);
        if (bill == null) {
            return super.onContextItemSelected(item);
        }

        if (item.getItemId() == R.id.action_edit) {
            Intent intent = new Intent(requireContext(), AddBillActivity.class);
            intent.putExtra(AddBillActivity.EXTRA_BILL_ID, bill.id);
            startActivity(intent);
            return true;
        }
        if (item.getItemId() == R.id.action_delete) {
            new AlertDialog.Builder(requireContext())
                    .setMessage(R.string.delete_confirm)
                    .setNegativeButton(R.string.delete_confirm_no, null)
                    .setPositiveButton(R.string.delete_confirm_yes, (dialog, which) -> {
                        dao.delete(bill.id);
                        Toast.makeText(requireContext(), R.string.deleted, Toast.LENGTH_SHORT).show();
                        refresh();
                        if (getActivity() instanceof MainActivity) {
                            ((MainActivity) getActivity()).refreshSummary();
                        }
                    })
                    .show();
            return true;
        }
        return super.onContextItemSelected(item);
    }
}
