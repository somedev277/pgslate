package com.pgslate.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pgslate.android.ui.theme.Nv

enum class BtnKind { Primary, Secondary, Ghost, Danger }

/**
 * PgSlate Button: rectángulo de 12 dp, 48 dp de alto (44 compacto).
 * El principal lleva el degradado suave del menta, luz arriba, sombra interior abajo y brillo del acento.
 */
@Composable
fun NvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    kind: BtnKind = BtnKind.Primary,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    compact: Boolean = false,
) {
    val c = Nv.c
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val active = enabled && !loading
    val shape = R12
    val fg = when (kind) {
        BtnKind.Primary -> c.onAccent
        BtnKind.Danger -> c.danger
        else -> c.text
    }
    val base = modifier
        .height(if (compact) 44.dp else 48.dp)
        .pressScale(src)
        .alpha(if (enabled) 1f else .5f)
    val styled = when (kind) {
        BtnKind.Primary -> base
            .then(if (enabled) Modifier.shadow(if (pressed) 6.dp else 10.dp, shape, ambientColor = c.accent.copy(alpha = .45f), spotColor = c.accent.copy(alpha = if (pressed) .45f else .55f)) else Modifier)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .12f).compositeOver(c.accent), c.accent)))
            .drawWithContent {
                drawContent()
                drawLine(Color.White.copy(alpha = .45f), Offset(12.dp.toPx(), .5.dp.toPx()), Offset(size.width - 12.dp.toPx(), .5.dp.toPx()), 1.dp.toPx())
                drawLine(Color.Black.copy(alpha = .18f), Offset(12.dp.toPx(), size.height - .75.dp.toPx()), Offset(size.width - 12.dp.toPx(), size.height - .75.dp.toPx()), 1.5.dp.toPx())
            }
        BtnKind.Secondary -> base.clip(shape)
            .background(if (pressed) c.field.compositeOver(c.cardOnBg()) else c.cardOnBg())
            .border(1.dp, if (pressed) c.lineStrong else c.line, shape)
        BtnKind.Ghost -> base.clip(shape)
            .background(if (pressed) c.cardOnBg() else Color.Transparent)
            .border(1.dp, if (pressed) c.line else Color.Transparent, shape)
        BtnKind.Danger -> base.clip(shape)
            .background(c.danger.copy(alpha = if (pressed) .2f else .14f))
            .border(1.dp, c.danger.copy(alpha = .25f), shape)
    }
    Row(
        styled
            .clickable(src, null, enabled = active, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (compact) 14.dp else 18.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = fg, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            NvIcon(icon, fg, 18.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = Nv.t.button, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Botón de ícono: cuadrado de 12 dp (o redondo en la barra superior). Mínimo 44 dp. */
@Composable
fun NvIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    tint: Color? = null,
    size: Dp = 44.dp,
    filled: Boolean = false,
    enabled: Boolean = true,
) {
    val c = Nv.c
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val shape: Shape = if (round) CircleShape else R12
    val fill = when {
        pressed -> c.cardOnBg()
        filled && enabled -> c.cardOnBg()
        else -> Color.Transparent
    }
    val edge = if (pressed || filled) c.line else Color.Transparent
    Box(
        modifier
            .size(size)
            .pressScale(src)
            .clip(shape)
            .background(fill, shape)
            .border(1.dp, edge, shape)
            .clickable(src, null, enabled = enabled, role = Role.Button, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { NvIcon(icon, (tint ?: c.text).copy(alpha = if (enabled) 1f else .35f), 20.dp, contentDescription = contentDescription) }
}

/** Enlace: texto en el verde de texto, 14 sp peso 500. */
@Composable
fun NvLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color? = null) {
    Text(
        text,
        modifier.clip(R8).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 12.dp),
        style = Nv.t.small.copy(fontSize = androidx.compose.ui.unit.TextUnit(14f, androidx.compose.ui.unit.TextUnitType.Sp)),
        color = color ?: Nv.c.accentText,
    )
}
