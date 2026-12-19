package com.lody.virtual.helper.compat;

import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.webkit.WebView;

import com.lody.virtual.helper.utils.VLog;

import java.io.File;
import java.util.Locale;

/**
 * Isolates WebView/Chromium data directories, cookies, storage, and caches per
 * virtual user/clone and process to prevent cross-clone session leakage and
 * Android 9+ multi-process WebView data-directory crashes during OAuth flows.
 */
public final class WebViewIsolationCompat {

    private static final String TAG = "WebViewIsolation";
    private static final int MAX_SUFFIX_LENGTH = 64;
    private static final String EXTRA_CUSTOM_TABS_SESSION =
            "android.support.customtabs.extra.SESSION";

    private static volatile boolean sApplied;
    private static volatile String sActiveSuffix;

    private WebViewIsolationCompat() {
    }

    /**
     * Applies a deterministic per-clone/per-process WebView data directory suffix
     * before any WebView instance is created in the guest process.
     */
    public static synchronized String applyIsolation(ApplicationInfo appInfo,
                                                     String processName,
                                                     int userId) {
        if (sApplied) {
            return sActiveSuffix;
        }
        String packageName = (appInfo != null && !TextUtils.isEmpty(appInfo.packageName))
                ? appInfo.packageName
                : "guest";
        String suffix = buildSuffix(packageName, processName, userId);

        if (appInfo != null && !TextUtils.isEmpty(appInfo.dataDir)) {
            ensureWebViewDirs(new File(appInfo.dataDir), suffix);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                WebView.setDataDirectorySuffix(suffix);
                VLog.i(TAG, "Isolated WebView data directory suffix: " + suffix);
            } catch (IllegalStateException e) {
                VLog.w(TAG, "WebView already initialized before suffix could be set: " + suffix, e);
            } catch (Throwable e) {
                VLog.w(TAG, "Failed to set WebView data directory suffix: " + suffix, e);
            }
        } else {
            VLog.d(TAG, "API < 28; relying on redirected per-clone dataDir for WebView (" + suffix + ")");
        }

        sActiveSuffix = suffix;
        sApplied = true;
        return suffix;
    }

    public static String getActiveSuffix() {
        return sActiveSuffix;
    }

    /**
     * Builds a filesystem-safe suffix unique to (userId, packageName, secondaryProcessTail).
     */
    public static String buildSuffix(String packageName, String processName, int userId) {
        String pkgPart = sanitizeSegment(packageName);
        String procTail = "";
        if (!TextUtils.isEmpty(processName) && !processName.equals(packageName)) {
            int colon = processName.indexOf(':');
            String rawTail = (colon >= 0 && colon + 1 < processName.length())
                    ? processName.substring(colon + 1)
                    : processName;
            procTail = "_" + sanitizeSegment(rawTail);
        }
        String raw = "va_u" + Math.max(0, userId) + "_" + pkgPart + procTail;
        if (raw.length() <= MAX_SUFFIX_LENGTH) {
            return raw;
        }
        String hash = Integer.toHexString(raw.hashCode());
        int keep = MAX_SUFFIX_LENGTH - hash.length() - 1;
        return raw.substring(0, Math.max(1, keep)) + "_" + hash;
    }

    /**
     * Cleans host-incompatible Custom Tabs session extras when handing an external
     * browser OAuth ACTION_VIEW intent to the host OS browser (required by Google
     * OAuth policy instead of disallowed embedded WebViews).
     */
    public static void sanitizeExternalOAuthIntent(Intent intent) {
        if (intent == null || !isOAuthWebIntent(intent)) {
            return;
        }
        try {
            if (intent.hasExtra(EXTRA_CUSTOM_TABS_SESSION)) {
                intent.removeExtra(EXTRA_CUSTOM_TABS_SESSION);
                VLog.d(TAG, "Removed Custom Tabs session extra for external OAuth handoff");
            }
            if (intent.hasExtra(Intent.EXTRA_REFERRER_NAME)) {
                intent.removeExtra(Intent.EXTRA_REFERRER_NAME);
            }
            if (intent.hasExtra(Intent.EXTRA_REFERRER)) {
                intent.removeExtra(Intent.EXTRA_REFERRER);
            }
        } catch (Throwable e) {
            VLog.w(TAG, "Failed to sanitize OAuth intent", e);
        }
    }

    public static boolean isOAuthWebIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) {
            return false;
        }
        Uri data = intent.getData();
        if (data == null) {
            return false;
        }
        String scheme = data.getScheme();
        if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) {
            return false;
        }
        String host = data.getHost() != null ? data.getHost().toLowerCase(Locale.US) : "";
        String path = data.getPath() != null ? data.getPath().toLowerCase(Locale.US) : "";
        return host.contains("accounts.google.")
                || host.contains("oauth")
                || path.contains("/oauth")
                || path.contains("/authorize")
                || data.getQueryParameter("redirect_uri") != null
                || data.getQueryParameter("client_id") != null;
    }

    private static void ensureWebViewDirs(File dataDir, String suffix) {
        try {
            File webViewDir = new File(dataDir, "app_webview_" + suffix);
            if (!webViewDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                webViewDir.mkdirs();
            }
            File cacheDir = new File(dataDir, "cache/webview_" + suffix);
            if (!cacheDir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                cacheDir.mkdirs();
            }
        } catch (Throwable e) {
            VLog.w(TAG, "Could not pre-create WebView dirs for suffix " + suffix, e);
        }
    }

    private static String sanitizeSegment(String input) {
        if (TextUtils.isEmpty(input)) {
            return "app";
        }
        StringBuilder sb = new StringBuilder(input.length());
        boolean lastUnderscore = false;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            boolean safe = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '.'
                    || c == '-';
            if (safe) {
                sb.append(c);
                lastUnderscore = false;
            } else if (!lastUnderscore) {
                sb.append('_');
                lastUnderscore = true;
            }
        }
        String out = sb.toString();
        while (out.startsWith("_")) {
            out = out.substring(1);
        }
        while (out.endsWith("_")) {
            out = out.substring(0, out.length() - 1);
        }
        return out.isEmpty() ? "app" : out;
    }
}
