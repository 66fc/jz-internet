package com.jzteam.ledger.update;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.jzteam.ledger.R;

import java.io.File;
import java.util.Locale;

/**
 * 更新提示的 UI 层：自动检查（6 小时一次）、手动检查、下载进度、失败提示。
 * 真正的网络请求在 {@link UpdateChecker}，下载安装在 {@link UpdateManager}。
 */
public final class UpdatePrompt {

    private static final String PREFS = "update_prompt";
    /** 已经自动提示过的 versionCode；同一个版本不再重复弹。 */
    private static final String KEY_PROMPTED_VERSION = "prompted_version";

    /** 每个进程只自动检查一次，避免每次 onResume 都请求服务器。 */
    private static boolean sAutoChecked;

    private UpdatePrompt() {
    }

    /**
     * @param manual true 表示用户主动点“检查更新”，失败要提示；false 是启动时静默检查。
     */
    public static void check(Activity activity, boolean manual) {
        if (activity == null || activity.isFinishing()
                || (android.os.Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) {
            return;
        }

        if (!manual) {
            if (sAutoChecked) {
                return;
            }
            sAutoChecked = true;
        }

        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        UpdateChecker.checkAsync(new UpdateChecker.Callback() {
            @Override
            public void onResult(UpdateInfo info) {
                activity.runOnUiThread(() -> {
                    if (activity.isFinishing()
                            || (android.os.Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) {
                        return;
                    }
                    int current = UpdateChecker.currentVersionCode(activity);
                    if (info.versionCode <= current) {
                        if (manual) {
                            Toast.makeText(activity,
                                    activity.getString(R.string.update_latest,
                                            com.jzteam.ledger.BuildConfig.VERSION_NAME),
                                    Toast.LENGTH_SHORT).show();
                        }
                        return;
                    }
                    boolean force = info.force
                            || (info.minSupportedVersionCode > 0
                            && current < info.minSupportedVersionCode);

                    // 同一版只自动提示一次；手动检查不受限制，强制更新也照常弹。
                    int prompted = prefs.getInt(KEY_PROMPTED_VERSION, 0);
                    if (!shouldShow(manual, force, info.versionCode, current, prompted)) {
                        return;
                    }
                    prefs.edit().putInt(KEY_PROMPTED_VERSION, info.versionCode).apply();
                    showDialog(activity, info, force);
                });
            }

            @Override
            public void onError(String message) {
                if (!manual) {
                    return;
                }
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing()) {
                        Toast.makeText(activity,
                                activity.getString(R.string.update_check_failed, message),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    /** 是否应该展示更新弹窗：自动检查同一版只提示一次，手动/强制不受限制。 */
    static boolean shouldShow(boolean manual, boolean force, int latestVersion, int currentVersion,
                              int promptedVersion) {
        if (latestVersion <= currentVersion) {
            return false;
        }
        return manual || force || promptedVersion < latestVersion;
    }

    private static void showDialog(Activity activity, UpdateInfo info, boolean force) {        AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.update_title, info.versionName))
                .setMessage(buildMessage(activity, info, force))
                .setPositiveButton(R.string.update_now,
                        (dialog, which) -> download(activity, info));

        if (!force) {
            builder.setNegativeButton(R.string.update_later, null);
        } else {
            builder.setCancelable(false);
        }
        builder.show();
    }

    private static String buildMessage(Activity activity, UpdateInfo info, boolean force) {
        StringBuilder sb = new StringBuilder();
        if (info.changelog != null && !info.changelog.trim().isEmpty()) {
            sb.append(info.changelog.trim());
        }
        if (info.size > 0) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append(activity.getString(R.string.update_size, formatSize(info.size)));
        }
        if (force) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append(activity.getString(R.string.update_force_hint));
        }
        if (sb.length() == 0) {
            sb.append(activity.getString(R.string.update_default_message));
        }
        return sb.toString();
    }

    private static void download(Activity activity, UpdateInfo info) {
        ProgressBar bar = new ProgressBar(activity, null,
                android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);

        TextView percent = new TextView(activity);
        percent.setText(activity.getString(R.string.update_progress, 0));

        int padding = dp(activity, 20);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(padding, dp(activity, 8), padding, 0);
        box.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(percent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.update_downloading, info.versionName))
                .setView(box)
                .setCancelable(false)
                .create();
        dialog.show();

        UpdateManager.get(activity).download(info, new UpdateManager.Callback() {
            @Override
            public void onProgress(int value) {
                if (activity.isFinishing()) {
                    return;
                }
                bar.setProgress(value);
                percent.setText(activity.getString(R.string.update_progress, value));
            }

            @Override
            public void onReady(File apk) {
                if (!activity.isFinishing() && dialog.isShowing()) {
                    dialog.dismiss();
                }
                UpdateManager.get(activity).install(activity, apk);
            }

            @Override
            public void onError(String message) {
                if (!activity.isFinishing() && dialog.isShowing()) {
                    dialog.dismiss();
                }
                if (!activity.isFinishing()) {
                    new AlertDialog.Builder(activity)
                            .setTitle(R.string.update_error_title)
                            .setMessage(message)
                            .setPositiveButton(R.string.update_ok, null)
                            .show();
                }
            }
        });
    }

    private static String formatSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.CHINA, "%.1f KB", bytes / 1024f);
        }
        return String.format(Locale.CHINA, "%.2f MB", bytes / (1024f * 1024f));
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
