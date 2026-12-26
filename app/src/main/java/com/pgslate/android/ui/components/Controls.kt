package com.pgslate.android.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pgslate.android.R
import com.pgslate.android.ui.theme.Nv

/**
 * PgSlate Field: etiqueta arriba (13 sp, 600, secundario), 50 dp de alto, radio 12, borde que pasa al
 * acento al enfocar y error debajo con ícono.
 */
@Composable
fun NvField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    hint: String? = null,
    placeholder: String = "",
    error: String? = null,
    @DrawableRes leading: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    password: Boolean = false,
    mono: Boolean = false,
    singleLine: Boolean = true,
    enabled: Boolean = true,
) {
    val c = Nv.c
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val border by animateColorAsState(
        when { error != null -> c.danger; focused -> c.accent; else -> c.line }, label = "fieldBorder",
    )
    Column(modifier) {
        if (label != null) {
            Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = Nv.t.label, color = c.text2)
                if (hint != null) {
                    Spacer(Modifier.weight(1f).widthIn(min = 12.dp))
                    Text(hint, style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val style: TextStyle = (if (mono) Nv.t.code.copy(fontSize = Nv.t.field.fontSize) else Nv.t.field).copy(color = c.text)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = singleLine,
            textStyle = style,
            cursorBrush = SolidColor(c.accent),
            interactionSource = src,
            keyboardOptions = keyboard,
            keyboardActions = actions,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            modifier = Modifier.fillMaxWidth().semantics { if (label != null) contentDescription = label },
            decorationBox = { inner ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .clip(R12)
                        .background(c.field)
                        .border(1.dp, border, R12)
                        .padding(start = if (leading != null) 12.dp else 14.dp, end = if (trailing != null) 4.dp else 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (leading != null) {
                        NvIcon(leading, c.text3, 18.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    Box(Modifier.weight(1f).padding(vertical = 13.dp)) {
                        if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = style, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        inner()
                    }
                    trailing?.invoke()
                }
            },
        )
        if (error != null) {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                NvIcon(R.drawable.lc_circle_alert, c.danger, 15.dp)
                Spacer(Modifier.width(6.dp))
                Text(error, style = Nv.t.small, color = c.danger)
            }
        }
    }
}

/**
 * Control segmentado: canal hundido y la opción elegida en relieve menta, que se desliza con resorte.
 */
@Composable
fun NvSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Nv.c
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(R12)
            .background(c.sunken)
            .border(1.dp, c.line, R12)
            .drawWithContent {
                drawContent()
                drawLine(Color.Black.copy(alpha = if (c.dark) .45f else .08f), Offset(8f, 1.dp.toPx()), Offset(size.width - 8f, 1.dp.toPx()), 2.dp.toPx())
            }
            .padding(2.dp),
    ) {
        val w = maxWidth / options.size
        val x by animateDpAsState(w * selected, springSmall(), label = "seg")
        Box(
            Modifier
                .offset(x = x)
                .width(w)
                .fillMaxHeight()
                .shadow(4.dp, R10, spotColor = c.accent.copy(alpha = .4f), ambientColor = c.accent.copy(alpha = .3f))
                .clip(R10)
                .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = .12f).compositeOver(c.accent), c.accent)))
                .drawWithContent {
                    drawContent()
                    drawLine(Color.White.copy(alpha = .45f), Offset(8.dp.toPx(), .5.dp.toPx()), Offset(size.width - 8.dp.toPx(), .5.dp.toPx()), 1.dp.toPx())
                },
        )
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { i, o ->
                val on = i == selected
                val col by animateColorAsState(if (on) c.onAccent else c.text2, label = "segText")
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(R10)
                        .clickable(role = Role.Tab) { onSelect(i) }
                        .semantics { this.selected = on },
                    contentAlignment = Alignment.Center,
                ) { Text(o, style = Nv.t.button.copy(fontSize = Nv.t.body.fontSize), color = col, maxLines = 1) }
            }
        }
    }
}

private val R10 = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)

/** Chip: píldora con borde de 1 dp; elegido se tiñe del acento. */
@Composable
fun NvChip(
    text: String,
    selected: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    onRemove: (() -> Unit)? = null,
    color: Color? = null,
    mono: Boolean = false,
) {
    val c = Nv.c
    val tint = color ?: c.accent
    val textColor = if (selected) (color ?: c.accentText) else c.text2
    Row(
        modifier
            .height(36.dp)
            .clip(Pill)
            .background(if (selected) tint.copy(alpha = .16f) else c.cardOnBg())
            .border(1.dp, if (selected) tint.copy(alpha = .5f) else c.line, Pill)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = if (icon != null) 10.dp else 14.dp, end = if (onRemove != null) 4.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            NvIcon(icon, textColor, 16.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = if (mono) Nv.t.cell else Nv.t.small.copy(fontSize = Nv.t.label.fontSize), color = textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onRemove != null) {
            Box(
                Modifier.padding(start = 2.dp).size(30.dp).clip(CircleShape).clickable(onClickLabel = "Quitar", onClick = onRemove),
                contentAlignment = Alignment.Center,
            ) { NvIcon(R.drawable.lc_x, textColor, 14.dp, contentDescription = "Quitar $text") }
        }
    }
}

/** Interruptor 50 × 30 con perilla blanca. */
@Composable
fun NvSwitch(checked: Boolean, onChange: (Boolean) -> Unit, label: String, modifier: Modifier = Modifier, detail: String? = null) {
    val c = Nv.c
    val x by animateDpAsState(if (checked) 22.dp else 2.dp, springSmall(), label = "knob")
    val track by animateColorAsState(if (checked) c.accent else c.lineStrong.compositeOver(c.field), label = "track")
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(R12)
            .clickable(role = Role.Switch) { onChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Nv.t.bodyStrong, color = c.text)
            if (detail != null) Text(detail, style = Nv.t.small, color = c.text3)
        }
        Spacer(Modifier.width(12.dp))
        Box(Modifier.width(50.dp).height(30.dp).clip(Pill).background(track)) {
            Box(
                Modifier.offset(x = x, y = 2.dp).size(26.dp)
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape).background(Color.White),
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = Nv.t.section, color = Nv.c.text, modifier = Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
fun Divider(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(Nv.c.line))
}

@Composable
fun EmptyState(@DrawableRes icon: Int, title: String, body: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        IconCircle(icon, Nv.c.accentText, 56.dp)
        Spacer(Modifier.height(16.dp))
        Text(title, style = Nv.t.section, color = Nv.c.text)
        Spacer(Modifier.height(6.dp))
        Text(body, style = Nv.t.body, color = Nv.c.text2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(20.dp)); action() }
    }
}

