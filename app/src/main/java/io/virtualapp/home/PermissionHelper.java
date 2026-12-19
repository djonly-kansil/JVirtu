package io.virtualapp.home;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;
import android.support.v4.app.ActivityCompat;
import android.support.v4.content.ContextCompat;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Helper for managing runtime permissions and special file access required by cloned apps.
 */
public class PermissionHelper {

    public static List<String> getEssentialRuntimePermissions() {
        List<String> list = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            list.add("android.permission.POST_NOTIFICATIONS");
            list.add("android.permission.READ_MEDIA_IMAGES");
            list.add("android.permission.READ_MEDIA_VIDEO");
            list.add("android.permission.READ_MEDIA_AUDIO");
            list.add("android.permission.NEARBY_WIFI_DEVICES");
        } else {
            list.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            list.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (Build.VERSION.SDK_INT >= 34) {
            list.add("android.permission.READ_MEDIA_VISUAL_USER_SELECTED");
        }
        if (Build.VERSION.SDK_INT >= 29) {
            list.add("android.permission.ACCESS_MEDIA_LOCATION");
            list.add("android.permission.ACTIVITY_RECOGNITION");
        }
        list.add(Manifest.permission.CAMERA);
        list.add(Manifest.permission.RECORD_AUDIO);
        list.add(Manifest.permission.ACCESS_FINE_LOCATION);
        list.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        list.add(Manifest.permission.READ_CONTACTS);
        list.add(Manifest.permission.WRITE_CONTACTS);
        list.add(Manifest.permission.GET_ACCOUNTS);
        list.add(Manifest.permission.READ_PHONE_STATE);
        if (Build.VERSION.SDK_INT >= 26) {
            list.add("android.permission.READ_PHONE_NUMBERS");
            list.add("android.permission.ANSWER_PHONE_CALLS");
        }
        if (Build.VERSION.SDK_INT >= 31) {
            list.add("android.permission.BLUETOOTH_SCAN");
            list.add("android.permission.BLUETOOTH_CONNECT");
            list.add("android.permission.BLUETOOTH_ADVERTISE");
        }
        list.add(Manifest.permission.READ_CALENDAR);
        list.add(Manifest.permission.WRITE_CALENDAR);
        list.add(Manifest.permission.BODY_SENSORS);
        return list;
    }

    public static Set<String> filterSupportedPermissions(Collection<String> permissions) {
        Set<String> result = new LinkedHashSet<>();
        if (permissions == null) {
            return result;
        }
        for (String perm : permissions) {
            if (perm == null) {
                continue;
            }
            if (Build.VERSION.SDK_INT >= 33) {
                // On Android 13+, legacy storage permissions are replaced by READ_MEDIA_*.
                if (Manifest.permission.READ_EXTERNAL_STORAGE.equals(perm)
                        || Manifest.permission.WRITE_EXTERNAL_STORAGE.equals(perm)) {
                    continue;
                }
            } else {
                if ("android.permission.POST_NOTIFICATIONS".equals(perm)
                        || "android.permission.READ_MEDIA_IMAGES".equals(perm)
                        || "android.permission.READ_MEDIA_VIDEO".equals(perm)
                        || "android.permission.READ_MEDIA_AUDIO".equals(perm)
                        || "android.permission.NEARBY_WIFI_DEVICES".equals(perm)) {
                    continue;
                }
            }
            if (Build.VERSION.SDK_INT < 34 && "android.permission.READ_MEDIA_VISUAL_USER_SELECTED".equals(perm)) {
                continue;
            }
            if (Build.VERSION.SDK_INT < 31 && ("android.permission.BLUETOOTH_SCAN".equals(perm)
                    || "android.permission.BLUETOOTH_CONNECT".equals(perm)
                    || "android.permission.BLUETOOTH_ADVERTISE".equals(perm))) {
                continue;
            }
            if (Build.VERSION.SDK_INT < 29 && ("android.permission.ACCESS_MEDIA_LOCATION".equals(perm)
                    || "android.permission.ACTIVITY_RECOGNITION".equals(perm))) {
                continue;
            }
            if (Build.VERSION.SDK_INT < 26 && ("android.permission.READ_PHONE_NUMBERS".equals(perm)
                    || "android.permission.ANSWER_PHONE_CALLS".equals(perm))) {
                continue;
            }
            result.add(perm);
        }
        return result;
    }

    public static List<String> getMissingPermissions(Context context) {
        List<String> missing = new ArrayList<>();
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return missing;
        }
        for (String perm : getEssentialRuntimePermissions()) {
            try {
                if (ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED) {
                    missing.add(perm);
                }
            } catch (Throwable ignored) {
            }
        }
        return missing;
    }

    public static int getGrantedCount(Context context) {
        List<String> all = getEssentialRuntimePermissions();
        return all.size() - getMissingPermissions(context).size();
    }

    public static int getTotalCount() {
        return getEssentialRuntimePermissions().size();
    }

    public static boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return true;
    }

    public static boolean requestMissingPermissions(Activity activity, int requestCode) {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return false;
        }
        List<String> missing = getMissingPermissions(activity);
        if (missing.isEmpty()) {
            return false;
        }
        try {
            ActivityCompat.requestPermissions(activity, missing.toArray(new String[0]), requestCode);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void openAllFilesAccess(Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (Throwable e) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable ignored) {
                openAppSettings(activity);
            }
        }
    }

    public static void openAppSettings(Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }
}
