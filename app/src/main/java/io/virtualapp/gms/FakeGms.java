package io.virtualapp.gms;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Context;
import android.support.v7.app.AlertDialog;
import android.text.TextUtils;
import android.util.Log;

import com.lody.virtual.GmsSupport;
import com.lody.virtual.client.core.VirtualCore;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.virtualapp.R;
import io.virtualapp.abs.ui.VUiKit;
import io.virtualapp.utils.DialogUtil;

/**
 * Links Google Play Services (GMS), Google Services Framework (GSF), and Play Store (Vending)
 * directly from the host device into VirtualApp instead of downloading from defunct external URLs.
 */
public class FakeGms {

    private static final String TAG = "FakeGms";

    private static final String GMS_PKG = "com.google.android.gms";
    private static final String GSF_PKG = "com.google.android.gsf";
    private static final String STORE_PKG = "com.android.vending";

    private static final ExecutorService executorService = Executors.newSingleThreadExecutor();

    public static void uninstallGms(Activity activity) {
        if (activity == null) {
            return;
        }

        AlertDialog confirmDialog = new AlertDialog.Builder(activity, R.style.Theme_AppCompat_DayNight_Dialog_Alert)
                .setTitle(R.string.uninstall_gms_title)
                .setMessage(R.string.uninstall_gms_content)
                .setPositiveButton(R.string.uninstall_gms_ok, (dialog1, which1) -> {
                    ProgressDialog dialog = new ProgressDialog(activity);
                    dialog.setCancelable(false);
                    dialog.setMessage(activity.getString(R.string.prompt_wait));
                    dialog.show();
                    VUiKit.defer().when(GmsSupport::uninstallGApps).then(v -> {
                        try {
                            dialog.dismiss();
                        } catch (Throwable ignored) {
                        }
                        AlertDialog doneDialog = new AlertDialog.Builder(activity, R.style.Theme_AppCompat_DayNight_Dialog_Alert)
                                .setTitle(R.string.uninstall_gms_title)
                                .setMessage(R.string.uninstall_gms_success)
                                .setPositiveButton(android.R.string.ok, null)
                                .create();
                        DialogUtil.showDialog(doneDialog);
                    }).fail(v -> {
                        try {
                            dialog.dismiss();
                        } catch (Throwable ignored) {
                        }
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        DialogUtil.showDialog(confirmDialog);
    }

    public static boolean isAlreadyInstalled(Context context) {
        if (context == null) {
            return false;
        }
        return VirtualCore.get().isAppInstalled(GMS_PKG)
                || VirtualCore.get().isAppInstalled(GSF_PKG)
                || VirtualCore.get().isAppInstalled(STORE_PKG);
    }

    public static void installGms(Activity activity) {
        if (activity == null) {
            return;
        }

        if (!GmsSupport.isOutsideGoogleFrameworkExist()
                && !VirtualCore.get().isOutsideInstalled(GSF_PKG)
                && !VirtualCore.get().isOutsideInstalled(STORE_PKG)) {
            AlertDialog noGmsDialog = new AlertDialog.Builder(activity, R.style.Theme_AppCompat_DayNight_Dialog_Alert)
                    .setTitle(R.string.install_gms_fail_title)
                    .setMessage(R.string.install_gms_not_on_device)
                    .setPositiveButton(android.R.string.ok, null)
                    .create();
            DialogUtil.showDialog(noGmsDialog);
            return;
        }

        AlertDialog alertDialog = new AlertDialog.Builder(activity, R.style.Theme_AppCompat_DayNight_Dialog_Alert)
                .setTitle(R.string.install_gms_title)
                .setMessage(R.string.install_gms_content)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    ProgressDialog progressDialog = new ProgressDialog(activity);
                    progressDialog.setCancelable(false);
                    progressDialog.setMessage(activity.getString(R.string.install_gms_progress));
                    progressDialog.show();

                    executorService.submit(() -> {
                        int count = 0;
                        String error = null;
                        try {
                            updateMessage(activity, progressDialog, activity.getString(R.string.install_gms_progress));
                            count = GmsSupport.installGAppsForAllUsers();
                            Log.i(TAG, "Linked Google packages from host device: " + count);
                        } catch (Throwable e) {
                            error = e.getMessage();
                            Log.e(TAG, "Failed to link Google services from device", e);
                        }
                        try {
                            progressDialog.dismiss();
                        } catch (Throwable ignored) {
                        }

                        final int finalCount = count;
                        final String finalError = error;
                        activity.runOnUiThread(() -> {
                            if (finalError == null && finalCount > 0) {
                                AlertDialog okDialog = new AlertDialog.Builder(activity, R.style.Theme_AppCompat_DayNight_Dialog_Alert)
                                        .setTitle(R.string.install_gms_title)
                                        .setMessage(activity.getString(R.string.install_gms_success_count, finalCount))
                                        .setPositiveButton(android.R.string.ok, null)
                                        .create();
                                DialogUtil.showDialog(okDialog);
                            } else {
                                AlertDialog failDialog = new AlertDialog.Builder(activity, R.style.Theme_AppCompat_DayNight_Dialog_Alert)
                                        .setTitle(R.string.install_gms_fail_title)
                                        .setMessage(finalError != null
                                                ? activity.getString(R.string.install_fail, finalError)
                                                : activity.getString(R.string.install_gms_fail_content))
                                        .setPositiveButton(android.R.string.ok, null)
                                        .create();
                                DialogUtil.showDialog(failDialog);
                            }
                        });
                    });
                })
                .setNegativeButton(android.R.string.cancel, null)
                .create();

        DialogUtil.showDialog(alertDialog);
    }

    private static void updateMessage(Activity activity, ProgressDialog dialog, String msg) {
        if (activity == null || dialog == null || TextUtils.isEmpty(msg)) {
            return;
        }
        activity.runOnUiThread(() -> {
            try {
                dialog.setMessage(msg);
            } catch (Throwable ignored) {
            }
        });
    }
}
