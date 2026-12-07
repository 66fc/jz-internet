package com.jzteam.ledger.screenshot;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.InputStream;

/**
 * 本机 OCR：读取相册里的截图并在设备上识别中文，不上传任何图片。
 * <p>
 * 只做「图片 → 文本」，不碰数据库、不发通知；识别失败由调用方留痕。
 */
public class ScreenshotOcr implements AutoCloseable {

    private static final String TAG = "ScreenshotOcr";
    /**
     * 截图通常 1080×2400。之前直接按 inSampleSize=2 解成 540×1200，
     * 小字（商户名、订单号、时间）会糊掉；现在尽量保留原分辨率，
     * 只在超过 2560 时等比缩小。
     */
    private static final int MAX_EDGE = 2560;
    /** 解码上限：超过这个长边才用 inSampleSize，避免大图把内存打爆 */
    private static final int MAX_DECODE_EDGE = 3600;

    private final TextRecognizer recognizer = TextRecognition.getClient(
            new ChineseTextRecognizerOptions.Builder().build());

    /** 同步识别（调用方必须在后台线程）；失败抛异常，由上层记录原因 */
    public String recognize(Context context, Uri uri) throws Exception {
        Bitmap bitmap = decode(context, uri);
        if (bitmap == null) {
            throw new IllegalStateException("图片解码失败");
        }
        long started = System.currentTimeMillis();
        try {
            InputImage image = InputImage.fromBitmap(bitmap, 0);
            // 不要用 Tasks.await(..., timeout)：超时后 ML Kit 的原生任务仍在跑，
            // 这里 recycle bitmap、ScreenshotProcessor 再 close recognizer，
            // 会让识别线程踩到已释放内存，表现为「识别完截图后闪退」。
            Text text = Tasks.await(recognizer.process(image));
            String value = OcrTextCorrector.correct(flatten(text));
            Log.d(TAG, "ocr " + bitmap.getWidth() + "x" + bitmap.getHeight()
                    + " chars=" + value.length()
                    + " cost=" + (System.currentTimeMillis() - started) + "ms");
            return value;
        } finally {
            bitmap.recycle();
        }
    }

    /**
     * 按行拼回文本。ML Kit 的 Text#getText() 在大段文字里偶尔会把相邻块粘在一起；
     * 按 TextBlock/Line 逐行拼，能保住「商户名单独一行」这种版式信息。
     */
    private static String flatten(Text text) {
        if (text == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Text.TextBlock block : text.getTextBlocks()) {
            for (Text.Line line : block.getLines()) {
                String value = line.getText();
                if (value == null || value.isEmpty()) {
                    continue;
                }
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append(value);
            }
        }
        if (sb.length() > 0) {
            return sb.toString();
        }
        String fallback = text.getText();
        return fallback == null ? "" : fallback;
    }

    private static Bitmap decode(Context context, Uri uri) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }

        int sample = 1;
        int maxEdge = Math.max(bounds.outWidth, bounds.outHeight);
        // 注意：inSampleSize 只能是 2 的幂。之前直接用它压到 1800，
        // 1080×2400 会被压成 540×1200；这里只在大图时降采样。
        while (maxEdge / sample > MAX_DECODE_EDGE) {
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
            return scaleDown(decoded, MAX_EDGE);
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
        try {
            recognizer.close();
        } catch (Exception ignored) {
            // 关闭失败不影响已经识别出的文本
        }
    }
}
