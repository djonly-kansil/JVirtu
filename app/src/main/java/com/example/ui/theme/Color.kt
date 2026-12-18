package com.example.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// Obsidian Dark Palette
val ObsidianBackground = Color(0xFF0A0E17)
val ObsidianSurface = Color(0xFF121826)
val ObsidianSurfaceVariant = Color(0xFF192234)
val ObsidianSurfaceElevated = Color(0xFF202B40)
val ObsidianOutline = Color(0xFF2B3852)

val ElectricCyan = Color(0xFF22D3EE)
val OnElectricCyan = Color(0xFF002026)
val CyanContainer = Color(0xFF083344)
val OnCyanContainer = Color(0xFFA5F3FC)

val CobaltBlue = Color(0xFF3B82F6)
val OnCobaltBlue = Color(0xFFFFFFFF)
val CobaltContainer = Color(0xFF172554)
val OnCobaltContainer = Color(0xFFBFDBFE)

val EmeraldAccent = Color(0xFF10B981)
val EmeraldContainer = Color(0xFF064E3B)
val OnEmeraldContainer = Color(0xFFA7F3D0)

val AmberWarning = Color(0xFFF59E0B)
val AmberContainer = Color(0xFF451A03)
val OnAmberContainer = Color(0xFFFDE68A)

val ErrorRed = Color(0xFFF87171)
val ErrorContainerDark = Color(0xFF450A0A)
val OnErrorContainerDark = Color(0xFFFECACA)

val TextPrimaryDark = Color(0xFFF1F5F9)
val TextSecondaryDark = Color(0xFF94A3B8)

// Cool Slate Light Palette
val SlateBackground = Color(0xFFF4F7FB)
val SlateSurface = Color(0xFFFFFFFF)
val SlateSurfaceVariant = Color(0xFFE8EFF7)
val SlateOutline = Color(0xFFCBD5E1)

val CyanPrimaryLight = Color(0xFF0284C7)
val CyanContainerLight = Color(0xFFE0F2FE)
val OnCyanContainerLight = Color(0xFF0C4A6E)

val CobaltLight = Color(0xFF2563EB)
val CobaltContainerLight = Color(0xFFDBEAFE)
val OnCobaltContainerLight = Color(0xFF1E3A8A)

val EmeraldLight = Color(0xFF059669)
val EmeraldContainerLight = Color(0xFFD1FAE5)
val OnEmeraldContainerLight = Color(0xFF064E3B)

val AmberLight = Color(0xFFD97706)
val AmberContainerLight = Color(0xFFFEF3C7)
val OnAmberContainerLight = Color(0xFF78350F)

val TextPrimaryLight = Color(0xFF0F172A)
val TextSecondaryLight = Color(0xFF475569)

@Immutable
data class JVirtuStatusColors(
    val verified: Color,
    val verifiedContainer: Color,
    val onVerifiedContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val elevatedCard: Color,
    val hairlineBorder: Color,
)

val DarkStatusColors = JVirtuStatusColors(
    verified = EmeraldAccent,
    verifiedContainer = EmeraldContainer,
    onVerifiedContainer = OnEmeraldContainer,
    warning = AmberWarning,
    warningContainer = AmberContainer,
    onWarningContainer = OnAmberContainer,
    elevatedCard = ObsidianSurfaceElevated,
    hairlineBorder = ObsidianOutline,
)

val LightStatusColors = JVirtuStatusColors(
    verified = EmeraldLight,
    verifiedContainer = EmeraldContainerLight,
    onVerifiedContainer = OnEmeraldContainerLight,
    warning = AmberLight,
    warningContainer = AmberContainerLight,
    onWarningContainer = OnAmberContainerLight,
    elevatedCard = SlateSurface,
    hairlineBorder = SlateOutline,
)

val LocalJVirtuStatusColors = staticCompositionLocalOf { DarkStatusColors }
