package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object LauncherRoute

@Serializable
data object IsolationRoute

@Serializable
data object SpacesRoute

@Serializable
data class WebContainerRoute(
    val entryId: Long,
    val spaceId: Long,
    val spaceName: String,
    val displayName: String,
    val url: String,
    val webkitProfileName: String,
    val accentColorHex: Long
)
