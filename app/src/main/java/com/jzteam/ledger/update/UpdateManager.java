package com.jzteam.ledger.update;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import com.jzteam.ledger.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;

/**
 * 下载、校验、安装 APK。
 *
 * <p>下载交给系统 DownloadManager：通知栏有进度，退到后台也不会断。
 * 下载完成后按 latest.json 里的 sha256 校验，校验不过直接删掉，绝不安装半截包。
 */
public final class UpdateManager {

    public interface Callback {
        void onProgress(int percent);

        void onReady(File apk);

        void onError(String message);
    }

    private static volatile UpdateManager instance;

    private final Context app;
    private final DownloadManager downloadManager;
    private final Handler main = new Handler(Looper.getMainLooper());

    private long downloadId = -1L;
    private boolean downloading;
    private File pendingApk;

    private UpdateManager(Context context) {
        this.app = context.getApplicationContext();
        this.downloadManager = (DownloadManager) app.getSystemService(Context.DOWNLOAD_SERVICE);
    }

    public static UpdateManager get(Context context) {
        if (instance == null) {
            synchronized (UpdateManager.class) {
                if (instance == null) {
                    instance = new UpdateManager(context);
                }
            }
        }
        return instance;
    }

    public boolean isDownloading() {
        return downloading;
    }

    public void download(UpdateInfo info, Callback callback) {
        if (downloading) {
            callback.onError(app.getString(R.string.update_busy));
            return;
        }
        if (downloadManager == null) {
            callback.onError(app.getString(R.string.update_download_failed, "系统下载服务不可用"));
            return;
        }

        File base = app.getExternalFilesDir(null);
        if (base == null) {
            callback.onError(app.getString(R.string.update_download_failed, "外置存储不可用"));
            return;
        }
        File dir = new File(base, "update");
        if (!dir.exists() && !dir.mkdirs()) {
            callback.onError(app.getString(R.string.update_download_failed, "无法创建下载目录"));
            return;
        }

        File apk = new File(dir, "jz-ledger-" + info.versionCode + ".apk");
        if (apk.exists() && !apk.delete()) {
            callback.onError(app.getString(R.string.update_download_failed, "无法覆盖旧安装包"));
            return;
        }

        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(info.apkUrl));
        request.setTitle(app.getString(R.string.update_download_title, info.versionName));
        request.setDescription(app.getString(R.string.update_download_desc));
        request.setMimeType("application/vnd.android.package-archive");
        request.setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setDestinationInExternalFilesDir(app, null, "update/" + apk.getName());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(false);
        }

        try {
            downloadId = downloadManager.enqueue(request);
        } catch (Exception e) {
            callback.onError(app.getString(R.string.update_download_failed, messageOf(e)));
            return;
        }

        downloading = true;
        poll(info, apk, callback);
    }

    private void poll(UpdateInfo info, File apk, Callback callback) {
        main.postDelayed(() -> {
            if (!downloading) {
                return;
            }
            DownloadManager.Query query = new DownloadManager.Query().setFilterById(downloadId);
            Cursor cursor = null;
            try {
                cursor = downloadManager.query(query);
                if (cursor != null && cursor.moveToFirst()) {
                    int status = getInt(cursor, DownloadManager.COLUMN_STATUS, -1);
                    long done = getLong(cursor, DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR, 0);
                    long total = getLong(cursor, DownloadManager.COLUMN_TOTAL_SIZE_BYTES, -1);

                    if (total > 0) {
                        int percent = (int) Math.min(100L, done * 100L / total);
                        callback.onProgress(percent);
                    }

                    if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        downloading = false;
                        verify(apk, info, callback);
                        return;
                    }
                    if (status == DownloadManager.STATUS_FAILED) {
                        downloading = false;
                        int reason = getInt(cursor, DownloadManager.COLUMN_REASON, -1);
                        callback.onError(app.getString(R.string.update_download_failed,
                                "错误码 " + reason));
                        return;
                    }
                }
            } catch (Exception e) {
                downloading = false;
                callback.onError(app.getString(R.string.update_download_failed, messageOf(e)));
                return;
            } finally {
                if (cursor != null) {
                    cursor.close();
                }
            }
            poll(info, apk, callback);
        }, 500L);
    }

    private void verify(File apk, UpdateInfo info, Callback callback) {
        new Thread(() -> {
            String error = null;
            if (!apk.exists()) {
                error = app.getString(R.string.update_verify_failed);
            } else if (info.size > 0 && apk.length() != info.size) {
                error = app.getString(R.string.update_verify_failed);
            } else {
                try {
                    String actual = sha256(apk);
                    if (!actual.equalsIgnoreCase(info.sha256)) {
                        error = app.getString(R.string.update_verify_failed);
                    }
                } catch (Exception e) {
                    error = app.getString(R.string.update_download_failed, messageOf(e));
                }
            }

            final String result = error;
            main.post(() -> {
                if (result != null) {
                    // 校验失败的文件不能留，避免用户手动点到半截包
                    //noinspection ResultOfMethodCallIgnored
                    apk.delete();
                    callback.onError(result);
                } else {
                    callback.onReady(apk);
                }
            });
        }, "update-verify").start();
    }

    /**
     * 安装 APK。Android 8.0+ 要先拿到“安装未知应用”的授权；
     * 没授权就跳到系统设置，并把 APK 记在 pendingApk 里，回到 App 后自动继续。
     */
    public void install(Activity activity, File apk) {
        if (!apk.exists()) {
            Toast.makeText(activity, R.string.update_file_missing, Toast.LENGTH_LONG).show();
            return;
        }
        if (!canInstall(activity)) {
            pendingApk = apk;
            Toast.makeText(activity, R.string.update_install_permission, Toast.LENGTH_LONG).show();
            openInstallPermission(activity);
            return;
        }
        pendingApk = null;
        launchInstaller(activity, apk);
    }

    /** 从“安装未知应用”设置页回到 App 时调用；授权了就直接拉起安装器。 */
    public void resumePendingInstall(Activity activity) {
        if (pendingApk == null || !canInstall(activity)) {
            return;
        }
        File apk = pendingApk;
        pendingApk = null;
        if (apk.exists()) {
            launchInstaller(activity, apk);
        } else {
            Toast.makeText(activity, R.string.update_file_missing, Toast.LENGTH_LONG).show();
        }
    }

    private boolean canInstall(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return context.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    private void openInstallPermission(Activity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.update_no_install_setting, Toast.LENGTH_LONG).show();
        }
    }

    private void launchInstaller(Activity activity, File apk) {
        try {
            Uri uri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", apk);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.update_no_installer, Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(activity,
                    app.getString(R.string.update_install_failed, messageOf(e)),
                    Toast.LENGTH_LONG).show();
        }
    }

    private static int getInt(Cursor cursor, String column, int fallback) {
        int index = cursor.getColumnIndex(column);
        return index >= 0 ? cursor.getInt(index) : fallback;
    }

    private static long getLong(Cursor cursor, String column, long fallback) {
        int index = cursor.getColumnIndex(column);
        return index >= 0 ? cursor.getLong(index) : fallback;
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        byte[] bytes = digest.digest();
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static String messageOf(Exception e) {
        String message = e.getMessage();
        if (message == null || message.trim().isEmpty()) {
            return e.getClass().getSimpleName();
        }
        return message;
    }
}
