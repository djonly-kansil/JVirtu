package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object LauncherRoute

@Serializable
data object StorageRoute

@Serializable
data class WebContainerRoute(
    val cloneId: Long,
    val virtualSlot: Int,
    val packageKey: String,
    val displayName: String,
    val url: String,
    val webkitProfileName: String
)
