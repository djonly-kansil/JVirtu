package com.example.runtime

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.loader.ResourcesLoader
import android.content.res.loader.ResourcesProvider
import android.os.ParcelFileDescriptor
import android.util.DisplayMetrics
import java.io.File

data class LoadedGuestResources(
  val resources: Resources,
  val methodUsed: String,
  val theme: Resources.Theme,
)

class GuestResourceLoader(private val hostContext: Context) {

  fun loadGuestResources(
    guestAppInfo: ApplicationInfo,
    apkFiles: List<File>,
  ): LoadedGuestResources {
    // Primary path: Public SDK PackageManager.getResourcesForApplication(ApplicationInfo)
    val pmResources = runCatching {
      val res = hostContext.packageManager.getResourcesForApplication(guestAppInfo)
      // Synchronize configuration & display metrics with Host context
      @Suppress("DEPRECATION")
      res.updateConfiguration(
        Configuration(hostContext.resources.configuration),
        DisplayMetrics().apply { setTo(hostContext.resources.displayMetrics) },
      )
      res
    }

    if (pmResources.isSuccess) {
      val res = pmResources.getOrThrow()
      val theme = res.newTheme().apply {
        val themeResId = guestAppInfo.theme
        if (themeResId != 0) {
          applyStyle(themeResId, true)
        } else {
          applyStyle(android.R.style.Theme_Material_NoActionBar, true)
        }
      }
      return LoadedGuestResources(
        resources = res,
        methodUsed = "PublicSDK:PackageManager.getResourcesForApplication",
        theme = theme,
      )
    }

    // Secondary path: Public SDK Android 11+ ResourcesLoader + ResourcesProvider.loadFromApk
    val loader = ResourcesLoader()
    val openedDescriptors = mutableListOf<ParcelFileDescriptor>()
    try {
      for (apk in apkFiles) {
        if (apk.exists()) {
          val pfd = ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY)
          openedDescriptors += pfd
          loader.addProvider(ResourcesProvider.loadFromApk(pfd))
        }
      }
      val fallbackResources = Resources(
        hostContext.assets,
        hostContext.resources.displayMetrics,
        hostContext.resources.configuration,
      )
      fallbackResources.addLoaders(loader)
      val theme = fallbackResources.newTheme().apply {
        applyStyle(android.R.style.Theme_Material_NoActionBar, true)
      }
      return LoadedGuestResources(
        resources = fallbackResources,
        methodUsed = "PublicSDK:ResourcesLoader+ResourcesProvider",
        theme = theme,
      )
    } finally {
      openedDescriptors.forEach { runCatching { it.close() } }
    }
  }
}
