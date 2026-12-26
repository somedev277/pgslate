package com.pgslate.android.ui.components

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

private val reorderSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

internal fun View.hapticPickUp() {
    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}

internal fun View.hapticSwap() {
    val code = if (Build.VERSION.SDK_INT >= 34) {
        HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
    } else {
        HapticFeedbackConstants.CLOCK_TICK
    }
    performHapticFeedback(code)
}

internal fun View.hapticDrop() {
    if (Build.VERSION.SDK_INT >= 30) {
        performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
    }
}

/**
 * Estado de reordenamiento fluido para filas dentro de una tarjeta (Column).
 * Usa translationY en graphicsLayer para evitar recomposiciones por frame y anima
 * tanto a los elementos desplazados como el asentamiento final con resortes.
 */
@Stable
class CardReorderState(
    private val scope: CoroutineScope,
    private val view: View,
    private val getIds: () -> List<String>,
    private val onMove: (from: Int, to: Int) -> Unit,
    private val onCommit: () -> Unit,
) {
    var draggingId by mutableStateOf<String?>(null)
        private set
    var dragOffsetY by mutableFloatStateOf(0f)
        private set
    var settlingId by mutableStateOf<String?>(null)
        private set
    val settlingOffset = Animatable(0f)

    val heights = mutableMapOf<String, Float>()
    val displacedOffsets = mutableStateMapOf<String, Animatable<Float, *>>()

    fun offsetFor(id: String): Float = when (id) {
        draggingId -> dragOffsetY
        settlingId -> settlingOffset.value
        else -> displacedOffsets[id]?.value ?: 0f
    }

    fun isActive(id: String): Boolean = id == draggingId

    fun start(id: String): Boolean {
        if (getIds().size <= 1) return false
        settlingId = null
        scope.launch { settlingOffset.snapTo(0f) }
        draggingId = id
        dragOffsetY = 0f
        view.hapticPickUp()
        return true
    }

    fun dragBy(deltaY: Float) {
        val activeId = draggingId ?: return
        val ids = getIds()
        var index = ids.indexOf(activeId)
        if (index < 0) return
        val myHeight = heights[activeId] ?: return

        dragOffsetY += deltaY

        // Intercambio hacia abajo
        while (index < ids.lastIndex) {
            val nextId = ids[index + 1]
            val nextH = heights[nextId] ?: break
            if (dragOffsetY > nextH * 0.5f) {
                onMove(index, index + 1)
                dragOffsetY -= nextH
                animateDisplaced(nextId, +myHeight)
                view.hapticSwap()
                index++
            } else {
                break
            }
        }

        // Intercambio hacia arriba
        while (index > 0) {
            val prevId = ids[index - 1]
            val prevH = heights[prevId] ?: break
            if (dragOffsetY < -prevH * 0.5f) {
                onMove(index, index - 1)
                dragOffsetY += prevH
                animateDisplaced(prevId, -myHeight)
                view.hapticSwap()
                index--
            } else {
                break
            }
        }
    }

    private fun animateDisplaced(id: String, fromDelta: Float) {
        val anim = displacedOffsets.getOrPut(id) { Animatable(0f) }
        scope.launch {
            anim.snapTo(anim.value + fromDelta)
            anim.animateTo(0f, reorderSpring)
        }
    }

    fun end() {
        val id = draggingId ?: return
        val startOffset = dragOffsetY
        draggingId = null
        dragOffsetY = 0f
        onCommit()
        view.hapticDrop()
        settlingId = id
        scope.launch {
            settlingOffset.snapTo(startOffset)
            settlingOffset.animateTo(0f, reorderSpring)
            if (settlingId == id) settlingId = null
        }
    }
}

@Composable
fun rememberCardReorderState(
    getIds: () -> List<String>,
    onMove: (from: Int, to: Int) -> Unit,
    onCommit: () -> Unit,
): CardReorderState {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val idsState = androidx.compose.runtime.rememberUpdatedState(getIds)
    val moveState = androidx.compose.runtime.rememberUpdatedState(onMove)
    val commitState = androidx.compose.runtime.rememberUpdatedState(onCommit)
    return remember(scope, view) {
        CardReorderState(
            scope = scope,
            view = view,
            getIds = { idsState.value() },
            onMove = { f, t -> moveState.value(f, t) },
            onCommit = { commitState.value() },
        )
    }
}

/**
 * Estado de reordenamiento fluido para grupos de carpetas dentro de un LazyColumn.
 * Incluye auto-scroll suave cerca de los bordes y compensación exacta de desplazamiento
 * para evitar saltos en pantallas de 120 Hz.
 */
@Stable
class LazyGroupReorderState(
    val listState: LazyListState,
    private val scope: CoroutineScope,
    private val view: View,
    private val edgePx: Float,
    private val headerHalfPx: Float,
    private val maxScrollSpeedPxPerSec: Float,
    private val getGroups: () -> List<String>,
    private val onMove: (from: Int, to: Int) -> Unit,
    private val onCommit: () -> Unit,
) {
    var draggingGroup by mutableStateOf<String?>(null)
        private set
    var dragOffsetY by mutableFloatStateOf(0f)
        private set
    var settlingGroup by mutableStateOf<String?>(null)
        private set
    val settlingOffset = Animatable(0f)

    // Evita dobles intercambios antes de que el layout refleje el movimiento en 120/240 Hz.
    private var pendingLazyIndex: Int? = null
    internal var autoScrollVelocity by mutableFloatStateOf(0f)

    fun offsetFor(group: String): Float = when (group) {
        draggingGroup -> dragOffsetY
        settlingGroup -> settlingOffset.value
        else -> 0f
    }

    fun isDraggingOrSettling(group: String): Boolean =
        group == draggingGroup || group == settlingGroup

    fun start(group: String): Boolean {
        if (getGroups().size <= 1) return false
        settlingGroup = null
        pendingLazyIndex = null
        autoScrollVelocity = 0f
        scope.launch { settlingOffset.snapTo(0f) }
        draggingGroup = group
        dragOffsetY = 0f
        view.hapticPickUp()
        return true
    }

    fun dragBy(deltaY: Float) {
        if (draggingGroup == null) return
        dragOffsetY += deltaY
        checkSwapAndAutoScroll()
    }

    internal fun onAutoScrolled(consumedPx: Float) {
        if (draggingGroup == null || consumedPx == 0f) return
        dragOffsetY += consumedPx
        checkSwapAndAutoScroll()
    }

    private fun checkSwapAndAutoScroll() {
        val group = draggingGroup ?: return
        val key = "g:$group"
        val layout = listState.layoutInfo
        val dragged = layout.visibleItemsInfo.firstOrNull { it.key == key } ?: return

        val pending = pendingLazyIndex
        if (pending != null) {
            if (dragged.index != pending) return
            pendingLazyIndex = null
        }

        val currentTop = dragged.offset + dragOffsetY
        val currentBottom = currentTop + dragged.size

        // Auto-scroll basado en la posición del encabezado (donde está el dedo).
        val fingerY = currentTop + headerHalfPx
        val topThreshold = layout.viewportStartOffset + edgePx
        val bottomThreshold = layout.viewportEndOffset - edgePx
        autoScrollVelocity = when {
            fingerY < topThreshold && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) -> {
                val factor = ((topThreshold - fingerY) / edgePx).coerceIn(0f, 1f)
                -maxScrollSpeedPxPerSec * factor * factor
            }
            fingerY > bottomThreshold -> {
                val factor = ((fingerY - bottomThreshold) / edgePx).coerceIn(0f, 1f)
                maxScrollSpeedPxPerSec * factor * factor
            }
            else -> 0f
        }

        val groups = getGroups()
        val fromGroupIdx = groups.indexOf(group)
        if (fromGroupIdx < 0) return

        // Intercambio hacia abajo con el siguiente grupo
        val next = layout.visibleItemsInfo.firstOrNull { it.index == dragged.index + 1 }
        if (next != null && (next.key as? String)?.startsWith("g:") == true && fromGroupIdx < groups.lastIndex) {
            val nextCenter = next.offset + next.size * 0.5f
            if (currentBottom > nextCenter) {
                val anchorTop = dragged.index == listState.firstVisibleItemIndex || next.index == listState.firstVisibleItemIndex
                val firstIdx = listState.firstVisibleItemIndex
                val firstOff = listState.firstVisibleItemScrollOffset
                onMove(fromGroupIdx, fromGroupIdx + 1)
                dragOffsetY -= next.size
                pendingLazyIndex = next.index
                if (anchorTop) listState.requestScrollToItem(firstIdx, firstOff)
                view.hapticSwap()
                return
            }
        }

        // Intercambio hacia arriba con el grupo anterior
        val prev = layout.visibleItemsInfo.firstOrNull { it.index == dragged.index - 1 }
        if (prev != null && (prev.key as? String)?.startsWith("g:") == true && fromGroupIdx > 0) {
            val prevCenter = prev.offset + prev.size * 0.5f
            if (currentTop < prevCenter) {
                val anchorTop = dragged.index == listState.firstVisibleItemIndex || prev.index == listState.firstVisibleItemIndex
                val firstIdx = listState.firstVisibleItemIndex
                val firstOff = listState.firstVisibleItemScrollOffset
                onMove(fromGroupIdx, fromGroupIdx - 1)
                dragOffsetY += prev.size
                pendingLazyIndex = prev.index
                if (anchorTop) listState.requestScrollToItem(firstIdx, firstOff)
                view.hapticSwap()
                return
            }
        }
    }

    fun end() {
        val group = draggingGroup ?: return
        val startOffset = dragOffsetY
        draggingGroup = null
        dragOffsetY = 0f
        pendingLazyIndex = null
        autoScrollVelocity = 0f
        onCommit()
        view.hapticDrop()
        settlingGroup = group
        scope.launch {
            settlingOffset.snapTo(startOffset)
            settlingOffset.animateTo(0f, reorderSpring)
            if (settlingGroup == group) settlingGroup = null
        }
    }
}

@Composable
fun rememberLazyGroupReorderState(
    listState: LazyListState,
    getGroups: () -> List<String>,
    onMove: (from: Int, to: Int) -> Unit,
    onCommit: () -> Unit,
): LazyGroupReorderState {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val density = LocalDensity.current
    val edgePx = with(density) { 96.dp.toPx() }
    val headerHalfPx = with(density) { 24.dp.toPx() }
    val maxSpeedPx = with(density) { 680.dp.toPx() }

    val groupsState = androidx.compose.runtime.rememberUpdatedState(getGroups)
    val moveState = androidx.compose.runtime.rememberUpdatedState(onMove)
    val commitState = androidx.compose.runtime.rememberUpdatedState(onCommit)

    val state = remember(listState, scope, view, edgePx) {
        LazyGroupReorderState(
            listState = listState,
            scope = scope,
            view = view,
            edgePx = edgePx,
            headerHalfPx = headerHalfPx,
            maxScrollSpeedPxPerSec = maxSpeedPx,
            getGroups = { groupsState.value() },
            onMove = { f, t -> moveState.value(f, t) },
            onCommit = { commitState.value() },
        )
    }

    // Bucle sincronizado al refresco de pantalla para auto-scroll suave al arrastrar cerca de los bordes.
    LaunchedEffect(state.draggingGroup) {
        if (state.draggingGroup == null) return@LaunchedEffect
        var lastNanos = 0L
        while (state.draggingGroup != null) {
            val now = withFrameNanos { it }
            if (lastNanos != 0L) {
                val dt = ((now - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
                val v = state.autoScrollVelocity
                if (v != 0f) {
                    val consumed = listState.scrollBy(v * dt)
                    if (consumed != 0f) state.onAutoScrolled(consumed)
                }
            }
            lastNanos = now
        }
    }

    return state
}
