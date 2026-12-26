package com.pgslate.android.ui.screens

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.pgslate.android.AppViewModel
import com.pgslate.android.DbState
import com.pgslate.android.R
import com.pgslate.android.db.Sql
import com.pgslate.android.ui.components.BtnKind
import com.pgslate.android.ui.components.DataGrid
import com.pgslate.android.ui.components.ErrorCard
import com.pgslate.android.ui.components.Gap
import com.pgslate.android.ui.components.GridColumn
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvCard
import com.pgslate.android.ui.components.NvChip
import com.pgslate.android.ui.components.NvField
import com.pgslate.android.ui.components.NvIconButton
import com.pgslate.android.ui.components.NvSheet
import com.pgslate.android.ui.components.Spinner
import com.pgslate.android.ui.components.SqlHighlighter
import com.pgslate.android.ui.components.miles
import com.pgslate.android.ui.components.nvCard
import com.pgslate.android.ui.components.cardOnBg
import com.pgslate.android.ui.theme.Nv
import com.pgslate.android.i18n.tr


@Composable
fun SqlTab(vm: AppViewModel, d: DbState) {
    val c = Nv.c
    val highlighter = remember(c) { SqlHighlighter(c) }
    var saving by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    // Sugerencias según dónde está el cursor o lo que está seleccionado (doble toque para reemplazar).
    val usageSnapshot = vm.tableUsage.toMap()
    val frequentTables = remember(d.profile.id, d.name, usageSnapshot) {
        val prefix = "${d.profile.id}|${d.name}|"
        usageSnapshot.entries
            .filter { it.key.startsWith(prefix) && it.value.count > 0 }
            .sortedWith(compareByDescending<Map.Entry<String, com.pgslate.android.data.TableUsage>> { it.value.count }.thenByDescending { it.value.lastUsed })
            .mapNotNull { entry ->
                val parts = entry.key.removePrefix(prefix).split('|', limit = 2)
                if (parts.size != 2) null else if (parts[0] == "public") parts[1] else "${parts[0]}.${parts[1]}"
            }
    }
    val schema = remember(d.completions, d.fks, frequentTables) {
        com.pgslate.android.util.SqlAssist.Schema(d.completions, d.fks, frequentTables)
    }
    var values by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    val sel = d.query.selection
    val first = remember(d.query.text, sel, schema) {
        if (sel.collapsed) com.pgslate.android.util.SqlAssist.suggest(d.query.text, sel.start, schema, null)
        else com.pgslate.android.util.SqlAssist.suggestSelection(d.query.text, sel.min, sel.max, schema, null)
    }
    val target = first.valueTarget
    androidx.compose.runtime.LaunchedEffect(target?.key) {
        if (target != null && values?.first != target.key) values = target.key to vm.columnValues(target.table, target.column)
    }
    val assist = remember(first, values, sel) {
        val v = values?.takeIf { it.first == target?.key }?.second
        if (target == null || v == null) first
        else if (sel.collapsed) com.pgslate.android.util.SqlAssist.suggest(d.query.text, sel.start, schema, v)
        else com.pgslate.android.util.SqlAssist.suggestSelection(d.query.text, sel.min, sel.max, schema, v)
    }
    // Con el editor vacío se ven las plantillas.
    val suggestions = if (d.query.text.isBlank()) emptyList() else assist.items
    val selectedText = if (!sel.collapsed) d.query.text.substring(sel.min, sel.max).trim() else ""
    val hasSelection = selectedText.any { it.isWhitespace() }

    var tabMenu by remember { mutableStateOf<com.pgslate.android.SqlDoc?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // Las pestañas solo se ven cuando hay más de una: con una sola, el editor queda como siempre.
        androidx.compose.animation.AnimatedVisibility(
            d.docs.size > 1,
            enter = androidx.compose.animation.expandVertically(com.pgslate.android.ui.components.springLarge()) + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.shrinkVertically(com.pgslate.android.ui.components.springLarge()) + androidx.compose.animation.fadeOut(),
        ) {
            SqlTabStrip(vm, d, onMenu = { tabMenu = it })
        }
        Box(
            Modifier.fillMaxWidth().nvCard(c).padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            BasicTextField(
                value = d.query,
                onValueChange = { d.query = it },
                textStyle = Nv.t.code.copy(color = c.text),
                cursorBrush = SolidColor(c.accent),
                visualTransformation = highlighter,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp).semantics { contentDescription = tr("Editor SQL", "SQL Editor") },
                decorationBox = { inner ->
                    Box {
                        if (d.query.text.isEmpty()) Text(tr("Escribe tu consulta…\nSELECT * FROM ${d.tables.firstOrNull()?.name ?: "tabla"};", "Write your query…\nSELECT * FROM ${d.tables.firstOrNull()?.name ?: "table"};"), style = Nv.t.code, color = c.text3)
                        inner()
                    }
                },
            )
        }
        Gap(10)
        // Autocompletado o plantillas, según haya algo escrito.
        if (suggestions.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(suggestions, key = { it.kind.name + it.label }) { s ->
                    NvChip(
                        s.label, false, {
                            val (t, at) = com.pgslate.android.util.SqlAssist.apply(d.query.text, sel.start, s, assist)
                            d.query = TextFieldValue(t, TextRange(at))
                        }, mono = true,
                        modifier = Modifier.animateItem(),
                        icon = when (s.kind) {
                            com.pgslate.android.util.SqlAssist.Kind.Table -> R.drawable.lc_table_2
                            com.pgslate.android.util.SqlAssist.Kind.Column -> R.drawable.lc_columns_3
                            com.pgslate.android.util.SqlAssist.Kind.Value -> R.drawable.lc_type
                            com.pgslate.android.util.SqlAssist.Kind.Snippet -> R.drawable.lc_wand_sparkles
                            else -> null
                        },
                    )
                }
            }
            Gap(10)
        } else if (d.query.text.isBlank()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(templates(d)) { (label, sql) -> NvChip(label, false, { d.query = TextFieldValue(sql, TextRange(sql.length)) }, icon = R.drawable.lc_file_code) }
            }
            Gap(10)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (d.running) NvButton(tr("Detener", "Stop"), { vm.cancelSql() }, Modifier.weight(1f), kind = BtnKind.Danger, icon = R.drawable.lc_square)
            else NvButton(if (hasSelection) tr("Ejecutar selección", "Run selection") else tr("Ejecutar", "Run"), { vm.runSql() }, Modifier.weight(1f),
                icon = R.drawable.lc_play, enabled = d.query.text.isNotBlank())
            Spacer(Modifier.width(8.dp))
            NvIconButton(R.drawable.lc_bookmark, tr("Guardar consulta", "Save query"), { saving = true }, filled = true, size = 48.dp, enabled = d.query.text.isNotBlank())
            if (d.docs.size == 1) {
                Spacer(Modifier.width(8.dp))
                NvIconButton(R.drawable.lc_plus, tr("Nueva pestaña", "New tab"), { vm.newTab() }, filled = true, size = 48.dp)
            }
            Spacer(Modifier.width(8.dp))
            NvIconButton(R.drawable.lc_eraser, tr("Limpiar editor", "Clear editor"), { d.query = TextFieldValue(""); d.result = null; d.sqlError = null }, filled = true, size = 48.dp, enabled = d.query.text.isNotEmpty())
        }
        Gap(14)

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val r = d.result
            val err = d.sqlError
            when {
                d.running -> Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(); Spacer(Modifier.width(12.dp)); Text(tr("Ejecutando…", "Running…"), style = Nv.t.body, color = c.text2)
                }
                err != null -> Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = com.pgslate.android.ui.components.LocalBottomSpace.current + 24.dp)) {
                    ErrorCard(err, d.ranSql, onSuggestion = { vm.applySuggestion(it) })
                }
                r != null && r.hasRows -> Column(Modifier.fillMaxSize()) {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    Row(Modifier.padding(start = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${r.rows.size.miles()} ${if (r.rows.size == 1) tr("fila", "row") else tr("filas", "rows")} · ${r.millis} ms" +
                                if (r.truncated) tr(" · se muestran las primeras ${r.rows.size.miles()}", " · showing first ${r.rows.size.miles()}") else "",
                            style = Nv.t.label, color = c.text2, modifier = Modifier.weight(1f),
                        )
                        NvIconButton(R.drawable.lc_share_2, tr("Exportar a CSV", "Export to CSV"), { com.pgslate.android.data.Csv.share(ctx, r, "query") }, tint = c.text2)
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().nvCard(c, shape = com.pgslate.android.ui.components.R8, elevated = false)) {
                        DataGrid(
                            r.columns.map { GridColumn(it.name, it.type) }, r.rows,
                            onCopy = { clipboard.setText(AnnotatedString(it)); vm.copied() },
                            contentPadding = PaddingValues(bottom = com.pgslate.android.ui.components.LocalBottomSpace.current + 16.dp),
                        )
                    }
                }
                r != null -> Column {
                    NvCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.pgslate.android.ui.components.NvIcon(R.drawable.lc_circle_check, c.ok, 20.dp); Spacer(Modifier.width(10.dp))
                            Text(
                                when {
                                    r.updateCount > 0 -> "${r.updateCount.miles()} ${if (r.updateCount == 1) tr("fila afectada", "row affected") else tr("filas afectadas", "rows affected")}"
                                    r.statements > 1 -> tr("${r.statements} sentencias ejecutadas", "${r.statements} statements executed")
                                    else -> tr("Listo", "Done")
                                } + " · ${r.millis} ms",
                                style = Nv.t.title, color = c.text,
                            )
                        }
                        r.notices.forEach { Gap(8); Text(it, style = Nv.t.small, color = c.text2) }
                    }
                }
                else -> Text(
                    tr(
                        "Toca una plantilla o escribe SQL. Mientras escribes aparecen tus tablas y columnas para completarlas.",
                        "Tap a template or type SQL. Tables and columns appear as you type for autocomplete.",
                    ),
                    style = Nv.t.small, color = c.text3, modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }

    tabMenu?.let { doc ->
        var title by remember(doc) { mutableStateOf(doc.title) }
        NvSheet(tr("Pestaña", "Tab"), { tabMenu = null }) {
            NvField(title, { title = it }, label = tr("Nombre", "Name"), placeholder = tr("Consulta", "Query"))
            Gap(16)
            NvButton(tr("Guardar nombre", "Save name"), { vm.renameTab(doc, title); tabMenu = null }, Modifier.fillMaxWidth(), enabled = title.isNotBlank(), icon = R.drawable.lc_pencil)
            Gap(8)
            NvButton(tr("Cerrar pestaña", "Close tab"), { vm.closeTab(doc); tabMenu = null }, Modifier.fillMaxWidth(), kind = BtnKind.Ghost, icon = R.drawable.lc_x)
        }
    }

    if (saving) {
        var title by remember { mutableStateOf("") }
        NvSheet(tr("Guardar consulta", "Save query"), { saving = false }) {
            NvField(title, { title = it }, label = tr("Nombre", "Name"), placeholder = tr("Ventas del mes", "Monthly sales"))
            Gap(16)
            NvButton(tr("Guardar", "Save"), { vm.saveCurrentQuery(title.ifBlank { d.query.text.trim().lineSequence().first().take(40) }); saving = false },
                Modifier.fillMaxWidth(), icon = R.drawable.lc_bookmark)
        }
    }
}

/** Plantillas para no tener que recordar la estructura de cada instrucción. */
private fun templates(d: DbState): List<Pair<String, String>> {
    val t = d.tables.firstOrNull { it.kind.editable } ?: d.tables.firstOrNull()
    val name = t?.let { Sql.table(it.schema, it.name) } ?: "tabla"
    val cols = t?.let { d.completions[it.name] }.orEmpty().map { Sql.ident(it) }
    val first = cols.firstOrNull() ?: "id"
    val rest = cols.drop(1).take(2).ifEmpty { listOf("columna") }
    return listOf(
        "Consultar" to "SELECT *\nFROM $name\nLIMIT 100;",
        "Filtrar" to "SELECT *\nFROM $name\nWHERE ${rest.first()} = ''\nORDER BY $first DESC\nLIMIT 100;",
        "Contar" to "SELECT count(*)\nFROM $name;",
        "Agrupar" to "SELECT ${rest.first()}, count(*)\nFROM $name\nGROUP BY ${rest.first()}\nORDER BY 2 DESC;",
        "Insertar" to "INSERT INTO $name (${rest.joinToString(", ")})\nVALUES (${rest.joinToString(", ") { "''" }});",
        "Actualizar" to "UPDATE $name\nSET ${rest.first()} = ''\nWHERE $first = 1;",
        "Borrar" to "DELETE FROM $name\nWHERE $first = 1;",
        "Unir tablas" to "SELECT a.*, b.*\nFROM $name a\nJOIN otra_tabla b ON b.${first.trim('"')}_id = a.$first\nLIMIT 100;",
    )
}

/**
 * Tira de pestañas del editor. La activa lleva su X para cerrarla; mantener presionada cualquiera
 * permite renombrarla. Al final, + abre otra.
 */
@androidx.compose.foundation.ExperimentalFoundationApi
@Composable
private fun SqlTabStripImpl(vm: AppViewModel, d: DbState, onMenu: (com.pgslate.android.SqlDoc) -> Unit) {
    val c = Nv.c
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    androidx.compose.runtime.LaunchedEffect(d.active, d.docs.size) {
        val i = d.active
        val vis = list.layoutInfo.visibleItemsInfo
        if (vis.none { it.index == i && it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset }) list.animateScrollToItem(i)
    }
    LazyRow(
        state = list,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
    ) {
        items(d.docs, key = { it.id }) { doc ->
            val i = d.docs.indexOf(doc)
            val on = i == d.active
            val bg by androidx.compose.animation.animateColorAsState(if (on) c.accent.copy(alpha = .16f) else c.cardOnBg(), label = "tabbg")
            val line by androidx.compose.animation.animateColorAsState(if (on) c.accent.copy(alpha = .5f) else c.line, label = "tabline")
            Row(
                Modifier.animateItem().height(34.dp)
                    .clip(com.pgslate.android.ui.components.Pill)
                    .background(bg)
                    .border(1.dp, line, com.pgslate.android.ui.components.Pill)
                    .combinedClickable(
                        onClickLabel = "Abrir pestaña", onClick = { vm.selectTab(i) },
                        onLongClickLabel = "Renombrar o cerrar", onLongClick = { onMenu(doc) },
                    )
                    .padding(start = 12.dp, end = if (on) 2.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (doc.running) { Spinner(Modifier.size(12.dp)); Spacer(Modifier.width(6.dp)) }
                Text(
                    doc.title, style = Nv.t.small.copy(fontSize = Nv.t.label.fontSize),
                    color = if (on) c.accentText else c.text2, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 160.dp),
                )
                if (on) Box(
                    Modifier.size(30.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .clickable(onClickLabel = "Cerrar pestaña") { vm.closeTab(doc) },
                    contentAlignment = Alignment.Center,
                ) { com.pgslate.android.ui.components.NvIcon(R.drawable.lc_x, c.accentText, 14.dp, contentDescription = "Cerrar ${doc.title}") }
            }
        }
        item(key = "+") {
            Box(
                Modifier.animateItem().size(34.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .clickable(onClickLabel = "Nueva pestaña") { vm.newTab() },
                contentAlignment = Alignment.Center,
            ) { com.pgslate.android.ui.components.NvIcon(R.drawable.lc_plus, c.text2, 18.dp, contentDescription = "Nueva pestaña") }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SqlTabStrip(vm: AppViewModel, d: DbState, onMenu: (com.pgslate.android.SqlDoc) -> Unit) = SqlTabStripImpl(vm, d, onMenu)
