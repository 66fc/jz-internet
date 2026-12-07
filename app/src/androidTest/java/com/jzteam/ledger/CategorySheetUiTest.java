package com.jzteam.ledger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

import android.view.View;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.jzteam.ledger.db.Bill;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.lang.reflect.Field;

/** 分类账单弹层：选中胶囊要可读，列表不能被 BottomSheet 抢走滚动手势。 */
@RunWith(AndroidJUnit4.class)
public class CategorySheetUiTest {

    @Test
    public void selectedPillUsesReadableColorAndSheetDoesNotInterceptScroll() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                activity.showCategoryBillsSheet(Bill.TYPE_INCOME, "其他");
                BottomSheetDialog dialog = readCategorySheet(activity);
                assertNotNull("分类账单弹层没有打开", dialog);

                TextView month = dialog.findViewById(R.id.btn_scope_month);
                assertNotNull(month);
                assertEquals(ContextCompat.getColor(activity, R.color.on_pill_selected),
                        month.getCurrentTextColor());

                View bottomSheet = dialog.findViewById(
                        com.google.android.material.R.id.design_bottom_sheet);
                assertNotNull(bottomSheet);
                assertFalse("弹层不能抢走 ListView 的竖向手势",
                        BottomSheetBehavior.from(bottomSheet).isDraggable());

                dialog.dismiss();
            });
        }
    }

    private static BottomSheetDialog readCategorySheet(MainActivity activity) {
        try {
            Field field = MainActivity.class.getDeclaredField("categorySheet");
            field.setAccessible(true);
            return (BottomSheetDialog) field.get(activity);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
