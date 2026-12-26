package com.pgslate.android.ui.components

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pgslate.android.R
import com.pgslate.android.ui.theme.Nv
import kotlinx.coroutines.delay

/** Barra superior: atrás redondo, título de sección y acciones. */
@Composable
fun TopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = Nv.c
    Row(
        Modifier
            .fillMaxWidth()
            .background(c.bg)
            .windowInsetsPadding(WindowInsets.statusBars)
            .height(64.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) NvIconButton(R.drawable.lc_arrow_left, "Atrás", onBack, round = true)
        else Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Text(title, style = Nv.t.section, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

data class TabItem(val label: String, @DrawableRes val icon: Int)

/** Barra de pestañas de vidrio; lo actual lleva acento suave de fondo y el ícono en verde de texto. */
@Composable
fun TabBar(items: List<TabItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Nv.c
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.widthIn(max = 528.dp).fillMaxWidth().nvGlass(c, R20).padding(6.dp)) {
            val gap = 4.dp
            val n = items.size.coerceAtLeast(1)
            val itemW = (maxWidth - gap * (n - 1)) / n
            LiquidIndicator(selected, n, itemW, gap, vertical = false, c = c)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                items.forEachIndexed { i, it ->
                    TabCell(it, i == selected, Modifier.weight(1f).height(56.dp)) { onSelect(i) }
                }
            }
        }
    }
}

/** Celda de pestaña: el color sigue al indicador con una transición corta; al presionar se hunde un poco. */
@Composable
private fun TabCell(item: TabItem, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Nv.c
    val tint by androidx.compose.animation.animateColorAsState(if (on) c.accentText else c.text2, androidx.compose.animation.core.tween(220), label = "tabTint")
    val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Column(
        modifier
            .pressScale(src)
            .clip(R14)
            .clickable(src, null, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = on },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NvIcon(item.icon, tint, 22.dp)
        Spacer(Modifier.height(3.dp))
        Text(item.label, style = Nv.t.tab, color = tint)
    }
}

/**
 * Indicador líquido: sus dos bordes viajan con resortes distintos (el de adelante rápido, el de atrás
 * más lento), así que la burbuja se estira al moverse y se recoge al llegar.
 */
@Composable
private fun LiquidIndicator(selected: Int, n: Int, item: Dp, gap: Dp, vertical: Boolean, c: com.pgslate.android.ui.theme.NvColors) {
    val step = item + gap
    var prev by remember { mutableStateOf(selected) }
    val forward = selected >= prev
    androidx.compose.runtime.SideEffect { prev = selected }
    val fast = androidx.compose.animation.core.spring<Dp>(dampingRatio = 0.78f, stiffness = 700f)
    val slow = androidx.compose.animation.core.spring<Dp>(dampingRatio = 0.86f, stiffness = 260f)
    val start by androidx.compose.animation.core.animateDpAsState(step * selected, if (forward) slow else fast, label = "liqStart")
    val end by androidx.compose.animation.core.animateDpAsState(step * selected + item, if (forward) fast else slow, label = "liqEnd")
    val hi = if (c.dark) Color.White.copy(alpha = .14f) else Color.White.copy(alpha = .9f)
    val shape = R14
    val mod = if (vertical) Modifier.width(60.dp).offset(y = start).height((end - start).coerceAtLeast(0.dp)) else Modifier.height(56.dp).offset(x = start).width((end - start).coerceAtLeast(0.dp))
    Box(
        mod.clip(shape)
            .background(Brush.verticalGradient(0f to c.accentSoft.copy(alpha = c.accentSoft.alpha * 1.25f), 1f to c.accentSoft))
            .border(1.dp, Brush.verticalGradient(0f to hi, .45f to c.accent.copy(alpha = .18f), 1f to c.accent.copy(alpha = .10f)), shape),
    )
}

/** Arrastre que revela el encabezado plegado; lo aplica la fila de encabezados de la cuadrícula. */
val LocalHeaderReveal = androidx.compose.runtime.staticCompositionLocalOf<Modifier> { Modifier }

/**
 * Encabezado que se esconde al desplazar hacia abajo. No vuelve con cualquier desplazamiento hacia
 * arriba: solo al jalar desde el inicio de la lista o al arrastrar hacia abajo la fila de encabezados.
 */
@Composable
fun CollapsingHeader(enabled: Boolean, header: @Composable () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val headerH = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // Estado síncrono: se aplica en el mismo cuadro del gesto (sin corrutinas por evento).
    val offset = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var settle by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun move(dy: Float): Float {
        val h = headerH.intValue.toFloat()
        if (h == 0f) return 0f
        settle?.cancel()
        val old = offset.floatValue
        val new = (old + dy).coerceIn(-h, 0f)
        offset.floatValue = new
        return new - old
    }
    fun settleTo(open: Boolean) {
        val h = headerH.intValue.toFloat()
        settle?.cancel()
        settle = scope.launch {
            androidx.compose.animation.core.animate(offset.floatValue, if (open) 0f else -h,
                animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 520f)) { v, _ -> offset.floatValue = v }
        }
    }
    val conn = remember(enabled) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                // Hacia abajo en la lista: primero se esconde el encabezado.
                if (!enabled || available.y >= 0f) return androidx.compose.ui.geometry.Offset.Zero
                return androidx.compose.ui.geometry.Offset(0f, move(available.y))
            }
            override fun onPostScroll(consumed: androidx.compose.ui.geometry.Offset, available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
                // Solo lo que sobra al llegar al inicio (jalar o lanzar hacia abajo) lo vuelve a mostrar.
                if (!enabled || available.y <= 0f) return androidx.compose.ui.geometry.Offset.Zero
                return androidx.compose.ui.geometry.Offset(0f, move(available.y))
            }
            override suspend fun onPostFling(consumed: androidx.compose.ui.unit.Velocity, available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
                val h = headerH.intValue.toFloat()
                val o = offset.floatValue
                if (enabled && h > 0f && o < 0f && o > -h) settleTo(open = o > -h / 2)
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    val drag = androidx.compose.foundation.gestures.rememberDraggableState { dy -> move(dy) }
    val reveal = if (enabled) Modifier.draggable(drag, androidx.compose.foundation.gestures.Orientation.Vertical,
        onDragStopped = { v -> val h = headerH.intValue.toFloat(); settleTo(open = v > 0f || (v == 0f && offset.floatValue > -h / 2)) }) else Modifier
    LaunchedEffect(enabled) { if (!enabled) offset.floatValue = 0f }
    androidx.compose.ui.layout.Layout(
        content = {
            Box { header() }
            Box(Modifier.nestedScroll(conn)) {
                androidx.compose.runtime.CompositionLocalProvider(LocalHeaderReveal provides reveal) { content() }
            }
        },
        modifier = modifier.clipToBounds(),
    ) { ms, cons ->
        val loose = cons.copy(minHeight = 0)
        val h = ms[0].measure(loose)
        headerH.intValue = h.height
        val off = offset.floatValue.toInt().coerceIn(-h.height, 0)
        val visible = h.height + off
        val body = ms[1].measure(cons.copy(minHeight = 0, maxHeight = (cons.maxHeight - visible).coerceAtLeast(0)))
        layout(cons.maxWidth, cons.maxHeight) {
            body.place(0, visible)
            h.place(0, off)
        }
    }
}

enum class Tone { Ok, Error, Info, Warn }

data class ToastMsg(
    val text: String, val tone: Tone = Tone.Ok, val action: String? = null, val onAction: (() -> Unit)? = null,
    /** Aviso de algo en curso: lleva indicador de carga, no se va solo y su X lo cancela. */
    val onCancel: (() -> Unit)? = null,
    val id: Long = System.nanoTime(),
)

@Stable
class ToastState {
    var current by mutableStateOf<ToastMsg?>(null)
        private set

    fun show(text: String, tone: Tone = Tone.Ok, action: String? = null, onAction: (() -> Unit)? = null) {
        current = ToastMsg(text, tone, action, onAction)
    }

    /** Aviso que se queda mientras dura algo (por ejemplo, conectando). Devuelve su id para quitarlo después. */
    fun progress(text: String, onCancel: () -> Unit): Long {
        val m = ToastMsg(text, Tone.Info, onCancel = onCancel)
        current = m
        return m.id
    }

    fun dismiss() { current = null }

    /** Quita el aviso solo si sigue siendo ese (no borra uno más nuevo). */
    fun dismiss(id: Long) { if (current?.id == id) current = null }
}

/** Aviso: píldora de vidrio arriba al centro, 48 dp, solo texto; se va solo a los 3.5 s. */
@Composable
fun ToastHost(state: ToastState) {
    val c = Nv.c
    val msg = state.current
    LaunchedEffect(msg?.id) {
        if (msg != null && msg.onCancel == null) { delay(if (msg.action != null) 5000 else 3500); state.dismiss(msg.id) }
    }
    var last by androidx.compose.runtime.remember { mutableStateOf<ToastMsg?>(null) }
    if (msg != null) last = msg
    Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = 8.dp), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = msg != null,
            enter = slideInVertically(springSmall()) { -it * 2 } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(260, easing = NvEase)) { -it * 2 } + fadeOut(tween(200)),
        ) {
            val m = last ?: return@AnimatedVisibility
            var dragX by remember(m.id) { mutableFloatStateOf(0f) }
            var dragY by remember(m.id) { mutableFloatStateOf(0f) }
            val toastAlpha = (1f - maxOf(-dragY / 110f, abs(dragX) / 180f)).coerceIn(0.25f, 1f)
            Row(
                Modifier
                    .offset { IntOffset(dragX.roundToInt(), dragY.roundToInt()) }
                    .alpha(toastAlpha)
                    .padding(horizontal = 16.dp)
                    .height(48.dp)
                    .widthIn(max = 480.dp)
                    .nvGlass(c, Pill)
                    .pointerInput(m.id) {
                        detectDragGestures(
                            onDragEnd = {
                                if (-dragY > 36f || abs(dragX) > 80f) {
                                    state.dismiss(m.id)
                                } else {
                                    dragX = 0f
                                    dragY = 0f
                                }
                            },
                            onDragCancel = {
                                dragX = 0f
                                dragY = 0f
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            dragX += dragAmount.x
                            dragY = (dragY + dragAmount.y).coerceAtMost(16f)
                            if (-dragY > 85f || abs(dragX) > 150f) {
                                state.dismiss(m.id)
                            }
                        }
                    }
                    .let { mod ->
                        if (m.action == null && m.onCancel == null) {
                            mod.clickable { state.dismiss(m.id) }
                        } else {
                            mod
                        }
                    }
                    .padding(start = if (m.onCancel != null) 16.dp else 20.dp, end = if (m.action != null || m.onCancel != null) 6.dp else 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (m.onCancel != null) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = c.accent, strokeWidth = 2.dp, trackColor = c.line)
                    Spacer(Modifier.width(12.dp))
                }
                Text(m.text, style = Nv.t.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (m.action != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        m.action, style = Nv.t.button, color = c.accentText,
                        modifier = Modifier.clip(Pill).clickable { m.onAction?.invoke(); state.dismiss() }.padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
                if (m.onCancel != null) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape)
                            .clickable(onClickLabel = "Cancelar") { m.onCancel.invoke() },
                        contentAlignment = Alignment.Center,
                    ) { NvIcon(R.drawable.lc_x, c.text2, 18.dp, contentDescription = "Cancelar") }
                }
            }
        }
    }
}

@Composable
fun Spinner(modifier: Modifier = Modifier) {
    androidx.compose.material3.CircularProgressIndicator(modifier.size(22.dp), color = Nv.c.accent, strokeWidth = 2.5.dp, trackColor = Nv.c.line)
}


/** Riel de íconos de 76 dp para pantallas anchas (desde 700 dp). */
@Composable
fun NavRail(items: List<TabItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Nv.c
    Box(
        modifier
            .width(76.dp)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(vertical = 12.dp, horizontal = 8.dp),
    ) {
        val gap = 6.dp
        val itemH = 60.dp
        Box(Modifier.width(60.dp).height(itemH * items.size + gap * (items.size - 1))) {
            LiquidIndicator(selected, items.size, itemH, gap, vertical = true, c = c)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                items.forEachIndexed { i, it -> TabCell(it, i == selected, Modifier.fillMaxWidth().height(itemH)) { onSelect(i) } }
            }
        }
    }
}

/** Espacio inferior que ocupa la navegación flotante (0 cuando hay riel lateral). */
val LocalBottomSpace = androidx.compose.runtime.compositionLocalOf { 96.dp }
