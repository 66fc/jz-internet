package com.jzteam.ledger.screenshot;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.net.Uri;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 本机 OCR：读取相册里的截图并在设备上识别中文，不上传任何图片。
 * <p>
 * 只做「图片 → 文本」，不碰数据库、不发通知；识别失败由调用方留痕。
 */
public class ScreenshotOcr implements AutoCloseable {

    private static final String TAG = "ScreenshotOcr";
    /**
     * 截图通常 1080×2400。自动扫描先用 1800 长边快速识别，
     * 金额/商户没把握时再按 2560 原图复核；手动选图直接用原图。
     */
    static final int FAST_EDGE = 1800;
    static final int MAX_EDGE = 2560;
    /** 解码上限：超过这个长边才用 inSampleSize，避免大图把内存打爆 */
    private static final int MAX_DECODE_EDGE = 3600;

    /**
     * ML Kit 的识别器复用：每次截图都新建 client 会重复加载中文模型，
     * 真机上首张截图经常多等 300～800ms。这里进程内只保留一个实例，
     * 识别调用都在 screenshot-ocr 单线程里串行执行。
     */
    private static volatile TextRecognizer sharedRecognizer;

    private static TextRecognizer recognizer() {
        TextRecognizer value = sharedRecognizer;
        if (value == null) {
            synchronized (ScreenshotOcr.class) {
                value = sharedRecognizer;
                if (value == null) {
                    value = TextRecognition.getClient(
                            new ChineseTextRecognizerOptions.Builder().build());
                    sharedRecognizer = value;
                }
            }
        }
        return value;
    }

    /** 同步识别（调用方必须在后台线程）；失败抛异常，由上层记录原因 */
    public String recognize(Context context, Uri uri) throws Exception {
        return recognize(context, uri, MAX_EDGE);
    }

    String recognize(Context context, Uri uri, int maxEdge) throws Exception {
        Bitmap bitmap = decode(context, uri, maxEdge);
        if (bitmap == null) {
            throw new IllegalStateException("图片解码失败");
        }
        long started = System.currentTimeMillis();
        try {
            InputImage image = InputImage.fromBitmap(bitmap, 0);
            // 不要用 Tasks.await(..., timeout)：超时后 ML Kit 的原生任务仍在跑，
            // 这里 recycle bitmap、ScreenshotProcessor 再 close recognizer，
            // 会让识别线程踩到已释放内存，表现为「识别完截图后闪退」。
            Text text = Tasks.await(recognizer().process(image));
            String value = OcrTextCorrector.correct(flatten(text));
            // ML Kit 偶尔会整行漏掉页面顶部的大号金额（拼多多「先用后付」页就是
            // 「-25.08」整行没识别出来，后面的日期、订单号却都在）。金额是记账的
            // 硬前提，缺了就裁顶部区域放大再识别一次，只把带小数的金额行补回去。
            if (!hasDecimalAmount(value)) {
                String amountLine = recognizeAmountRegion(bitmap);
                if (!amountLine.isEmpty()) {
                    value = value + "\n" + amountLine;
                }
            }
            Log.d(TAG, "ocr " + bitmap.getWidth() + "x" + bitmap.getHeight()
                    + " chars=" + value.length()
                    + " cost=" + (System.currentTimeMillis() - started) + "ms");
            return value;
        } finally {
            bitmap.recycle();
        }
    }

    /**
     * 整页识别里没有任何小数金额时，裁出页面上半部分放大再识别一次。
     * 只补「带小数」的行，避免把日期、订单号、状态文字重复拼进正文。
     */
    private String recognizeAmountRegion(Bitmap source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int top = Math.round(height * 0.08f);
        int bottom = Math.round(height * 0.62f);
        if (width <= 0 || bottom <= top) {
            return "";
        }
        Bitmap crop = null;
        Bitmap scaled = null;
        try {
            crop = Bitmap.createBitmap(source, 0, top, width, bottom - top);
            int targetWidth = Math.min(2160, crop.getWidth() * 2);
            float scale = targetWidth / (float) crop.getWidth();
            scaled = Bitmap.createScaledBitmap(crop, targetWidth,
                    Math.max(1, Math.round(crop.getHeight() * scale)), true);
            Text text = Tasks.await(recognizer().process(InputImage.fromBitmap(scaled, 0)));
            String value = OcrTextCorrector.correct(flatten(text));
            StringBuilder sb = new StringBuilder();
            for (String raw : value.split("\n")) {
                String line = raw.trim();
                // 只收金额行：必须有小数点后 1~2 位，日期和时间不会被误收
                if (!line.matches(".*\\d+[.．]\\d{1,2}.*")) {
                    continue;
                }
                if (sb.indexOf(line) >= 0) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line);
            }
            return sb.toString();
        } catch (Exception e) {
            Log.w(TAG, "金额区域复核失败", e);
            return "";
        } finally {
            if (scaled != null && scaled != crop) {
                scaled.recycle();
            }
            if (crop != null) {
                crop.recycle();
            }
        }
    }

    private static boolean hasDecimalAmount(String text) {
        return text != null && text.matches("(?s).*\\d+[.．]\\d{2}.*");
    }

    /**
     * 按行拼回文本。ML Kit 的 Text#getText() 在大段文字里偶尔会把相邻块粘在一起；
     * 按 TextBlock/Line 逐行拼，能保住「商户名单独一行」这种版式信息。
     * <p>
     * 必须按 bounding box 的 y（再按 x）排序：ML Kit 返回的 block 顺序不保证是
     * 阅读顺序，支付宝账单页会出现「为您推荐」排在「-428.49」前面的情况，
     * 导致商户被取成页面底部的推荐词。排序后金额上方才是真正的商户标题。
     */
    private static String flatten(Text text) {
        if (text == null) {
            return "";
        }
        List<Text.Line> lines = new ArrayList<>();
        for (Text.TextBlock block : text.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                if (line.getText() != null && !line.getText().isEmpty()) {
                    lines.add(line);
                }
            }
        }
        if (!lines.isEmpty()) {
            Collections.sort(lines, LINE_ORDER);
            StringBuilder sb = new StringBuilder();
            for (Text.Line line : lines) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(line.getText());
            }
            return sb.toString();
        }
        String fallback = text.getText();
        return fallback == null ? "" : fallback;
    }

    private static final Comparator<Text.Line> LINE_ORDER = (a, b) -> {
        Rect ra = a.getBoundingBox();
        Rect rb = b.getBoundingBox();
        if (ra == null && rb == null) {
            return 0;
        }
        if (ra == null) {
            return 1;
        }
        if (rb == null) {
            return -1;
        }
        // 同一行的左右两段文字 top 可能差几个像素，先按行再按列。
        int top = ra.top - rb.top;
        if (Math.abs(top) > 8) {
            return top;
        }
        int left = ra.left - rb.left;
        return left != 0 ? left : top;
    };

    private static Bitmap decode(Context context, Uri uri, int maxEdge) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }

        int sample = 1;
        int sourceMaxEdge = Math.max(bounds.outWidth, bounds.outHeight);
        // 注意：inSampleSize 只能是 2 的幂。之前直接用它压到 1800，
        // 1080×2400 会被压成 540×1200；这里只在大图时降采样。
        while (sourceMaxEdge / sample > MAX_DECODE_EDGE) {
            sample *= 2;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            decoded = BitmapFactory.decodeStream(in, null, options);
        } catch (OutOfMemoryError e) {
            Log.w(TAG, "decode oom, sample=" + sample, e);
            return null;
        }
        if (decoded == null) {
            return null;
        }
        try {
            return scaleDown(decoded, maxEdge);
        } catch (OutOfMemoryError e) {
            Log.w(TAG, "scale oom, keep " + decoded.getWidth() + "x" + decoded.getHeight(), e);
            return decoded;
        }
    }

    private static Bitmap scaleDown(Bitmap source, int maxEdge) {
        int width = source.getWidth();
        int height = source.getHeight();
        int longest = Math.max(width, height);
        if (longest <= maxEdge) {
            return source;
        }
        float scale = maxEdge / (float) longest;
        int targetWidth = Math.max(1, Math.round(width * scale));
        int targetHeight = Math.max(1, Math.round(height * scale));
        Bitmap scaled = Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true);
        if (scaled != source) {
            source.recycle();
        }
        return scaled;
    }

    @Override
    public void close() {
        // 识别器是进程级共享实例，不在这里关闭；否则下一张截图会用到已释放的
        // ML Kit client，表现为「第一张能识别，第二张必失败」。
    }
}
