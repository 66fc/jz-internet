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
        String imageKey = hash(context, uri);

        // 同一张截图已经入账/待确认时，不必再跑一遍 OCR。启动时回看最近一小时的
        // 截图、相册变更重复通知，都会走到这里；重复 OCR 是设置页「识别慢」的
        // 常见来源。失败/丢弃的事件不跳过，方便升级解析器后重试。
        NotifyEventStore.Event previous = new NotifyEventStore(context)
                .latestByKey("screenshot:" + imageKey);
        if (previous != null && (previous.state == DbHelper.NE_STATE_POSTED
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
            String text = ocr.recognize(context, uri);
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
