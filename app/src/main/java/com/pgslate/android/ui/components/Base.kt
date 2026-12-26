package com.pgslate.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pgslate.android.ui.theme.Nv
import com.pgslate.android.ui.theme.NvColors
import java.text.NumberFormat
import java.util.Locale

val R12 = RoundedCornerShape(12.dp)
val R14 = RoundedCornerShape(14.dp)
val R20 = RoundedCornerShape(20.dp)
val R8 = RoundedCornerShape(8.dp)
val Pill = RoundedCornerShape(50)

/** Curva normal de la guía: cubic-bezier(.2, .8, .2, 1). */
val NvEase = androidx.compose.animation.core.CubicBezierEasing(.2f, .8f, .2f, 1f)
fun <T> springSmall() = spring<T>(dampingRatio = 0.62f, stiffness = 700f)
fun <T> springLarge() = spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)

private val mx = Locale("es", "MX")
fun Long.miles(): String = NumberFormat.getIntegerInstance(mx).format(this)
fun Int.miles(): String = toLong().miles()

fun Long.bytes(): String = when {
    this < 1024 -> "$this B"
    this < 1024 * 1024 -> "${this / 1024} kB"
    this < 1024L * 1024 * 1024 -> String.format(mx, "%.1f MB", this / 1048576.0)
    else -> String.format(mx, "%.2f GB", this / 1073741824.0)
}

/** Relleno de tarjeta resuelto sobre el fondo (oscuro: blanco al 5.5 %). */
fun NvColors.cardOnBg(): Color = card.compositeOver(bg)

/**
 * PgSlate Card: radio 20, borde de 1 dp con luz fina arriba y sombra amplia y suave.
 */
fun Modifier.nvCard(c: NvColors, shape: Shape = R20, elevated: Boolean = true): Modifier {
    val top = if (c.dark) Color.White.copy(alpha = .13f) else Color.Black.copy(alpha = .05f)
    return this
        .then(if (elevated) Modifier.shadow(if (c.dark) 18.dp else 10.dp, shape, ambientColor = Color.Black.copy(alpha = if (c.dark) .55f else .10f), spotColor = Color.Black.copy(alpha = if (c.dark) .55f else .14f)) else Modifier)
        .clip(shape)
        .background(c.cardOnBg())
        .border(1.dp, Brush.verticalGradient(0f to top, 0.12f to c.line, 1f to c.line), shape)
}

/** Recuadro hundido dentro de una tarjeta: relleno de campo, radio 14. */
fun Modifier.nvSunken(c: NvColors, shape: Shape = R14): Modifier =
    this.clip(shape).background(c.field).border(1.dp, c.line, shape)

/** Vidrio para lo que flota (barras, hojas, avisos). */
fun Modifier.nvGlass(c: NvColors, shape: Shape): Modifier {
    val top = if (c.dark) Color.White.copy(alpha = .10f) else Color.White
    return this
        .shadow(if (c.dark) 22.dp else 14.dp, shape, ambientColor = Color.Black.copy(alpha = .5f), spotColor = Color.Black.copy(alpha = if (c.dark) .5f else .18f))
        .clip(shape)
        .background(c.glass)
        .border(1.dp, Brush.verticalGradient(0f to top, 0.2f to c.lineStrong, 1f to c.lineStrong), shape)
}

@Composable
fun NvCard(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.nvCard(Nv.c).padding(padding), content = content)
}

/** Se encoge al tocar, con resorte (scale .965). */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource): Modifier {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) .965f else 1f, springSmall(), label = "press")
    return this.scale(s)
}

@Composable
fun NvIcon(@DrawableRes id: Int, tint: Color, size: Dp = 20.dp, modifier: Modifier = Modifier, contentDescription: String? = null) {
    Icon(painterResource(id), contentDescription, modifier.size(size), tint = tint)
}

/** Ícono dentro de un círculo teñido al 15 % del color (listas y categorías). */
@Composable
fun IconCircle(@DrawableRes id: Int, color: Color, size: Dp = 42.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(color.copy(alpha = .15f)),
        contentAlignment = Alignment.Center,
    ) { NvIcon(id, color, size / 2) }
}

/** Barra de acento de 2.5 dp a la izquierda de lo elegido, con 3 dp de margen arriba y abajo. */
fun Modifier.selectedBar(on: Boolean, c: NvColors): Modifier = if (!on) this else this
    .background(c.selected)
    .drawWithContent {
        drawContent()
        val w = 2.5.dp.toPx(); val m = 3.dp.toPx()
        drawRoundRect(c.accent, topLeft = Offset(0f, m), size = androidx.compose.ui.geometry.Size(w, size.height - 2 * m),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w, w))
    }

@Composable
fun ctx() = LocalContext.current
