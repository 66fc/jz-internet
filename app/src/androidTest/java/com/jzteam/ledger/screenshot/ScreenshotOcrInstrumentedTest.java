package com.jzteam.ledger.screenshot;

import android.content.Context;
import android.net.Uri;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

import static org.junit.Assert.assertTrue;

/**
 * 真机/模拟器上的 OCR 回归：用一张 1080×2400 的抖音账单详情截图，
 * 确认现在不是按 540×1200 降采样后识别，并把 OCR 原文落到外部文件方便排查。
 */
@RunWith(AndroidJUnit4.class)
public class ScreenshotOcrInstrumentedTest {

    @Test
    public void readsDouyinDetailWithoutHalvingResolution() throws Exception {
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();

        File image = new File(app.getCacheDir(), "douyin-detail.webp");
        try (InputStream in = test.getAssets().open("douyin-detail.webp");
             OutputStream out = new FileOutputStream(image)) {
            byte[] buffer = new byte[8 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }

        String text;
        try (ScreenshotOcr ocr = new ScreenshotOcr()) {
            text = ocr.recognize(app, Uri.fromFile(image));
        }

        File output = new File(app.getExternalFilesDir(null), "ocr-result.txt");
        try (OutputStream out = new FileOutputStream(output)) {
            out.write(text.getBytes("UTF-8"));
        }

        assertTrue("OCR 没有识别出文字", text != null && text.length() > 20);
        assertTrue("没有识别到账单金额: " + text, text.contains("13.8"));
    }
}
