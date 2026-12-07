package com.jzteam.ledger.util;

import android.content.Context;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;

import java.io.ByteArrayInputStream;

/**
 * 银行导出的 PDF 流水通常是文字版，直接抽文字比逐页渲染再 OCR 快得多，也不会把
 * 表格列顺序识别乱。扫描件没有文字层时会返回空文本，由导入层提示用户。
 */
public final class BankPdfTextExtractor {

    private BankPdfTextExtractor() {
    }

    public static String extract(Context context, byte[] data) throws Exception {
        if (context != null) {
            PDFBoxResourceLoader.init(context.getApplicationContext());
        }
        try (PDDocument document = PDDocument.load(new ByteArrayInputStream(data))) {
            PDFTextStripper stripper = new PDFTextStripper();
            // 按页面坐标排序，避免 PDF 内容流把同一行的单元格拆到不同行
            stripper.setSortByPosition(true);
            stripper.setLineSeparator("\n");
            return stripper.getText(document);
        }
    }
}
