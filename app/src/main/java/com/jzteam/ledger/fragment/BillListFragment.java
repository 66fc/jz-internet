package com.jzteam.ledger.fragment;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.ContextMenu;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.ImageView;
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
import com.jzteam.ledger.util.Prefs;
import com.jzteam.ledger.util.SortSheet;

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
    private TextView tvEmptyDesc;
    private EditText etSearch;
    private ImageView btnSearchClear;
    private TextView tvSortLabel;
    private Prefs prefs;
    /** 已 trim 的搜索词，为空表示按当前月份浏览 */
    private String keyword = "";
    /** 搜索防抖：连续打字只在停手 280ms 后查一次库 */
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingSearch;

    /**
     * 长按菜单弹出时记下的账单 id。
     * <p>
     * 菜单显示期间列表可能被 onResume / 增删改刷新，position 会错位，
     * 所以选择菜单项时必须按 id 取，不能再按 position。
     */
    private long pendingBillId = -1L;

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
        prefs = new Prefs(requireContext());
        adapter = new BillAdapter();

        listView = root.findViewById(R.id.list_bill);
        emptyView = root.findViewById(R.id.empty_view);
        tvEmptyTitle = root.findViewById(R.id.tv_empty_title);
        tvEmptyDesc = root.findViewById(R.id.tv_empty_desc);
        etSearch = root.findViewById(R.id.et_search);
        btnSearchClear = root.findViewById(R.id.btn_search_clear);
        tvSortLabel = root.findViewById(R.id.tv_sort_label);
        listView.setAdapter(adapter);
        tvEmptyTitle.setText(type == Bill.TYPE_EXPENSE ? R.string.empty_expense : R.string.empty_income);
        registerForContextMenu(listView);
        bindSearch();
        bindSort(root);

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

    /** 搜索框：输入防抖后交给 refresh 统一查库，清空按钮只在有内容时露出 */
    private void bindSearch() {
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                keyword = s == null ? "" : s.toString().trim();
                btnSearchClear.setVisibility(keyword.isEmpty() ? View.GONE : View.VISIBLE);
                if (pendingSearch != null) {
                    searchHandler.removeCallbacks(pendingSearch);
                }
                pendingSearch = BillListFragment.this::refresh;
                searchHandler.postDelayed(pendingSearch, 280);
            }
        });
        btnSearchClear.setOnClickListener(v -> etSearch.setText(""));
    }

    /** 排序胶囊：与统计页分类账单共用同一个预选项，选完立刻重查 */
    private void bindSort(View root) {
        tvSortLabel.setText(SortSheet.label(requireContext(), prefs.getBillOrder()));
        root.findViewById(R.id.btn_sort).setOnClickListener(v ->
                SortSheet.show(requireContext(), prefs.getBillOrder(), order -> {
                    prefs.setBillOrder(order);
                    com.jzteam.ledger.sync.SyncManager.get(requireContext()).requestSync();
                    tvSortLabel.setText(SortSheet.label(requireContext(), order));
                    refresh();
                }));
    }

    /** 只有按日期排序时保留「日期头 + 当日小计」，按金额排就平铺 */
    private static boolean groupByDay(int order) {
        return order == BillDao.ORDER_DATE_DESC || order == BillDao.ORDER_DATE_ASC;
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        // 视图没了还留着延时任务，回调里再碰 listView 就是空指针
        if (pendingSearch != null) {
            searchHandler.removeCallbacks(pendingSearch);
            pendingSearch = null;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }

    /** 有关键词时跨月份搜索，否则读宿主 MainActivity 当前月份并刷新按日分组列表 */
    public void refresh() {
        if (dao == null || adapter == null) {
            return;
        }
        final String ym = (getActivity() instanceof MainActivity)
                ? ((MainActivity) getActivity()).getCurrentMonth()
                : DateUtil.currentMonth();
        final int queryType = type;
        final String kw = keyword;
        final int order = prefs.getBillOrder();
        // 排序可能在统计页的分类弹层里被改过，回来时把胶囊文案对齐
        if (tvSortLabel != null) {
            tvSortLabel.setText(SortSheet.label(requireContext(), order));
        }
        // 查库放后台，回主线程再改视图；Fragment 已 detach 就丢弃结果
        DbExecutor.io(() -> {
            final List<Bill> bills = kw.isEmpty()
                    ? dao.queryByMonth(ym, queryType, order)
                    : dao.search(queryType, kw, order);
            DbExecutor.main(() -> {
                if (!isAdded() || adapter == null || emptyView == null) {
                    return;
                }
                adapter.setData(requireContext(), bills, queryType, groupByDay(order));
                boolean empty = bills.isEmpty();
                emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
                listView.setVisibility(empty ? View.GONE : View.VISIBLE);
                if (empty) {
                    boolean searching = !kw.isEmpty();
                    tvEmptyTitle.setText(searching
                            ? R.string.search_empty_title
                            : (queryType == Bill.TYPE_EXPENSE
                                    ? R.string.empty_expense : R.string.empty_income));
                    tvEmptyDesc.setText(searching
                            ? R.string.search_empty_desc : R.string.empty_desc);
                }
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
        // 菜单弹出时就把账单 id 记下来：onContextItemSelected 里再按 position 取，
        // 菜单显示期间如果列表被 onResume / 增删改刷新过，position 可能已经错位，
        // 用户以为在删 A，实际删掉的是 B
        pendingBillId = adapter.getBillAt(info.position).id;
        requireActivity().getMenuInflater().inflate(R.menu.bill_context, menu);
        menu.setHeaderTitle(R.string.app_name);
    }

    @Override
    public boolean onContextItemSelected(@NonNull MenuItem item) {
        // 用弹出菜单时记下的 id，而不是当前 position 对应的账单
        if (pendingBillId <= 0) {
            return super.onContextItemSelected(item);
        }
        Bill bill = adapter.getBillById(pendingBillId);
        long targetId = pendingBillId;
        // 用完即清：避免下次菜单选择误用上一次的 id
        pendingBillId = -1L;
        if (bill == null) {
            // 账单已经被删掉了（列表刷新过），直接放弃这次操作
            return true;
        }

        if (item.getItemId() == R.id.action_edit) {
            Intent intent = new Intent(requireContext(), AddBillActivity.class);
            intent.putExtra(AddBillActivity.EXTRA_BILL_ID, targetId);
            startActivity(intent);
            return true;
        }
        if (item.getItemId() == R.id.action_delete) {
            new AlertDialog.Builder(requireContext())
                    .setMessage(R.string.delete_confirm)
                    .setNegativeButton(R.string.delete_confirm_no, null)
                    .setPositiveButton(R.string.delete_confirm_yes, (dialog, which) -> {
                        dao.delete(targetId);
                        Toast.makeText(requireContext(), R.string.deleted, Toast.LENGTH_SHORT).show();
                        refresh();
                        if (getActivity() instanceof MainActivity) {
                            ((MainActivity) getActivity()).refreshSummary();
                        }
                        com.jzteam.ledger.sync.SyncManager.get(requireContext()).requestSync();
                    })
                    .show();
            return true;
        }
        return super.onContextItemSelected(item);
    }
}
