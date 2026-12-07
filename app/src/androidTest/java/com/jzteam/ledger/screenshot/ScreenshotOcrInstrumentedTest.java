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

    @Test
    public void readsAwlReceiptAndParsesAsIncome() throws Exception {
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();

        File image = new File(app.getCacheDir(), "wechat-receipt-awl.webp");
        try (InputStream in = test.getAssets().open("wechat-receipt-awl.webp");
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

        File output = new File(app.getExternalFilesDir(null), "ocr-wechat-awl.txt");
        try (OutputStream out = new FileOutputStream(output)) {
            out.write(text.getBytes("UTF-8"));
        }

        System.out.println("OCR_AWL_BEGIN\n" + text + "\nOCR_AWL_END");
        assertTrue("OCR 没有识别出文字", text != null && text.length() > 10);

        com.jzteam.ledger.auto.ParsedTxn txn =
                new ScreenshotPayParser().parse(text, 1_796_600_000_000L);
        assertTrue("金额应为 0.10 元，实际 " + txn.amountFen + " 分；OCR=" + text,
                txn.amountFen == 10);
        assertTrue("应识别为收入，实际 kind=" + txn.kind + " type=" + txn.type,
                txn.kind == com.jzteam.ledger.db.Bill.KIND_COLLECTION
                        && txn.type == com.jzteam.ledger.db.Bill.TYPE_INCOME);
        assertTrue("置信度应能自动入账，实际 " + txn.confidence,
                txn.confidence >= 85);
    }

    @Test
    public void readsWechatReceiptAndParsesAsIncome() throws Exception {
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();

        File image = new File(app.getCacheDir(), "wechat-receipt.webp");
        try (InputStream in = test.getAssets().open("wechat-receipt.webp");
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

        File output = new File(app.getExternalFilesDir(null), "ocr-wechat-receipt.txt");
        try (OutputStream out = new FileOutputStream(output)) {
            out.write(text.getBytes("UTF-8"));
        }

        com.jzteam.ledger.auto.ParsedTxn txn =
                new ScreenshotPayParser().parse(text, 1_796_600_000_000L);
        assertTrue("OCR 没有识别出收款页文字: " + text, text.length() > 10);
        assertTrue("金额应为 0.10 元，实际 " + txn.amountFen + " 分；OCR=" + text,
                txn.amountFen == 10);
        assertTrue("应识别为收入，实际 kind=" + txn.kind + " type=" + txn.type,
                txn.kind == com.jzteam.ledger.db.Bill.KIND_COLLECTION
                        && txn.type == com.jzteam.ledger.db.Bill.TYPE_INCOME);
        assertTrue("置信度应能自动入账，实际 " + txn.confidence,
                txn.confidence >= 85);
    }
}
