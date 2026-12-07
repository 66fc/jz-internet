package com.jzteam.ledger;

import android.content.Context;
import android.net.Uri;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.jzteam.ledger.screenshot.ScreenshotProcessor;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** 识别一张收款截图后，自动记账页能正常打开。 */
@RunWith(AndroidJUnit4.class)
public class AutoAccountingSmokeTest {

    @Test
    public void opensAfterReceiptRecognition() throws Exception {
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();

        File image = new File(app.getCacheDir(), "auto-accounting-receipt.webp");
        try (InputStream in = test.getAssets().open("wechat-receipt-awl.webp");
             OutputStream out = new FileOutputStream(image)) {
            byte[] buffer = new byte[8 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }

        ScreenshotProcessor.processBlocking(app, Uri.fromFile(image), System.currentTimeMillis());

        try (ActivityScenario<AutoAccountingActivity> ignored =
                     ActivityScenario.launch(AutoAccountingActivity.class)) {
            // 能启动并完成 onCreate/onResume 即通过
        }
    }

    @Test
    public void opensMainAfterReceiptRecognition() throws Exception {
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();

        File image = new File(app.getCacheDir(), "main-receipt.webp");
        try (InputStream in = test.getAssets().open("wechat-receipt-awl.webp");
             OutputStream out = new FileOutputStream(image)) {
            byte[] buffer = new byte[8 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }

        ScreenshotProcessor.processBlocking(app, Uri.fromFile(image), System.currentTimeMillis());

        try (ActivityScenario<MainActivity> ignored =
                     ActivityScenario.launch(MainActivity.class)) {
            // 首页 onResume 会检查更新、刷新账单，能正常启动即通过
        }
    }
}
