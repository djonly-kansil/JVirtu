package com.example.engine

import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

object WebProfileIsolationManager {

    fun isMultiProfileSupported(): Boolean {
        return try {
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
        } catch (_: Throwable) {
            false
        }
    }

    fun configureWebViewForSpace(webView: WebView, webkitProfileName: String): Boolean {
        if (!isMultiProfileSupported()) return false
        return try {
            val store = ProfileStore.getInstance()
            store.getOrCreateProfile(webkitProfileName)
            WebViewCompat.setProfile(webView, webkitProfileName)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun clearProfileData(webkitProfileName: String): Boolean {
        return try {
            if (isMultiProfileSupported()) {
                val store = ProfileStore.getInstance()
                val profile: Profile = store.getProfile(webkitProfileName)
                    ?: store.getOrCreateProfile(webkitProfileName)
                profile.cookieManager.removeAllCookies(null)
                profile.cookieManager.flush()
                profile.webStorage.deleteAllData()
                profile.geolocationPermissions.clearAll()
            } else {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
                GeolocationPermissions.getInstance().clearAll()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun deleteProfile(webkitProfileName: String) {
        try {
            if (isMultiProfileSupported() && webkitProfileName != Profile.DEFAULT_PROFILE_NAME) {
                ProfileStore.getInstance().deleteProfile(webkitProfileName)
            }
        } catch (_: Throwable) {
            // Ignore cleanup failure if profile was never initialized
        }
    }
}
