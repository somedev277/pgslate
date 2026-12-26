package com.pgslate.android.ui.components

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.text.drawText
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pgslate.android.R
import com.pgslate.android.db.Sort
import com.pgslate.android.ui.theme.Nv

@Immutable
data class GridColumn(val name: String, val type: String, val pk: Boolean = false, val fk: Boolean = false) {
    val numeric: Boolean get() = type.lowercase().let {
        it.startsWith("int") || it.startsWith("numeric") || it.startsWith("float") || it == "bigint" ||
            it == "smallint" || it == "integer" || it == "real" || it.startsWith("double") || it == "money" ||
            it == "oid" || it.startsWith("serial") || it.startsWith("bigserial") || it.startsWith("decimal")
    }
}

/**
 * Cuadrícula de datos: encabezado fijo, desplazamiento horizontal compartido y filas perezosas.
 * Las cifras van alineadas a la derecha.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DataGrid(
    columns: List<GridColumn>,
    rows: List<Array<String?>>,
    modifier: Modifier = Modifier,
    sort: Sort? = null,
    onSort: ((String) -> Unit)? = null,
    onPkClick: ((String) -> Unit)? = null,
    onRowClick: ((Int) -> Unit)? = null,
    onCopy: ((String) -> Unit)? = null,
    /** Identidad de cada fila (p. ej. su llave primaria): permite animar el reacomodo al ordenar. */
    rowKeys: List<Any>? = null,
    /** Toque en una celda concreta; si devuelve true no se abre la fila (p. ej. seguir una referencia). */
    onCellClick: ((row: Int, col: Int) -> Boolean)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    footer: (LazyListScope.() -> Unit)? = null,
) {
    val c = Nv.c
    val widths: List<Dp> = remember(columns, rows) {
        columns.mapIndexed { i, col ->
            var chars = maxOf(col.name.length + 3, minOf(col.type.length, 14))
            for (r in 0 until minOf(rows.size, 60)) chars = maxOf(chars, minOf(rows[r].getOrNull(i)?.length ?: 4, 40))
            (chars * 8 + 28).coerceIn(76, 320).dp
        }
    }
    val hs = rememberScrollState()
    val list = rememberLazyListState()
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 2048)
    val cellStyle = Nv.t.cell.copy(color = c.text)
    val nullStyle = Nv.t.cell.copy(color = c.text3)
    val lineColor = c.line
    val pressColor = c.text.copy(alpha = .06f)
    val linkStyle = Nv.t.cell.copy(color = c.info)
    val rowBg = c.cardOnBg()
    // Solo importa el ancho: cambiar de alto (encabezado que se pliega) no vuelve a armar la cuadrícula.
    val density = androidx.compose.ui.platform.LocalDensity.current
    var widthPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val maxWidth = with(density) { widthPx.toDp() }
    Box(modifier.onSizeChanged { if (it.width != widthPx) widthPx = it.width }) {
    // Si las columnas no llenan el ancho, la última se estira hasta el borde.
    val natural = widths.fold(0.dp) { a, b -> a + b }
    @Suppress("NAME_SHADOWING")
    val widths = if (natural < maxWidth && widths.isNotEmpty()) widths.dropLast(1) + (widths.last() + (maxWidth - natural)) else widths
    val total = maxOf(natural, maxWidth)
    // Desvanecido en el borde donde hay más columnas (solo si de verdad hay continuación).
    val fadeL by androidx.compose.animation.core.animateFloatAsState(if (hs.canScrollBackward) 1f else 0f, label = "fadeL")
    val fadeR by androidx.compose.animation.core.animateFloatAsState(if (hs.canScrollForward) 1f else 0f, label = "fadeR")
    val edge = c.cardOnBg()
    Box(
        Modifier.drawWithContent {
            drawContent()
            // Desvanecido pintado encima con el color de la tarjeta: sin capa fuera de pantalla.
            val w = 52.dp.toPx()
            if (fadeL > 0f) drawRect(
                Brush.horizontalGradient(0f to edge.copy(alpha = fadeL), 1f to edge.copy(alpha = 0f), startX = 0f, endX = w),
                size = androidx.compose.ui.geometry.Size(w, size.height),
            )
            if (fadeR > 0f) drawRect(
                Brush.horizontalGradient(0f to edge.copy(alpha = 0f), 1f to edge.copy(alpha = fadeR), startX = size.width - w, endX = size.width),
                topLeft = androidx.compose.ui.geometry.Offset(size.width - w, 0f),
                size = androidx.compose.ui.geometry.Size(w, size.height),
            )
        },
    ) {
    Box(Modifier.horizontalScroll(hs)) {
        LazyColumn(Modifier.width(total).fillMaxHeight(), state = list, contentPadding = contentPadding) {
            stickyHeader(key = "h") {
                Row(Modifier.width(total).background(c.cardOnBg()).height(52.dp).then(LocalHeaderReveal.current)) {
                    columns.forEachIndexed { i, col ->
                        val sorted = sort?.column == col.name
                        val canInspectPk = col.pk && onPkClick != null
                        val headerModifier = when {
                            onSort != null && canInspectPk -> Modifier.combinedClickable(
                                onClickLabel = "Ordenar por ${col.name}",
                                onClick = { onSort(col.name) },
                                onLongClickLabel = "Ver dónde se usa ${col.name}",
                                onLongClick = { onPkClick!!(col.name) },
                            )
                            onSort != null -> Modifier.clickable(onClickLabel = "Ordenar por ${col.name}") { onSort(col.name) }
                            canInspectPk -> Modifier.combinedClickable(
                                onLongClickLabel = "Ver dónde se usa ${col.name}",
                                onLongClick = { onPkClick!!(col.name) },
                                onClick = {},
                            )
                            else -> Modifier
                        }
                        Row(
                            Modifier.width(widths[i]).fillMaxHeight()
                                .then(headerModifier)
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f), horizontalAlignment = if (col.numeric) Alignment.End else Alignment.Start) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (col.pk) {
                                        NvIcon(R.drawable.lc_key_round, c.warn, 14.dp)
                                        Spacer(Modifier.width(4.dp))
                                    }
                                    else if (col.fk) { NvIcon(R.drawable.lc_link, c.info, 13.dp); Spacer(Modifier.width(4.dp)) }
                                    Text(col.name, style = Nv.t.label, color = if (sorted) c.accentText else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(col.type, style = Nv.t.cell.copy(fontSize = 11.sp, lineHeight = 14.sp), color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (sorted) NvIcon(if (sort!!.asc) R.drawable.lc_arrow_up else R.drawable.lc_arrow_down, c.accentText, 15.dp)
                        }
                    }
                }
                Divider(Modifier.width(total))
            }
            itemsIndexed(rows, key = { i, _ -> rowKeys?.getOrNull(i) ?: i }, contentType = { _, _ -> "row" }) { r, row ->
                GridRow(
                    row, r, columns, widths, total, measurer, cellStyle, nullStyle, linkStyle, lineColor, pressColor, rowBg, onRowClick, onCopy, onCellClick,
                    // Al ordenar, cada fila se desliza a su nuevo lugar; las que entran o salen se funden.
                    Modifier.animateItem(
                        fadeInSpec = androidx.compose.animation.core.tween(220, delayMillis = 60),
                        placementSpec = androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 300f, visibilityThreshold = androidx.compose.ui.unit.IntOffset(1, 1)),
                        fadeOutSpec = androidx.compose.animation.core.tween(140),
                    ),
                )
            }
            footer?.invoke(this)
        }
    }
    }
    }
}



/**
 * Una fila = un solo nodo que dibuja sus celdas. Evita cientos de nodos y detectores de toque
 * por página, que es lo que hacía pesado el desplazamiento.
 */
@Composable
private fun GridRow(
    row: Array<String?>, r: Int, columns: List<GridColumn>, widths: List<Dp>, total: Dp,
    measurer: androidx.compose.ui.text.TextMeasurer,
    cellStyle: androidx.compose.ui.text.TextStyle, nullStyle: androidx.compose.ui.text.TextStyle,
    linkStyle: androidx.compose.ui.text.TextStyle,
    lineColor: Color, pressColor: Color, rowBg: Color,
    onRowClick: ((Int) -> Unit)?, onCopy: ((String) -> Unit)?,
    onCellClick: ((Int, Int) -> Boolean)?,
    modifier: Modifier = Modifier,
) {
    val pressed = remember { androidx.compose.runtime.mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edgesPx = remember(widths, density) {
        with(density) { var x = 0f; widths.map { w -> x += w.toPx(); x } }
    }
    fun colAt(x: Float) = edgesPx.indexOfFirst { x < it }.let { if (it < 0) edgesPx.lastIndex else it }
    Spacer(
        modifier.width(total).height(45.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = columns.indices.joinToString(", ") { "${columns[it].name}: ${row.getOrNull(it) ?: "nulo"}" }
                if (onRowClick != null) onClick("Abrir fila") { onRowClick(r); true }
            }
            .pointerInput(row, onRowClick, onCopy, onCellClick) {
                detectTapGestures(
                    onPress = { pressed.value = true; tryAwaitRelease(); pressed.value = false },
                    onTap = { o -> if (onCellClick?.invoke(r, colAt(o.x)) != true) onRowClick?.invoke(r) },
                    onLongPress = { o -> onCopy?.invoke(row.getOrNull(colAt(o.x)) ?: "NULL") },
                )
            }
            .drawWithCache {
                val pad = 12.dp.toPx()
                val layouts = columns.indices.map { i ->
                    val v = row.getOrNull(i)
                    val cw = (widths[i].toPx() - pad * 2).toInt().coerceAtLeast(1)
                    measurer.measure(
                        v?.let { if (it.length > 200) it.substring(0, 200) else it }?.replace('\n', ' ') ?: "NULL",
                        // Las referencias (llaves foráneas) se ven como enlace: tocarlas lleva al registro.
                        style = if (v == null) nullStyle else if (columns[i].fk) linkStyle else cellStyle,
                        overflow = TextOverflow.Ellipsis, maxLines = 1, softWrap = false,
                        constraints = androidx.compose.ui.unit.Constraints(maxWidth = cw),
                    )
                }
                val rowH = size.height - 1.dp.toPx()
                onDrawBehind {
                    // Fondo opaco: al reordenar, la fila que se mueve tapa a las demás en vez de encimar textos.
                    drawRect(rowBg)
                    if (pressed.value) drawRect(pressColor)
                    var x = 0f
                    layouts.forEachIndexed { i, t ->
                        val w = widths[i].toPx()
                        val tx = if (columns[i].numeric) x + w - pad - t.size.width else x + pad
                        drawText(t, topLeft = androidx.compose.ui.geometry.Offset(tx, (rowH - t.size.height) / 2f))
                        x += w
                    }
                    drawRect(lineColor, topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - 1.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
                }
            },
    )
}
