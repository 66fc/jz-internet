package com.jzteam.ledger.screenshot;

import android.content.Context;
import android.net.Uri;

import com.jzteam.ledger.auto.NotifyEventStore;
import com.jzteam.ledger.auto.ParsedTxn;
import com.jzteam.ledger.db.DbHelper;

import java.io.InputStream;
import java.security.MessageDigest;

/**
 * 单张截图的完整处理链：内容指纹 → 本机 OCR → 支付解析 → 入账。
 * <p>
 * 同步方法，调用方必须放在后台线程（服务用自己的线程，设置页用 DbExecutor）。
 * 不持有 Activity/Service 引用，避免识别过程中界面销毁导致泄漏。
 */
public final class ScreenshotProcessor {

    private ScreenshotProcessor() {
    }

    public static ScreenshotRouter.Result processBlocking(Context context, Uri uri, long capturedAt) {
        return processBlocking(context, uri, capturedAt, true);
    }

    /**
     * @param automatic true 表示来自相册监听，已经处理过的截图不再 OCR；
     *                  false 表示用户手动选图，失败/丢弃的记录允许重试。
     */
    public static ScreenshotRouter.Result processBlocking(Context context, Uri uri,
                                                         long capturedAt, boolean automatic) {
        String imageKey = hash(context, uri);

        // 同一张截图已经处理过时，不必再跑一遍 OCR。启动时回看最近一小时的
        // 截图、相册变更重复通知，都会走到这里；重复 OCR 是「识别慢」的
        // 常见来源。自动扫描连失败/丢弃也不再重试，手动选图仍可重试。
        NotifyEventStore.Event previous = new NotifyEventStore(context)
                .latestByKey("screenshot:" + imageKey);
        if (previous != null && (automatic
                || previous.state == DbHelper.NE_STATE_POSTED
                || previous.state == DbHelper.NE_STATE_PENDING)) {
            ScreenshotRouter.Result result = new ScreenshotRouter.Result();
            result.duplicate = true;
            result.state = previous.state;
            result.imageKey = imageKey;
            result.reason = "这张截图已经处理过";
            if (previous.amountFen > 0) {
                ParsedTxn txn = new ParsedTxn();
                txn.amountFen = previous.amountFen;
                txn.confidence = previous.confidence;
                result.txn = txn;
            }
            return result;
        }

        try (ScreenshotOcr ocr = new ScreenshotOcr()) {
            // 自动扫描先用较小尺寸快速识别；金额或商户没把握时再用原图复核。
            // 手动选图直接按原图识别，优先保证准确率。
            String text = ocr.recognize(context, uri,
                    automatic ? ScreenshotOcr.FAST_EDGE : ScreenshotOcr.MAX_EDGE);
            if (automatic && needsFullResolution(text, capturedAt)) {
                String full = ocr.recognize(context, uri, ScreenshotOcr.MAX_EDGE);
                if (full != null && (text == null || full.length() > text.length())) {
                    text = full;
                }
            }
            if (text == null || text.trim().isEmpty()) {
                return new ScreenshotRouter(context).recordFailure(
                        imageKey, "截图里没有识别到文字", capturedAt);
            }
            return new ScreenshotRouter(context).handle(imageKey, text, capturedAt);
        } catch (Exception e) {
            String message = e.getMessage();
            return new ScreenshotRouter(context).recordFailure(
                    imageKey,
                    message == null || message.trim().isEmpty() ? "截图识别失败" : message,
                    capturedAt);
        }
    }

    /** 快速识别结果是否值得用原图再跑一次 */
    private static boolean needsFullResolution(String text, long capturedAt) {
        if (text == null || text.trim().isEmpty()) {
            return true;
        }
        if (!ScreenshotPayParser.looksLikePayment(text)) {
            // 还没看到支付字样，但出现 ¥ 金额时仍可能是支付页，给它一次原图机会。
            return text.matches("(?s).*[¥￥]\\s*\\d+.*");
        }
        ParsedTxn fast = new ScreenshotPayParser().parse(text, capturedAt);
        return !fast.ok() || fast.merchant == null;
    }

    /** 图片内容 SHA-256；读取失败时退化成 uri + 时间的指纹，至少保证本次不重复 */
    private static String hash(Context context, Uri uri) {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                return fallback(uri, null);
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                md.update(buffer, 0, read);
            }
            return hex(md.digest());
        } catch (Exception e) {
            return fallback(uri, e);
        }
    }

    private static String fallback(Uri uri, Exception e) {
        String base = uri == null ? "null" : uri.toString();
        return "fallback:" + Integer.toHexString((base + "|" + System.currentTimeMillis()).hashCode());
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
