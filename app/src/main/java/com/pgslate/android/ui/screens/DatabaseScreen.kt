package com.pgslate.android.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.withStyle
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pgslate.android.AppViewModel
import com.pgslate.android.DbState
import com.pgslate.android.R
import com.pgslate.android.Screen
import com.pgslate.android.db.RelKind
import com.pgslate.android.db.TableInfo
import com.pgslate.android.ui.components.Divider
import com.pgslate.android.ui.components.EmptyState
import com.pgslate.android.ui.components.ErrorCard
import com.pgslate.android.ui.components.IconCircle
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvChip
import com.pgslate.android.ui.components.NvField
import com.pgslate.android.ui.components.NvIcon
import com.pgslate.android.ui.components.NvIconButton
import com.pgslate.android.ui.components.Spinner
import com.pgslate.android.ui.components.TabBar
import com.pgslate.android.ui.components.TabItem
import com.pgslate.android.ui.components.TopBar
import com.pgslate.android.ui.components.bytes
import com.pgslate.android.ui.components.miles
import com.pgslate.android.ui.components.nvCard
import com.pgslate.android.ui.theme.Nv
import com.pgslate.android.ui.theme.NvColors
import com.pgslate.android.i18n.tr


@Composable
fun DatabaseScreen(vm: AppViewModel) {
    val d = vm.db ?: return
    if (d.pickDb) DatabasePicker(vm, d)
    val tabs = listOf(TabItem(tr("Tablas", "Tables"), R.drawable.lc_table_2), TabItem("SQL", R.drawable.lc_square_terminal), TabItem(tr("Historial", "History"), R.drawable.lc_history))
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 700.dp
        val short = maxHeight < 520.dp
        val bottom = if (wide) 16.dp else 96.dp
        androidx.compose.runtime.CompositionLocalProvider(com.pgslate.android.ui.components.LocalBottomSpace provides bottom) {
            Row(Modifier.fillMaxSize()) {
                if (wide) Column(Modifier.padding(top = 64.dp).windowInsetsPadding(WindowInsets.statusBars)) {
                    com.pgslate.android.ui.components.NavRail(tabs, d.tab, { d.tab = it })
                }
                com.pgslate.android.ui.components.CollapsingHeader(short, header = {
                    TopBar(
                        d.name,
                        subtitle = "${d.profile.user}@${d.profile.host}:${d.profile.port}",
                        onBack = { vm.back() },
                    ) {
                        if (d.tab == 0) NvIconButton(R.drawable.lc_refresh_cw, tr("Recargar", "Reload"), { vm.loadTables() }, round = true)
                        if (d.tab == 0 && wide) NvButton(tr("Nueva tabla", "New table"), { vm.push(Screen.CreateTable(d.targetSchema)) }, icon = R.drawable.lc_plus, compact = true)
                    }
                }, modifier = Modifier.weight(1f).fillMaxSize()) {
                    androidx.compose.animation.AnimatedContent(d.tab, Modifier.fillMaxSize(), transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        val sp = androidx.compose.animation.core.spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.9f, stiffness = 420f)
                        (androidx.compose.animation.slideInHorizontally(sp) { dir * it / 12 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                            androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 420f), initialScale = 0.985f)) togetherWith
                            (androidx.compose.animation.slideOutHorizontally(sp) { -dir * it / 12 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
                    }, label = "tab") { tab ->
                        when (tab) {
                            0 -> TablesTab(vm, d)
                            1 -> SqlTab(vm, d)
                            else -> HistoryTab(vm, d)
                        }
                    }
                }
            }
            if (!wide) TabBar(tabs, d.tab, { d.tab = it }, Modifier.align(Alignment.BottomCenter))
            if (d.tab == 0 && !wide) {
                Box(
                    Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(end = 16.dp, bottom = bottom),
                ) { NvButton(tr("Nueva tabla", "New table"), { vm.push(Screen.CreateTable(d.targetSchema)) }, icon = R.drawable.lc_plus) }
            }
        }
    }
}

/** Lista de bases del servidor; tocar una cambia la conexión a esa base sin salir de la pantalla. */
@Composable
fun DatabasePicker(vm: AppViewModel, d: com.pgslate.android.DbState) {
    val c = Nv.c
    com.pgslate.android.ui.components.NvSheet("Bases de datos", { d.pickDb = false }, subtitle = "${d.profile.user}@${d.profile.host}:${d.profile.port}") {
        Column(Modifier.fillMaxWidth().nvCard(c)) {
            d.databases.forEachIndexed { i, name ->
                if (i > 0) com.pgslate.android.ui.components.Divider(Modifier.padding(start = 56.dp))
                val current = name == d.name
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .clickable(enabled = d.switching == null) { vm.switchDatabase(name) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NvIcon(R.drawable.lc_database, if (current) c.accentText else c.text3, 20.dp)
                    Spacer(Modifier.width(20.dp))
                    Text(name, style = Nv.t.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    when {
                        d.switching == name -> com.pgslate.android.ui.components.Spinner()
                        current -> NvIcon(R.drawable.lc_check, c.accentText, 18.dp)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

fun kindIcon(k: RelKind) = when (k) {
    RelKind.View -> R.drawable.lc_eye
    RelKind.MatView -> R.drawable.lc_layers
    RelKind.Foreign -> R.drawable.lc_link
    else -> R.drawable.lc_table_2
}

fun kindColor(k: RelKind, c: NvColors): Color = when (k) {
    RelKind.View -> c.info
    RelKind.MatView -> c.transfer
    RelKind.Foreign -> c.warn
    else -> c.accentText
}

@Composable
private fun TablesTab(vm: AppViewModel, d: DbState) {
    val c = Nv.c
    val searching = d.search.isNotBlank()
    val frequentMode = d.schema.isBlank()
    // Snapshot de uso para recomponer cuando se abre una tabla.
    val usageSnapshot = vm.tableUsage.toMap()
    // Búsqueda difusa: sin mayúsculas ni tildes, por iniciales, letras en orden o con errores de dedo.
    // En el chip «Frecuentes» se muestran las 30 tablas más usadas de todos los esquemas.
    val matches = remember(d.tables, d.search, d.schema, usageSnapshot) {
        val q = d.search.trim()
        if (q.isNotEmpty()) {
            d.tables.mapNotNull { t ->
                val m = com.pgslate.android.util.Fuzzy.match(q, t.name)
                    ?: (if (frequentMode) com.pgslate.android.util.Fuzzy.match(q, "${t.schema}.${t.name}")?.let { com.pgslate.android.util.Fuzzy.Match(it.score - 80, emptySet()) } else null)
                    ?: t.comment?.let { com.pgslate.android.util.Fuzzy.match(q, it) }
                        ?.let { com.pgslate.android.util.Fuzzy.Match(it.score - 200, emptySet()) }
                m?.let { t to it }
            }.sortedByDescending { it.second!!.score }
        } else if (frequentMode) {
            d.tables
                .sortedWith(
                    compareByDescending<TableInfo> { vm.tableUsageOf(d, it)?.count ?: 0 }
                        .thenByDescending { vm.tableUsageOf(d, it)?.lastUsed ?: 0L }
                        .thenBy { it.schema != "public" }
                        .thenBy { it.schema.lowercase() }
                        .thenBy { it.name.lowercase() },
                )
                .take(30)
                .map { it to null }
        } else {
            d.tables.map { it to null }
        }
    }
    val filtered = matches.map { it.first }
    val showSchemaOnRow = frequentMode && d.schemas.size > 1
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = com.pgslate.android.ui.components.LocalBottomSpace.current + 120.dp),
        ) {
            val manyDb = d.databases.size > 1
            if (d.schemas.isNotEmpty() || manyDb) item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                    // Primero la base (abre la lista de bases del servidor), luego Frecuentes (todos los esquemas) y los esquemas.
                    if (manyDb) item { NvChip(d.name, false, { d.pickDb = true }, icon = R.drawable.lc_database) }
                    item { NvChip("Frecuentes", frequentMode, { vm.selectSchema("") }, icon = R.drawable.lc_clock) }
                    items(d.schemas) { s -> NvChip(s, s == d.schema, { vm.selectSchema(s) }, icon = R.drawable.lc_layers) }
                }
            }
            if (d.tableTabs.isNotEmpty()) item(key = "open_tabs") {
                Column(Modifier.padding(bottom = 12.dp)) {
                    Text("Pestañas abiertas", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(d.tableTabs.size, key = { idx -> d.tableTabs[idx].tabId }) { idx ->
                            val ts = d.tableTabs[idx]
                            val label = if (ts.filters.isNotEmpty()) "${ts.title} (${ts.filters.size})" else ts.title
                            NvChip(
                                text = label,
                                selected = idx == d.activeTableTab,
                                onClick = { vm.openTableTabAt(idx) },
                                icon = kindIcon(ts.info.kind),
                                onRemove = { vm.closeTableTab(ts) },
                            )
                        }
                    }
                }
            }
            item {
                NvField(
                    d.search, { d.search = it }, placeholder = "Buscar tabla", leading = R.drawable.lc_search,
                    keyboard = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                    trailing = if (d.search.isNotEmpty()) ({ NvIconButton(R.drawable.lc_x, "Borrar búsqueda", { d.search = "" }, tint = c.text3) }) else null,
                )
                Spacer(Modifier.height(14.dp))
            }
            d.error?.let { e -> item { ErrorCard(e, onRetry = { vm.loadSchemas() }) } }
            if (d.loading && d.tables.isEmpty()) item {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { Spinner() }
            } else if (d.error == null && filtered.isEmpty()) item {
                if (searching) {
                    val where = if (frequentMode) "esta base" else "«${d.schema}»"
                    EmptyState(R.drawable.lc_search, "Sin resultados", "Nada en $where se parece a «${d.search.trim()}», ni con errores de dedo.")
                } else {
                    EmptyState(R.drawable.lc_table_2, if (frequentMode) "Esta base está vacía" else "Este esquema está vacío", "Crea la primera tabla con el botón de abajo; no necesitas escribir SQL.")
                }
            } else if (filtered.isNotEmpty()) item {
                val countLabel = if (frequentMode && !searching && d.tables.size > filtered.size) {
                    "${filtered.size} de ${d.tables.size} objetos"
                } else {
                    "${filtered.size} ${if (filtered.size == 1) "objeto" else "objetos"}"
                }
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(countLabel, style = Nv.t.label, color = c.text2, modifier = Modifier.weight(1f))
                    Text("Filas", style = Nv.t.label, color = c.text3, modifier = Modifier.padding(end = 36.dp))
                }
                val expandedParts = remember { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }
                Column(Modifier.fillMaxWidth().nvCard(c)) {
                    matches.forEachIndexed { i, (t, m) ->
                        if (i > 0) Divider(Modifier.padding(start = 70.dp))
                        val uses = if (frequentMode) (vm.tableUsageOf(d, t)?.count ?: 0) else 0
                        val partKey = "${t.schema}.${t.name}"
                        val partsOpen = expandedParts[partKey] == true
                        TableRow(
                            t, m?.indices.orEmpty(), uses, showSchemaOnRow,
                            partsOpen = partsOpen,
                            onToggleParts = if (t.partitions.isNotEmpty()) ({ expandedParts[partKey] = !partsOpen }) else null,
                        ) { vm.openTable(t) }
                        if (partsOpen && t.partitions.isNotEmpty()) {
                            t.partitions.forEach { p ->
                                Divider(Modifier.padding(start = 70.dp))
                                Row(
                                    Modifier.fillMaxWidth().heightIn(min = 52.dp)
                                        .clickable(role = Role.Button) {
                                            vm.openTable(TableInfo(p.schema, p.name, RelKind.Table, p.estRows, p.sizeBytes, p.bound))
                                        }
                                        .padding(start = 52.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    NvIcon(R.drawable.lc_table_2, c.text3, 16.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(p.name, style = Nv.t.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            (p.bound ?: "Partición") + if (p.sizeBytes > 0) " · ${p.sizeBytes.bytes()}" else "",
                                            style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(p.estRows.miles(), style = Nv.t.small, color = c.text2)
                                    Spacer(Modifier.width(6.dp))
                                    NvIcon(R.drawable.lc_chevron_right, c.text3, 16.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableRow(
    t: TableInfo,
    hit: Set<Int> = emptySet(),
    uses: Int = 0,
    showSchema: Boolean = false,
    partsOpen: Boolean = false,
    onToggleParts: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = Nv.c
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconCircle(kindIcon(t.kind), kindColor(t.kind, c))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            // Las letras que coinciden con la búsqueda se resaltan.
            // Lo que coincide con la búsqueda se subraya. Se dibuja aparte
            // (sin estilos dentro del texto), así el nombre se mide igual que sin buscar y no se recorta.
            var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
            val markLine = c.accentText
            val ranges = remember(hit) {
                val idx = hit.sorted()
                buildList {
                    var i = 0
                    while (i < idx.size) {
                        var j = i
                        while (j + 1 < idx.size && idx[j + 1] == idx[j] + 1) j++
                        add(idx[i]..idx[j]); i = j + 1
                    }
                }
            }
            Text(
                t.name, style = Nv.t.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                onTextLayout = { layout = it },
                modifier = Modifier.drawBehind {
                    val l = layout ?: return@drawBehind
                    val n = l.layoutInput.text.length
                    ranges.forEach { r ->
                        if (r.first >= n) return@forEach
                        val a = l.getBoundingBox(r.first)
                        val b = l.getBoundingBox(minOf(r.last, n - 1))
                        if (l.isLineEllipsized(0) && a.left >= l.getLineRight(0)) return@forEach
                        // Subrayado bajo las letras que coinciden, apenas debajo de la línea base.
                        val y = l.getLineBaseline(0) + 3.dp.toPx()
                        val h = 2.dp.toPx()
                        drawRoundRect(
                            markLine,
                            topLeft = androidx.compose.ui.geometry.Offset(a.left, y),
                            size = androidx.compose.ui.geometry.Size(b.right - a.left, h),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2),
                        )
                    }
                },
            )
            Text(
                (if (showSchema) "${t.schema} · " else "") +
                    t.kind.label +
                    (if (uses > 0) " · $uses ${if (uses == 1) "uso" else "usos"}" else "") +
                    (if (t.sizeBytes > 0) " · " + t.sizeBytes.bytes() else "") +
                    (t.comment?.let { " · $it" } ?: ""),
                style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (onToggleParts != null) {
            Row(
                Modifier.clickable(onClickLabel = if (partsOpen) "Comprimir particiones" else "Ver particiones", onClick = onToggleParts)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${t.partitions.size}p", style = Nv.t.label, color = c.accentText)
                Spacer(Modifier.width(2.dp))
                NvIcon(if (partsOpen) R.drawable.lc_chevron_up else R.drawable.lc_chevron_down, c.accentText, 16.dp)
            }
            Spacer(Modifier.width(4.dp))
        }
        if (t.kind != RelKind.View && t.kind != RelKind.Foreign) {
            Text(t.estRows.miles(), style = Nv.t.bodyStrong, color = c.text2)
        }
        Spacer(Modifier.width(6.dp))
        NvIcon(R.drawable.lc_chevron_right, c.text3, 18.dp)
    }
}
