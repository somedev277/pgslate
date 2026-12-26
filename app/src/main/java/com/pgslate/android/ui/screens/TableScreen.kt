package com.pgslate.android.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pgslate.android.AppViewModel
import com.pgslate.android.R
import com.pgslate.android.TableState
import com.pgslate.android.db.ColumnInfo
import com.pgslate.android.db.ConstraintInfo
import com.pgslate.android.db.Ddl
import com.pgslate.android.db.IndexInfo
import com.pgslate.android.db.PgSession
import com.pgslate.android.db.RelationExploreResponse
import com.pgslate.android.db.RelationNode
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import com.pgslate.android.errors.Explained
import com.pgslate.android.ui.components.BtnKind
import com.pgslate.android.ui.components.DataGrid
import com.pgslate.android.ui.components.Divider
import com.pgslate.android.ui.components.EmptyState
import com.pgslate.android.ui.components.ErrorCard
import com.pgslate.android.ui.components.Gap
import com.pgslate.android.ui.components.GridColumn
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvChip
import com.pgslate.android.ui.components.NvField
import com.pgslate.android.ui.components.NvIcon
import com.pgslate.android.ui.components.NvIconButton
import com.pgslate.android.ui.components.NvSegmented
import com.pgslate.android.ui.components.NvSheet
import com.pgslate.android.ui.components.R12
import com.pgslate.android.ui.components.R8
import com.pgslate.android.ui.components.SectionTitle
import com.pgslate.android.ui.components.Spinner
import com.pgslate.android.ui.components.SqlPreview
import com.pgslate.android.ui.components.TopBar
import com.pgslate.android.ui.components.bytes
import com.pgslate.android.ui.components.cardOnBg
import com.pgslate.android.ui.components.miles
import com.pgslate.android.ui.components.nvCard
import com.pgslate.android.ui.components.nvSunken
import com.pgslate.android.ui.theme.Nv
import kotlinx.coroutines.launch

/** Hoja abierta en la pantalla de tabla. */
private sealed interface TSheet {
    data class Row(val index: Int?) : TSheet
    /** Filtro nuevo (editing = null) o edición de uno existente. */
    data class Filter(val editing: com.pgslate.android.db.Filter? = null) : TSheet
    data object Sql : TSheet
    data class Column(val col: ColumnInfo?) : TSheet
    data object NewIndex : TSheet
    data class DropIndex(val idx: IndexInfo) : TSheet
    data class DropConstraint(val con: ConstraintInfo) : TSheet
    data object Rename : TSheet
    data object Truncate : TSheet
    data object Drop : TSheet
    data class PkRefs(val column: String, val initialValue: String? = null) : TSheet
}

@Composable
fun TableScreen(vm: AppViewModel, ts: TableState) {
    val c = Nv.c
    val t = ts.info
    val d = vm.db
    var sheet by remember { mutableStateOf<TSheet?>(null) }
    var menu by remember { mutableStateOf(false) }
    var tabMenu by remember { mutableStateOf<TableState?>(null) }
    var pickNewTab by remember { mutableStateOf(false) }

    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 520
    Box(Modifier.fillMaxSize()) {
        com.pgslate.android.ui.components.CollapsingHeader(compact, modifier = Modifier.fillMaxSize(), header = { Column {
            TopBar(
                t.name,
                subtitle = t.schema + " · " + t.kind.label + (ts.total?.let { " · ${if (ts.totalExact) "" else "≈ "}${it.miles()} filas" } ?: ""),
                onBack = { vm.back() },
            ) {
                if (ts.segment == 0) NvIconButton(
                    R.drawable.lc_search, if (ts.searchOpen) "Cerrar búsqueda" else "Buscar en los datos",
                    { if (ts.searchOpen) { ts.searchOpen = false; vm.setSearch(ts, "") } else ts.searchOpen = true }, round = true,
                    tint = if (ts.search.isNotBlank()) c.accentText else null,
                )
                if (ts.segment == 0) NvIconButton(
                    R.drawable.lc_list_filter,
                    if (ts.filters.isEmpty()) "Filtrar" else "Filtrar (${ts.filters.size} activos)",
                    { sheet = TSheet.Filter() }, round = true,
                    tint = if (ts.filters.isNotEmpty()) c.accentText else null,
                )
                NvIconButton(R.drawable.lc_refresh_cw, "Recargar", { vm.reloadTable(ts, keepPage = true) }, round = true)
                Box {
                    NvIconButton(R.drawable.lc_ellipsis_vertical, "Más opciones", { menu = true }, round = true)
                    DropdownMenu(menu, { menu = false }, shape = R12, containerColor = c.cardSolid) {
                        DropdownMenuItem({ Text("Duplicar en nueva pestaña", style = Nv.t.body, color = c.text) }, { menu = false; vm.duplicateTableTab(ts) },
                            leadingIcon = { NvIcon(R.drawable.lc_copy, c.text2, 18.dp) })
                        DropdownMenuItem({ Text("Ver SQL de esta vista", style = Nv.t.body, color = c.text) }, { menu = false; sheet = TSheet.Sql },
                            leadingIcon = { NvIcon(R.drawable.lc_file_code, c.text2, 18.dp) })
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        ts.page?.let { pg ->
                            DropdownMenuItem({ Text("Exportar esta página a CSV", style = Nv.t.body, color = c.text) }, {
                                menu = false; com.pgslate.android.data.Csv.share(ctx, pg, t.name, skipFirst = ts.hasCtid)
                            }, leadingIcon = { NvIcon(R.drawable.lc_share_2, c.text2, 18.dp) })
                        }
                        DropdownMenuItem({ Text("Renombrar", style = Nv.t.body, color = c.text) }, { menu = false; sheet = TSheet.Rename },
                            leadingIcon = { NvIcon(R.drawable.lc_text_cursor_input, c.text2, 18.dp) })
                        if (t.kind.editable) DropdownMenuItem({ Text("Vaciar tabla", style = Nv.t.body, color = c.danger) }, { menu = false; sheet = TSheet.Truncate },
                            leadingIcon = { NvIcon(R.drawable.lc_eraser, c.danger, 18.dp) })
                        DropdownMenuItem({ Text("Eliminar ${t.kind.label.lowercase()}", style = Nv.t.body, color = c.danger) }, { menu = false; sheet = TSheet.Drop },
                            leadingIcon = { NvIcon(R.drawable.lc_trash_2, c.danger, 18.dp) })
                    }
                }
            }
            if (d != null) {
                AnimatedVisibility(
                    d.tableTabs.size > 1,
                    enter = expandVertically(com.pgslate.android.ui.components.springLarge()) + fadeIn(),
                    exit = shrinkVertically(com.pgslate.android.ui.components.springLarge()) + fadeOut(),
                ) {
                    TableTabStrip(
                        vm = vm,
                        d = d,
                        onMenu = { tabMenu = it },
                        onNewTab = { pickNewTab = true },
                    )
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                ts.searchOpen && ts.segment == 0,
                enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 500f)) + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.spring(dampingRatio = 1f, stiffness = 600f)) + androidx.compose.animation.fadeOut(),
            ) { DataSearchBar(vm, ts) }
            if (compact) {
                // Pantalla baja (horizontal): pestañas y filtros en una sola franja para dejar altura a los datos.
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val chips = ts.segment == 0 && (ts.filters.isNotEmpty() || ts.sort != null)
                    NvSegmented(listOf("Datos", "Estructura", "Índices"), ts.segment, { ts.segment = it }, Modifier.weight(1f))
                    if (chips) FilterChips(vm, ts, { sheet = TSheet.Filter(it) }, Modifier.weight(1f))
                }
            } else {
                NvSegmented(listOf("Datos", "Estructura", "Índices"), ts.segment, { ts.segment = it }, Modifier.padding(horizontal = 16.dp))
                Gap(12)
            }
        } }) {
            androidx.compose.animation.AnimatedContent(ts.segment, Modifier.fillMaxSize(), transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        val sp = androidx.compose.animation.core.spring<androidx.compose.ui.unit.IntOffset>(dampingRatio = 0.9f, stiffness = 420f)
                        (androidx.compose.animation.slideInHorizontally(sp) { dir * it / 12 } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) +
                            androidx.compose.animation.scaleIn(androidx.compose.animation.core.spring(dampingRatio = 0.9f, stiffness = 420f), initialScale = 0.985f)) togetherWith
                            (androidx.compose.animation.slideOutHorizontally(sp) { -dir * it / 12 } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
                    }, label = "segment") { tab ->
                when (tab) {
                    0 -> DataPane(vm, ts, onRow = { sheet = TSheet.Row(it) }, onFilter = { sheet = TSheet.Filter(it) }, onPk = { sheet = TSheet.PkRefs(it) }, compact = compact,
                        onAdd = if (t.kind.editable && ts.detail != null) ({ sheet = TSheet.Row(null) }) else null)
                    1 -> StructurePane(vm, ts, onColumn = { sheet = TSheet.Column(it) }, onConstraint = { sheet = TSheet.DropConstraint(it) }, onPk = { sheet = TSheet.PkRefs(it) })
                    else -> IndexesPane(ts, onNew = { sheet = TSheet.NewIndex }, onIndex = { sheet = TSheet.DropIndex(it) })
                }
            }
        }
        if (!compact && ts.segment == 0 && t.kind.editable && ts.detail != null) {
            Box(Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 16.dp, bottom = 76.dp)) {
                NvButton("Fila", { sheet = TSheet.Row(null) }, icon = R.drawable.lc_plus)
            }
        }
    }

    val close = { sheet = null }
    val scope = rememberCoroutineScope()
    when (val s = sheet) {
        is TSheet.Row -> RowSheet(vm, ts, s.index, close) { col, valStr -> sheet = TSheet.PkRefs(col, valStr) }
        is TSheet.PkRefs -> PkRefsSheet(vm, ts, s.column, s.initialValue, close)
        is TSheet.Filter -> FilterSheet(
            vm, ts, s.editing,
            onApply = { f -> if (s.editing != null) vm.replaceFilter(s.editing, f) else vm.addFilter(f); close() },
            onRemove = s.editing?.let { e -> { vm.removeFilter(e); close() } },
            onDismiss = close,
        )
        TSheet.Sql -> NvSheet("SQL de esta vista", close) {
            SqlPreview(ts.previewSql, label = "Lo que se está consultando")
            Gap(16)
            NvButton("Abrir en el editor", { close(); vm.back(); vm.setQuery(ts.previewSql) }, Modifier.fillMaxWidth(), icon = R.drawable.lc_square_terminal)
        }
        is TSheet.Column -> ColumnSheet(vm, ts, s.col, close)
        TSheet.NewIndex -> IndexSheet(vm, ts, close)
        is TSheet.DropIndex -> DdlConfirm(vm, "Eliminar índice", "Las consultas que lo usaban pueden volverse más lentas. Los datos no se tocan.",
            listOf(Ddl.dropIndex(t, s.idx)), "Eliminar índice", "Índice eliminado", close)
        is TSheet.DropConstraint -> DdlConfirm(vm, "Eliminar restricción «${s.con.name}»", "${s.con.typeLabel}: ${s.con.definition}. Al quitarla, Postgres deja de validar esa regla.",
            listOf(Ddl.dropConstraint(t, s.con)), "Eliminar restricción", "Restricción eliminada", close)
        TSheet.Truncate -> DdlConfirm(vm, "Vaciar «${t.name}»", "Se borran todas las filas de la tabla. La estructura se queda. No se puede deshacer.",
            listOf(Ddl.truncate(t)), "Vaciar tabla", "Tabla vaciada", close)
        TSheet.Drop -> DdlConfirm(vm, "Eliminar «${t.name}»", "Se borran la ${t.kind.label.lowercase()} y todos sus datos. No se puede deshacer.",
            listOf(Ddl.dropTable(t)), "Eliminar definitivamente", "${t.kind.label} eliminada", close, reload = false, onSuccess = { vm.onTableDropped() })
        TSheet.Rename -> {
            var name by remember { mutableStateOf(t.name) }
            var err by remember { mutableStateOf<Explained?>(null) }
            var busy by remember { mutableStateOf(false) }
            NvSheet("Renombrar", close) {
                NvField(name, { name = it }, label = "Nuevo nombre")
                Gap(14)
                SqlPreview(Ddl.renameTable(t, name))
                err?.let { Gap(14); ErrorCard(it) }
                Gap(16)
                NvButton("Renombrar", {
                    busy = true
                    scope.launch {
                        err = vm.runDdl(listOf(Ddl.renameTable(t, name)), "Nombre cambiado", reload = false)
                        busy = false
                        if (err == null) { close(); vm.onTableRenamed(name.trim()) }
                    }
                }, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && name.trim() != t.name, loading = busy)
            }
        }
        null -> {}
    }

    tabMenu?.let { tab ->
        var title by remember(tab) { mutableStateOf(tab.title) }
        NvSheet("Pestaña", { tabMenu = null }) {
            NvField(title, { title = it }, label = "Nombre", placeholder = tab.info.name)
            Gap(16)
            NvButton("Guardar nombre", { vm.renameTableTab(tab, title); tabMenu = null }, Modifier.fillMaxWidth(), enabled = title.isNotBlank(), icon = R.drawable.lc_pencil)
            Gap(8)
            NvButton("Duplicar pestaña", { vm.duplicateTableTab(tab); tabMenu = null }, Modifier.fillMaxWidth(), kind = BtnKind.Secondary, icon = R.drawable.lc_copy)
            Gap(8)
            NvButton("Cerrar pestaña", { vm.closeTableTab(tab); tabMenu = null }, Modifier.fillMaxWidth(), kind = BtnKind.Ghost, icon = R.drawable.lc_x)
        }
    }

    if (pickNewTab && d != null) {
        var q by remember { mutableStateOf("") }
        val list = remember(d.allTablesCache, d.tables, q) {
            val base = d.allTablesCache.ifEmpty { d.tables }
            val term = q.trim().lowercase()
            if (term.isEmpty()) base.take(30)
            else base.filter { it.name.lowercase().contains(term) || it.schema.lowercase().contains(term) }.take(30)
        }
        NvSheet("Abrir tabla en pestaña", { pickNewTab = false }) {
            NvField(q, { q = it }, placeholder = "Buscar tabla", leading = R.drawable.lc_search)
            Gap(12)
            Column(Modifier.fillMaxWidth().nvCard(c)) {
                list.forEachIndexed { idx, item ->
                    if (idx > 0) Divider(Modifier.padding(start = 52.dp))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .clickable {
                                pickNewTab = false
                                vm.openTable(item, forceNewTab = true)
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NvIcon(kindIcon(item.kind), kindColor(item.kind, c), 18.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = Nv.t.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(item.schema, style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        NvIcon(R.drawable.lc_plus, c.text3, 16.dp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TableTabStrip(
    vm: AppViewModel,
    d: com.pgslate.android.DbState,
    onMenu: (TableState) -> Unit,
    onNewTab: () -> Unit,
) {
    val c = Nv.c
    val list = rememberLazyListState()
    LaunchedEffect(d.activeTableTab, d.tableTabs.size) {
        val i = d.activeTableTab
        if (i in d.tableTabs.indices) {
            val vis = list.layoutInfo.visibleItemsInfo
            if (vis.none { it.index == i && it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset }) {
                list.animateScrollToItem(i)
            }
        }
    }
    LazyRow(
        state = list,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
    ) {
        items(d.tableTabs, key = { it.tabId }) { tab ->
            val i = d.tableTabs.indexOf(tab)
            val on = i == d.activeTableTab
            val bg by animateColorAsState(if (on) c.accent.copy(alpha = .16f) else c.cardOnBg(), label = "ttabbg")
            val line by animateColorAsState(if (on) c.accent.copy(alpha = .5f) else c.line, label = "ttabline")
            val label = if (tab.filters.isNotEmpty()) "${tab.title} (${tab.filters.size})" else tab.title
            Row(
                Modifier.animateItem().heightIn(min = 34.dp)
                    .clip(com.pgslate.android.ui.components.Pill)
                    .background(bg)
                    .border(1.dp, line, com.pgslate.android.ui.components.Pill)
                    .combinedClickable(
                        onClickLabel = "Cambiar pestaña", onClick = { vm.selectTableTab(i) },
                        onLongClickLabel = "Renombrar o cerrar", onLongClick = { onMenu(tab) },
                    )
                    .padding(start = 12.dp, end = if (on) 2.dp else 12.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tab.loading) {
                    Spinner(Modifier.size(12.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    label,
                    style = Nv.t.small.copy(fontSize = Nv.t.label.fontSize),
                    color = if (on) c.accentText else c.text2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 170.dp),
                )
                if (on) Box(
                    Modifier.size(30.dp).clip(CircleShape)
                        .clickable(onClickLabel = "Cerrar pestaña") { vm.closeTableTab(tab) },
                    contentAlignment = Alignment.Center,
                ) {
                    NvIcon(R.drawable.lc_x, c.accentText, 14.dp, contentDescription = "Cerrar ${tab.title}")
                }
            }
        }
        item(key = "+") {
            Box(
                Modifier.animateItem().size(34.dp).clip(CircleShape)
                    .clickable(onClickLabel = "Abrir tabla en pestaña") { onNewTab() },
                contentAlignment = Alignment.Center,
            ) {
                NvIcon(R.drawable.lc_plus, c.text2, 18.dp, contentDescription = "Abrir tabla en pestaña")
            }
        }
    }
}

/** Confirmación + ejecución de DDL, con el error explicado si falla. */
@Composable
fun DdlConfirm(
    vm: AppViewModel, title: String, body: String, sql: List<String>, confirm: String, ok: String, onDone: () -> Unit,
    reload: Boolean = true, onSuccess: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var err by remember { mutableStateOf<Explained?>(null) }
    var busy by remember { mutableStateOf(false) }
    NvSheet(title, onDone) {
        Text(body, style = Nv.t.body, color = Nv.c.text2)
        Gap(14)
        SqlPreview(sql.joinToString("\n"))
        err?.let { Gap(14); ErrorCard(it, sql.joinToString("\n")) }
        Gap(20)
        NvButton(confirm, {
            busy = true
            scope.launch {
                err = vm.runDdl(sql, ok, reload)
                busy = false
                if (err == null) { onDone(); onSuccess() }
            }
        }, Modifier.fillMaxWidth(), kind = BtnKind.Danger, loading = busy, icon = R.drawable.lc_trash_2)
        Gap(8)
        NvButton("Cancelar", onDone, Modifier.fillMaxWidth(), kind = BtnKind.Ghost)
    }
}

@Composable
private fun FilterChips(vm: AppViewModel, ts: TableState, onFilter: (com.pgslate.android.db.Filter?) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        modifier = modifier,
    ) {
        // Tocar un filtro lo edita; la X lo quita.
        items(ts.filters.toList(), key = { it.toString() }) { f ->
            val col = ts.detail?.columns?.firstOrNull { it.name == f.column }
            NvChip(
                f.column + " " + opLabel(f.op, col) + if (f.op.needsValue) " " + f.value else "", true, { onFilter(f) },
                Modifier.animateItem(), onRemove = { vm.removeFilter(f) },
            )
        }
        ts.sort?.let { s -> item { NvChip("${s.column} ${if (s.asc) "ascendente" else "descendente"}", true, { vm.toggleSort(s.column) },
            icon = if (s.asc) R.drawable.lc_arrow_up else R.drawable.lc_arrow_down, onRemove = { ts.sort = null; vm.refreshPage(ts) }) } }
        if (ts.filters.isNotEmpty()) item(key = "add") {
            NvChip("Filtro", false, { onFilter(null) }, Modifier.animateItem(), icon = R.drawable.lc_plus)
        }
        if (ts.filters.size >= 2) item(key = "clear") {
            NvChip("Quitar todos", false, { vm.clearFilters() }, Modifier.animateItem(), icon = R.drawable.lc_x)
        }
    }
}

@Composable
private fun DataPane(vm: AppViewModel, ts: TableState, onRow: (Int) -> Unit, onFilter: (com.pgslate.android.db.Filter?) -> Unit, onPk: (String) -> Unit, compact: Boolean = false, onAdd: (() -> Unit)? = null) {
    val c = Nv.c
    val clipboard = LocalClipboardManager.current
    val page = ts.page
    Column(Modifier.fillMaxSize()) {
        // Solo ocupa una fila cuando hay filtros u orden que mostrar; el botón vive en la barra superior.
        androidx.compose.animation.AnimatedVisibility(!compact && (ts.filters.isNotEmpty() || ts.sort != null)) {
            FilterChips(vm, ts, onFilter, Modifier.padding(bottom = 10.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
            val err = ts.error
            when {
                err != null -> Column { ErrorCard(err, onRetry = { vm.reloadTable(ts) }) }
                // La cuadrícula espera a que la pantalla termine de entrar: armarla a media animación la traba.
                page == null || !com.pgslate.android.LocalScreenSettled.current -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
                else -> {
                    val detail = ts.detail
                    val skip = if (ts.hasCtid) 1 else 0
                    val cols = page.columns.drop(skip).map { rc ->
                        val ci = detail?.columns?.firstOrNull { it.name == rc.name }
                        GridColumn(rc.name, ci?.type ?: rc.type, ci?.isPk == true, ci?.fk != null)
                    }
                    val rows = if (skip == 0) page.rows else remember(page) { page.rows.map { it.copyOfRange(1, it.size) } }
                    Box(Modifier.fillMaxSize().nvCard(c, shape = com.pgslate.android.ui.components.R8, elevated = false)) {
                        if (rows.isEmpty()) EmptyState(
                            R.drawable.lc_rows_3,
                            when { ts.search.isNotBlank() -> "Nada coincide con «${ts.search.trim()}»"; ts.filters.isEmpty() -> "La tabla está vacía"; else -> "Ningún registro coincide" },
                            when { ts.search.isNotBlank() -> "Prueba con menos letras o con otra palabra."; ts.filters.isEmpty() -> "Agrega la primera fila con el botón Fila."; else -> "Quita o cambia algún filtro." },
                        ) else DataGrid(
                            cols, rows, sort = ts.sort, onSort = { vm.toggleSort(it) }, onPkClick = onPk, onRowClick = onRow,
                            rowKeys = remember(page, detail) {
                                // Identidad de fila: llave primaria, o ctid si no tiene. Si se repite, sin animación.
                                val pkIdx = detail?.pkColumns?.mapNotNull { pk -> page.columns.indexOfFirst { it.name == pk.name }.takeIf { it >= 0 } }.orEmpty()
                                val keys = when {
                                    skip == 1 -> page.rows.map { it[0] ?: "" }
                                    pkIdx.isNotEmpty() -> page.rows.map { r -> pkIdx.joinToString("\u0001") { r[it] ?: "" } }
                                    else -> null
                                }
                                keys?.takeIf { it.toSet().size == it.size }
                            },
                            onCellClick = { r, ci ->
                                val fk = detail?.columns?.firstOrNull { it.name == cols[ci].name }?.fk
                                val v = rows.getOrNull(r)?.getOrNull(ci)
                                if (fk != null && v != null) { vm.openRecord(fk, v); true } else false
                            },
                            onCopy = { clipboard.setText(AnnotatedString(it)); vm.copied() },
                            contentPadding = PaddingValues(bottom = if (compact) 0.dp else 72.dp),
                        )
                        if (ts.loading) Box(Modifier.align(Alignment.TopEnd).padding(14.dp)) { Spinner() }
                    }
                }
            }
        }
        // Paginación
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, end = if (compact) 16.dp else 120.dp, top = if (compact) 4.dp else 6.dp, bottom = if (compact) 4.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val n = page?.rows?.size ?: 0
            NvIconButton(R.drawable.lc_chevron_left, "Página anterior", { vm.page(-1) }, enabled = ts.offset > 0, filled = true)
            Spacer(Modifier.width(6.dp))
            NvIconButton(R.drawable.lc_chevron_right, "Página siguiente", { vm.page(1) }, enabled = n >= PgSession.PAGE, filled = true)
            Spacer(Modifier.width(12.dp))
            Text(
                if (n == 0) "Sin filas" else "${(ts.offset + 1).miles()}–${(ts.offset + n).miles()}" +
                    (ts.total?.let { " de ${if (ts.totalExact) "" else "≈ "}${it.miles()}" } ?: ""),
                style = Nv.t.label, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            if (compact && onAdd != null) NvButton("Fila", onAdd, icon = R.drawable.lc_plus, compact = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StructurePane(vm: AppViewModel, ts: TableState, onColumn: (ColumnInfo?) -> Unit, onConstraint: (ConstraintInfo) -> Unit, onPk: (String) -> Unit) {
    val c = Nv.c
    val d = ts.detail
    val editable = ts.info.kind.editable
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp)) {
        if (d == null) { item { ts.error?.let { ErrorCard(it) } ?: Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { Spinner() } }; return@LazyColumn }
        item {
            SectionTitle("${d.columns.size} columnas") {
                if (editable) NvButton("Columna", { onColumn(null) }, kind = BtnKind.Secondary, compact = true, icon = R.drawable.lc_plus)
            }
            Column(Modifier.fillMaxWidth().nvCard(c)) {
                d.columns.forEachIndexed { i, col ->
                    if (i > 0) Divider()
                    Column(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .then(if (editable) Modifier.clickable(onClickLabel = "Editar columna") { onColumn(col) } else Modifier)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(col.name, style = Nv.t.title, color = c.text, modifier = Modifier.widthIn(max = 200.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(8.dp))
                            Text(col.type, style = Nv.t.cell, color = c.text2, modifier = Modifier.nvSunken(c, R8).padding(horizontal = 7.dp, vertical = 2.dp))
                            Spacer(Modifier.weight(1f))
                            if (editable) NvIcon(R.drawable.lc_chevron_right, c.text3, 16.dp)
                        }
                        val tags = buildList {
                            if (col.isPk) add(Triple(R.drawable.lc_key_round, "Llave primaria", c.warn))
                            col.fk?.let { add(Triple(R.drawable.lc_link, "→ ${it.table}.${it.column}", c.info)) }
                            if (col.identity) add(Triple(R.drawable.lc_hash, "Autonumérico", c.accentText))
                            if (col.notNull && !col.isPk) add(Triple(R.drawable.lc_circle_check, "Obligatoria", c.text2))
                        }
                        if (tags.isNotEmpty() || col.default != null) {
                            Gap(6)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                tags.forEach { (ic, label, color) ->
                                    val isPkTag = ic == R.drawable.lc_key_round
                                    Row(
                                        Modifier.then(if (isPkTag) Modifier.clickable(onClickLabel = "Ver dónde se usa ${col.name}") { onPk(col.name) } else Modifier),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        NvIcon(ic, color, 14.dp); Spacer(Modifier.width(4.dp))
                                        Text(if (isPkTag) "$label · ver usos" else label, style = Nv.t.small, color = color)
                                    }
                                }
                                if (col.default != null && !col.identity) Text("Por defecto: ${col.default}", style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        col.comment?.let { Gap(4); Text(it, style = Nv.t.small, color = c.text3) }
                    }
                }
            }
        }
        val shown = d.constraints.filter { it.type != 'n' }
        if (shown.isNotEmpty()) item {
            Gap(20)
            SectionTitle("Restricciones")
            Column(Modifier.fillMaxWidth().nvCard(c)) {
                shown.forEachIndexed { i, con ->
                    if (i > 0) Divider()
                    Column(
                        Modifier.fillMaxWidth().then(if (editable) Modifier.clickable { onConstraint(con) } else Modifier)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(con.typeLabel, style = Nv.t.label, color = c.text2, modifier = Modifier.weight(1f))
                            Text(con.name, style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Gap(4)
                        Text(con.definition, style = Nv.t.cell, color = c.text)
                    }
                }
            }
        }
        if (!editable) item {
            Gap(16)
            Text("Las vistas se definen con una consulta; su estructura se cambia desde el editor SQL.", style = Nv.t.small, color = c.text3)
        }

    }
}

@Composable
private fun IndexesPane(ts: TableState, onNew: () -> Unit, onIndex: (IndexInfo) -> Unit) {
    val c = Nv.c
    val d = ts.detail
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 40.dp)) {
        if (d == null) { item { Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { Spinner() } }; return@LazyColumn }
        item {
            SectionTitle(if (d.indexes.isEmpty()) "Sin índices" else "${d.indexes.size} ${if (d.indexes.size == 1) "índice" else "índices"}") {
                if (ts.info.kind.editable || ts.info.kind == com.pgslate.android.db.RelKind.MatView)
                    NvButton("Índice", onNew, kind = BtnKind.Secondary, compact = true, icon = R.drawable.lc_plus)
            }
            if (d.indexes.isEmpty()) {
                Text("Un índice hace más rápidas las búsquedas y los filtros sobre las columnas que lo forman.", style = Nv.t.body, color = c.text2)
            } else Column(Modifier.fillMaxWidth().nvCard(c)) {
                d.indexes.forEachIndexed { i, idx ->
                    if (i > 0) Divider()
                    Column(
                        Modifier.fillMaxWidth().then(if (!idx.primary) Modifier.clickable(onClickLabel = "Eliminar índice") { onIndex(idx) } else Modifier)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(idx.name, style = Nv.t.title, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(idx.sizeBytes.bytes(), style = Nv.t.small, color = c.text3)
                        }
                        if (idx.primary || idx.unique) {
                            Gap(4)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                NvIcon(if (idx.primary) R.drawable.lc_key_round else R.drawable.lc_circle_check, if (idx.primary) c.warn else c.accentText, 14.dp)
                                Spacer(Modifier.width(4.dp))
                                Text(if (idx.primary) "Llave primaria" else "Único", style = Nv.t.small, color = if (idx.primary) c.warn else c.accentText)
                            }
                        }
                        Gap(6)
                        Text(idx.definition.substringAfter(" USING "), style = Nv.t.cell, color = c.text2)
                    }
                }
            }
        }
    }
}



/** Barra para buscar en todas las columnas: espera a que dejes de escribir y pregunta al servidor. */
@Composable
private fun DataSearchBar(vm: AppViewModel, ts: TableState) {
    val c = Nv.c
    var text by remember { mutableStateOf(ts.search) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(text) {
        kotlinx.coroutines.delay(320)
        vm.setSearch(ts, text)
    }
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
        NvField(
            text, { text = it },
            modifier = Modifier.focusRequester(focus),
            placeholder = "Buscar en todas las columnas", leading = R.drawable.lc_search,
            keyboard = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search, autoCorrectEnabled = false),
            trailing = if (text.isNotEmpty()) ({ NvIconButton(R.drawable.lc_x, "Borrar búsqueda", { text = "" }, tint = c.text3) }) else null,
        )
    }
}

/** Hoja que explora el grafo de relaciones multi-salto y valores conectados desde [column]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PkRefsSheet(vm: AppViewModel, ts: TableState, column: String, initialValue: String? = null, onDismiss: () -> Unit) {
    val c = Nv.c
    val db = vm.db
    var probeInput by remember(ts.info, column, initialValue) { mutableStateOf(initialValue.orEmpty()) }
    var activeValue by remember(ts.info, column, initialValue) { mutableStateOf(initialValue?.takeIf { it.isNotBlank() }) }
    var search by remember(ts.info, column) { mutableStateOf("") }
    var showEmpty by remember(ts.info, column, activeValue) { mutableStateOf(false) }
    var loading by remember(ts.info, column, activeValue) { mutableStateOf(true) }
    var data by remember(ts.info, column, activeValue) { mutableStateOf<RelationExploreResponse?>(null) }
    var error by remember(ts.info, column, activeValue) { mutableStateOf<Explained?>(null) }

    LaunchedEffect(ts.info, column, activeValue) {
        loading = true
        error = null
        val d = db ?: return@LaunchedEffect
        runCatching { d.session.exploreRelations(ts.info.schema, ts.info.name, column, activeValue, maxDepth = 3) }
            .onSuccess { data = it }
            .onFailure { error = com.pgslate.android.errors.ErrorExplainer.explain(it) }
        loading = false
    }

    val hasValue = !activeValue.isNullOrBlank()
    val summarySuffix = data?.originSummary?.let { " · $it" }.orEmpty()
    val subtitleText = buildString {
        append(if (ts.info.schema == "public") ts.info.name else "${ts.info.schema}.${ts.info.name}")
        append(".").append(column)
        if (hasValue) append(" = $activeValue")
        append(summarySuffix)
    }

    fun submitProbe() {
        activeValue = probeInput.trim().takeIf { it.isNotEmpty() }
    }

    NvSheet("Explorador de relaciones", onDismiss, subtitle = subtitleText, dragOnlyFromHeader = true) {
        NvField(
            search,
            { search = it },
            placeholder = "Filtrar tabla, columna o ruta...",
            leading = R.drawable.lc_search,
            trailing = if (search.isNotEmpty()) ({ NvIconButton(R.drawable.lc_x, "Limpiar", { search = "" }, tint = c.text3) }) else null,
        )
        Gap(8)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NvField(
                probeInput,
                { probeInput = it },
                modifier = Modifier.weight(1f),
                placeholder = "Valor de $column (ej. ID)...",
                mono = true,
                leading = R.drawable.lc_key_round,
                keyboard = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                actions = KeyboardActions(onSearch = { submitProbe() }),
                trailing = if (hasValue) ({
                    NvIconButton(R.drawable.lc_x, "Quitar valor", { probeInput = ""; activeValue = null }, tint = c.text3)
                }) else null,
            )
            NvButton("Rastrear", { submitProbe() }, icon = R.drawable.lc_list_tree)
        }
        Gap(14)

        when {
            loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { Spinner() }
            error != null -> ErrorCard(error!!)
            else -> {
                val all = data?.nodes.orEmpty()
                if (all.isEmpty()) {
                    EmptyState(
                        R.drawable.lc_list_tree,
                        "Sin relaciones conectadas",
                        "Ninguna otra tabla tiene llaves foráneas conectadas con «$column».",
                    )
                } else {
                    val q = search.trim().lowercase()
                    fun matchesSelf(n: RelationNode): Boolean = q.isEmpty() ||
                        n.table.contains(q, true) || n.schema.contains(q, true) ||
                        n.column.contains(q, true) || n.pathLabel.contains(q, true) ||
                        (n.viaTable?.contains(q, true) == true) ||
                        n.previews.any { it.label.contains(q, true) }

                    val rawByParent = all.filter { it.parentId != null }.groupBy { it.parentId!! }
                    fun matchesTree(n: RelationNode): Boolean = matchesSelf(n) || rawByParent[n.id].orEmpty().any { matchesTree(it) }

                    val visibleByParent = rawByParent.mapValues { (_, list) ->
                        list.filter { matchesTree(it) }.sortedWith(compareByDescending<RelationNode> { it.count ?: -1L }.thenBy { it.depth })
                    }
                    val roots = all.filter { it.parentId == null && matchesTree(it) }
                    val emptyRoots = if (hasValue) roots.filter { it.count == 0L } else emptyList()
                    val activeIncoming = roots.filter { it.direction != "outgoing" && (!hasValue || it.count != 0L) }
                        .sortedWith(compareByDescending<RelationNode> { it.count ?: -1L }.thenBy { it.table })
                    val activeOutgoing = roots.filter { it.direction == "outgoing" && (!hasValue || it.count != 0L) }
                        .sortedWith(compareByDescending<RelationNode> { it.count ?: -1L }.thenBy { it.table })

                    if (activeIncoming.isNotEmpty()) {
                        SectionTitle(if (hasValue) "Donde aparece y entidades conectadas" else "Donde se usa y entidades conectadas")
                        Gap(6)
                        Column(Modifier.fillMaxWidth().nvCard(c)) {
                            activeIncoming.forEachIndexed { i, node ->
                                if (i > 0) Divider(Modifier.padding(start = 42.dp))
                                PkNodeTreeCard(vm, node, visibleByParent, hasValue, 0, onDismiss)
                            }
                        }
                    }

                    if (activeOutgoing.isNotEmpty()) {
                        Gap(14)
                        SectionTitle("Referencias salientes de esta tabla")
                        Gap(6)
                        Column(Modifier.fillMaxWidth().nvCard(c)) {
                            activeOutgoing.forEachIndexed { i, node ->
                                if (i > 0) Divider(Modifier.padding(start = 42.dp))
                                PkNodeTreeCard(vm, node, visibleByParent, hasValue, 0, onDismiss)
                            }
                        }
                    }

                    if (hasValue && activeIncoming.isEmpty() && activeOutgoing.isEmpty()) {
                        EmptyState(
                            R.drawable.lc_search,
                            "Sin coincidencias",
                            if (q.isNotEmpty()) "Ninguna relación coincide con ese filtro." else "No hay filas conectadas para $column = $activeValue.",
                        )
                    }

                    if (hasValue && emptyRoots.isNotEmpty()) {
                        Gap(12)
                        Row(
                            Modifier.fillMaxWidth().clip(R8).clickable { showEmpty = !showEmpty }.padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Sin coincidencias para este valor (${emptyRoots.size})",
                                style = Nv.t.small, color = c.text3, modifier = Modifier.weight(1f),
                            )
                            NvIcon(if (showEmpty) R.drawable.lc_chevron_up else R.drawable.lc_chevron_down, c.text3, 15.dp)
                        }
                        if (showEmpty) {
                            Column(Modifier.fillMaxWidth().nvCard(c)) {
                                emptyRoots.forEachIndexed { i, node ->
                                    if (i > 0) Divider(Modifier.padding(start = 42.dp))
                                    PkNodeTreeCard(vm, node, visibleByParent, hasValue, 0, onDismiss)
                                }
                            }
                        }
                    }
                }
            }
        }
        Gap(8)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PkNodeTreeCard(
    vm: AppViewModel,
    node: RelationNode,
    visibleByParent: Map<String, List<RelationNode>>,
    hasValue: Boolean,
    indent: Int,
    onDismiss: () -> Unit,
) {
    val c = Nv.c
    val isEmpty = hasValue && node.count == 0L
    val targetName = if (node.schema == "public") node.table else "${node.schema}.${node.table}"
    val kids = visibleByParent[node.id].orEmpty().filter { !hasValue || it.count != 0L }
    Column(Modifier.fillMaxWidth().padding(start = (indent * 16).dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 58.dp)
                .let { m ->
                    if (!isEmpty) m.clickable { onDismiss(); vm.openRelationNode(node, hasValue) } else m
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NvIcon(
                if (indent > 0) R.drawable.lc_link else R.drawable.lc_table_2,
                when {
                    isEmpty -> c.text3
                    indent > 0 -> c.info
                    else -> c.accentText
                },
                17.dp,
            )
            Column(Modifier.weight(1f)) {
                Text(targetName, style = Nv.t.title, color = if (isEmpty) c.text2 else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(node.pathLabel, style = Nv.t.small, color = c.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                when {
                    !hasValue -> if (node.estRows > 0) "~${node.estRows.miles()}" else "Salto ${node.depth}"
                    node.count == null -> "…"
                    node.count == 0L -> "0"
                    node.count > 5000L -> "5,000+"
                    node.count == 1L -> "1 fila"
                    else -> "${node.count.miles()} filas"
                },
                style = Nv.t.label,
                color = if (isEmpty) c.text3 else c.accentText,
            )
            if (!isEmpty) NvIcon(R.drawable.lc_chevron_right, c.text3, 15.dp)
        }
        if (hasValue && node.previews.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth().padding(start = 40.dp, end = 14.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                node.previews.forEach { p ->
                    val label = if (p.pkValue != null) "#${p.pkValue} · ${p.label}" else p.label
                    NvChip(label, selected = false, onClick = { onDismiss(); vm.openRelationPreview(node, p) })
                }
            }
        }
        kids.forEach { child ->
            Divider(Modifier.padding(start = 32.dp))
            PkNodeTreeCard(vm, child, visibleByParent, hasValue, (indent + 1).coerceAtMost(2), onDismiss)
        }
    }
}
