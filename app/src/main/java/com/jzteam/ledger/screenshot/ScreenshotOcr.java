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
import java.util.concurrent.TimeUnit;

/**
 * 本机 OCR：读取相册里的截图并在设备上识别中文，不上传任何图片。
 * <p>
 * 只做「图片 → 文本」，不碰数据库、不发通知；识别失败由调用方留痕。
 */
public class ScreenshotOcr implements AutoCloseable {

    private static final String TAG = "ScreenshotOcr";
    /**
     * 截图通常 1080×2400，限制长边能明显降低内存与识别时间。
     * 上限不能低于 2400：1080 宽的截图若按 2 倍降采样到 540 宽，20–30px 的小字会糊，
     * 「商户全称」「订单号」这类关键字段首当其冲；2400 长边 ARGB 约 10MB，用完即 recycle。
     */
    private static final int MAX_EDGE = 2400;
    private static final long TIMEOUT_SECONDS = 25L;

    private final TextRecognizer recognizer = TextRecognition.getClient(
            new ChineseTextRecognizerOptions.Builder().build());

    /** 同步识别（调用方必须在后台线程）；失败抛异常，由上层记录原因 */
    public String recognize(Context context, Uri uri) throws Exception {
        Bitmap bitmap = decode(context, uri);
        if (bitmap == null) {
            throw new IllegalStateException("图片解码失败");
        }
        try {
            InputImage image = InputImage.fromBitmap(bitmap, 0);
            Text text = Tasks.await(recognizer.process(image), TIMEOUT_SECONDS, TimeUnit.SECONDS);
            String value = text == null ? null : text.getText();
            return value == null ? "" : value;
        } finally {
            bitmap.recycle();
        }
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
        while (maxEdge / sample > MAX_EDGE) {
            sample *= 2;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            return BitmapFactory.decodeStream(in, null, options);
        } catch (OutOfMemoryError e) {
            Log.w(TAG, "decode oom, sample=" + sample, e);
            return null;
        }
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
