package com.pgslate.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.pgslate.android.R

/** PgSlate Design Tokens (guía de estilo, sección 3). */
@Immutable
data class NvColors(
    val dark: Boolean,
    val bg: Color,
    val cardSolid: Color,
    val card: Color,
    val field: Color,
    val line: Color,
    val lineStrong: Color,
    val text: Color,
    val text2: Color,
    val text3: Color,
    val accent: Color,
    val accentSoft: Color,
    val accentText: Color,
    val onAccent: Color,
    val danger: Color,
    val warn: Color,
    val info: Color,
    val transfer: Color,
    val ok: Color,
    val selected: Color,
    val glass: Color,
    val sunken: Color,
)

private val Mint = Color(0xFF00C48C)

val DarkNv = NvColors(
    dark = true,
    bg = Color(0xFF111214),
    cardSolid = Color(0xFF1E1F21),
    card = Color.White.copy(alpha = .055f),
    field = Color.White.copy(alpha = .07f),
    line = Color.White.copy(alpha = .08f),
    lineStrong = Color.White.copy(alpha = .14f),
    text = Color(0xFFF3F4F5),
    text2 = Color(0xFFF3F4F5).copy(alpha = .70f),
    text3 = Color(0xFFF3F4F5).copy(alpha = .62f),
    accent = Mint,
    accentSoft = Mint.copy(alpha = .16f),
    accentText = Color(0xFF3FD3A4),
    onAccent = Color(0xFF04261B),
    danger = Color(0xFFF0686B),
    warn = Color(0xFFEDB458),
    info = Color(0xFF94A9F5),
    transfer = Color(0xFF6CBDE8),
    ok = Color(0xFF46CF9C),
    selected = Color.White.copy(alpha = .07f),
    glass = Color(0xFF1E1F21).copy(alpha = .96f),
    sunken = Color(0xFF0C0D0E),
)

private val Ink = Color(0xFF101828)

val LightNv = NvColors(
    dark = false,
    bg = Color(0xFFEEF0F3),
    cardSolid = Color.White,
    card = Color.White,
    field = Ink.copy(alpha = .045f),
    line = Ink.copy(alpha = .075f),
    lineStrong = Ink.copy(alpha = .14f),
    text = Color(0xFF14161A),
    text2 = Color(0xFF14161A).copy(alpha = .66f),
    text3 = Color(0xFF14161A).copy(alpha = .56f),
    accent = Color(0xFF00B884),
    accentSoft = Color(0xFF00B884).copy(alpha = .14f),
    accentText = Color(0xFF00704F),
    onAccent = Color(0xFF04261B),
    danger = Color(0xFFC4242A),
    warn = Color(0xFF8A5600),
    info = Color(0xFF3D56C9),
    transfer = Color(0xFF0A6FA8),
    ok = Color(0xFF0A6E46),
    selected = Color.Black.copy(alpha = .05f),
    glass = Color.White.copy(alpha = .96f),
    sunken = Color(0xFFE3E6EA),
)

@OptIn(ExperimentalTextApi::class)
private fun schibsted(w: Int) = Font(
    R.font.schibsted_grotesk, FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w)),
)

@OptIn(ExperimentalTextApi::class)
private fun mono(w: Int) = Font(
    R.font.jetbrains_mono, FontWeight(w),
    variationSettings = FontVariation.Settings(FontVariation.weight(w)),
)

val Schibsted = FontFamily(schibsted(400), schibsted(500), schibsted(600), schibsted(700))
val Mono = FontFamily(mono(400), mono(500), mono(600))

/** Escala tipográfica (sección 4): base 15 sp, campos 16 sp, título de sección 17 sp, página 28 sp. */
@Immutable
data class NvType(
    val page: TextStyle,
    val section: TextStyle,
    val title: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val field: TextStyle,
    val label: TextStyle,
    val small: TextStyle,
    val tab: TextStyle,
    val button: TextStyle,
    val code: TextStyle,
    val cell: TextStyle,
)

val NvTypography = NvType(
    page = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W600, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.02).em),
    section = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W600, fontSize = 17.sp, lineHeight = 22.sp),
    title = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W600, fontSize = 15.sp, lineHeight = 20.sp),
    body = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W400, fontSize = 15.sp, lineHeight = 20.sp),
    bodyStrong = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W500, fontSize = 15.sp, lineHeight = 20.sp),
    field = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W400, fontSize = 16.sp, lineHeight = 22.sp),
    label = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W600, fontSize = 13.sp, lineHeight = 17.sp),
    small = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W500, fontSize = 12.5.sp, lineHeight = 16.sp),
    tab = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W600, fontSize = 11.sp, lineHeight = 14.sp),
    button = TextStyle(fontFamily = Schibsted, fontWeight = FontWeight.W600, fontSize = 15.sp, lineHeight = 20.sp),
    code = TextStyle(fontFamily = Mono, fontWeight = FontWeight.W400, fontSize = 14.sp, lineHeight = 21.sp),
    cell = TextStyle(fontFamily = Mono, fontWeight = FontWeight.W400, fontSize = 13.sp, lineHeight = 18.sp),
)

val LocalNv = staticCompositionLocalOf { DarkNv }
val LocalNvType = staticCompositionLocalOf { NvTypography }

object Nv {
    val c: NvColors @Composable get() = LocalNv.current
    val t: NvType @Composable get() = LocalNvType.current
}

enum class ThemeMode { Dark, Light, System }

@Composable
fun PgSlateTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
        ThemeMode.System -> isSystemInDarkTheme()
    }
    val c = if (dark) DarkNv else LightNv
    val surface = c.cardSolid
    val scheme = if (dark) darkColorScheme(
        primary = c.accent, onPrimary = c.onAccent, background = c.bg, onBackground = c.text,
        surface = surface, onSurface = c.text, surfaceVariant = c.field.compositeOver(surface),
        onSurfaceVariant = c.text2, outline = c.lineStrong, error = c.danger,
        surfaceContainer = surface, surfaceContainerHigh = surface, surfaceContainerHighest = surface,
    ) else lightColorScheme(
        primary = c.accent, onPrimary = c.onAccent, background = c.bg, onBackground = c.text,
        surface = surface, onSurface = c.text, surfaceVariant = c.field.compositeOver(surface),
        onSurfaceVariant = c.text2, outline = c.lineStrong, error = c.danger,
        surfaceContainer = surface, surfaceContainerHigh = surface, surfaceContainerHighest = surface,
    )
    // Selección de texto: fondo menta y texto oscuro (sección 3).
    val selection = TextSelectionColors(handleColor = c.accent, backgroundColor = c.accent.copy(alpha = .38f))
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalNv provides c,
            LocalNvType provides NvTypography,
            LocalTextSelectionColors provides selection,
            content = content,
        )
    }
}
