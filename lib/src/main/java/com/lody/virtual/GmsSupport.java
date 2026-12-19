package com.lody.virtual;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import com.lody.virtual.client.core.InstallStrategy;
import com.lody.virtual.client.core.VirtualCore;
import com.lody.virtual.os.VUserInfo;
import com.lody.virtual.os.VUserManager;
import com.lody.virtual.remote.InstallResult;

import java.io.File;
import java.util.Arrays;
import java.util.List;

/**
 * @author Lody
 */
public class GmsSupport {

    public static final List<String> GOOGLE_APP = Arrays.asList(
            "com.android.vending",
            "com.google.android.play.games",
            "com.google.android.wearable.app",
            "com.google.android.wearable.app.cn"
    );

    public static final List<String> GOOGLE_SERVICE = Arrays.asList(
            "com.google.android.gsf",
            "com.google.android.gms",
            "com.google.android.gsf.login",
            "com.google.android.backuptransport",
            "com.google.android.backup",
            "com.google.android.configupdater",
            "com.google.android.syncadapters.contacts",
            "com.google.android.feedback",
            "com.google.android.onetimeinitializer",
            "com.google.android.partnersetup",
            "com.google.android.setupwizard",
            "com.google.android.syncadapters.calendar"
    );

    public static boolean isGmsFamilyPackage(String packageName) {
        if (packageName == null) {
            return false;
        }
        return packageName.equals("com.android.vending")
                || packageName.equals("com.google.android.gms")
                || packageName.equals("com.google.android.gsf")
                || packageName.equals("com.google.android.gsf.login");
    }

    public static boolean isGoogleFrameworkInstalled() {
        return VirtualCore.get().isAppInstalled("com.google.android.gms");
    }

    public static boolean isOutsideGoogleFrameworkExist() {
        return VirtualCore.get().isOutsideInstalled("com.google.android.gms");
    }

    private static int installPackages(List<String> list, int userId) {
        VirtualCore core = VirtualCore.get();
        int installedCount = 0;
        int flags = InstallStrategy.DEPEND_SYSTEM_IF_EXIST
                | InstallStrategy.IGNORE_NEW_VERSION
                | InstallStrategy.SKIP_DEX_OPT;

        for (String packageName : list) {
            if (core.isAppInstalledAsUser(userId, packageName)) {
                installedCount++;
                continue;
            }
            if (userId != 0 && core.isAppInstalled(packageName)) {
                if (core.installPackageAsUser(userId, packageName)) {
                    installedCount++;
                }
                continue;
            }
            ApplicationInfo info = null;
            try {
                info = core.getUnHookPackageManager().getApplicationInfo(packageName, 0);
            } catch (PackageManager.NameNotFoundException e) {
                // Package not present on host device.
            }
            if (info == null || info.sourceDir == null) {
                continue;
            }
            String installPath = info.sourceDir;
            if (info.splitSourceDirs != null && info.splitSourceDirs.length > 0) {
                File parent = new File(info.sourceDir).getParentFile();
                if (parent != null && parent.isDirectory()) {
                    installPath = parent.getAbsolutePath();
                }
            }
            if (userId == 0) {
                InstallResult res = core.installPackage(installPath, flags);
                if (res != null && res.isSuccess) {
                    installedCount++;
                }
            } else {
                if (!core.isAppInstalled(packageName)) {
                    core.installPackage(installPath, flags);
                }
                if (core.installPackageAsUser(userId, packageName)) {
                    installedCount++;
                }
            }
        }
        return installedCount;
    }

    public static int installGApps(int userId) {
        int count = 0;
        count += installPackages(GOOGLE_SERVICE, userId);
        count += installPackages(GOOGLE_APP, userId);
        return count;
    }

    public static int installGAppsForAllUsers() {
        int primaryCount = installGApps(0);
        try {
            List<VUserInfo> users = VUserManager.get().getUsers(false);
            if (users != null) {
                for (VUserInfo user : users) {
                    if (user != null && user.id != 0) {
                        installGApps(user.id);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return primaryCount;
    }

    public static void uninstallGApps() {
        VirtualCore core = VirtualCore.get();
        for (String pkg : GOOGLE_SERVICE) {
            if (core.isAppInstalled(pkg)) {
                core.uninstallPackage(pkg);
            }
        }
        for (String pkg : GOOGLE_APP) {
            if (core.isAppInstalled(pkg)) {
                core.uninstallPackage(pkg);
            }
        }
    }

    public static void installGoogleService(int userId) {
        installPackages(GOOGLE_SERVICE, userId);
    }

    public static void installGoogleApp(int userId) {
        installPackages(GOOGLE_APP, userId);
    }
}