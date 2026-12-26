package com.pgslate.android.ui.screens

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import com.pgslate.android.ui.components.NvIcon
import com.pgslate.android.ui.components.NvIconButton
import com.pgslate.android.ui.components.miles
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pgslate.android.AppViewModel
import com.pgslate.android.R
import com.pgslate.android.TableState
import com.pgslate.android.db.ColumnDraft
import com.pgslate.android.db.ColumnInfo
import com.pgslate.android.db.Ddl
import com.pgslate.android.db.Filter
import com.pgslate.android.db.FilterOp
import com.pgslate.android.db.FkTarget
import com.pgslate.android.db.RowSql
import com.pgslate.android.db.Sql
import com.pgslate.android.db.TYPE_OPTIONS
import com.pgslate.android.errors.ErrorExplainer
import com.pgslate.android.errors.Explained
import com.pgslate.android.ui.components.BtnKind
import com.pgslate.android.ui.components.ErrorCard
import com.pgslate.android.ui.components.Gap
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvChip
import com.pgslate.android.ui.components.NvField
import com.pgslate.android.ui.components.NvLink
import com.pgslate.android.ui.components.NvSegmented
import com.pgslate.android.ui.components.NvSheet
import com.pgslate.android.ui.components.NvSwitch
import com.pgslate.android.ui.components.SqlPreview
import com.pgslate.android.ui.theme.Nv
import kotlinx.coroutines.launch

private val TEXT_TYPES = setOf("text", "varchar", "bpchar", "char", "name", "citext")
private fun isTextType(c: ColumnInfo) = c.baseType in TEXT_TYPES
private fun isNumber(c: ColumnInfo) = Sql.isNumeric(c.type) || c.baseType in setOf("int2", "int4", "int8", "float4", "float8", "numeric")

private class FieldState(text: String, isNull: Boolean, useDefault: Boolean) {
    var text by mutableStateOf(text)
    var isNull by mutableStateOf(isNull)
    var useDefault by mutableStateOf(useDefault)
}

/** Ver, editar, agregar o borrar una fila con un formulario. */
@Composable
fun RowSheet(
    vm: AppViewModel,
    ts: TableState,
    index: Int?,
    onDismiss: () -> Unit,
    onInspectRelations: ((String, String?) -> Unit)? = null,
) {
    val c = Nv.c
    val detail = ts.detail ?: return
    val page = ts.page
    val raw = index?.let { page?.rows?.getOrNull(it) }
    val insert = raw == null
    val key = raw?.let { vm.rowKey(ts, it) }
    val editable = ts.info.kind.editable && (insert || key != null)
    val scope = rememberCoroutineScope()

    fun valueOf(col: ColumnInfo): String? {
        val i = page?.columns?.indexOfFirst { it.name == col.name } ?: -1
        return if (raw != null && i >= 0) raw[i] else null
    }

    val fields = remember(index) {
        mutableStateMapOf<String, FieldState>().apply {
            detail.columns.forEach { col ->
                val v = valueOf(col)
                put(col.name, FieldState(v ?: "", raw != null && v == null, insert && (col.identity || col.generated || col.default != null)))
            }
        }
    }
    var err by remember { mutableStateOf<Explained?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showSql by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var suggestions by remember(ts.info) { mutableStateOf<Map<String, List<String>>>(emptyMap()) }
    LaunchedEffect(ts.info) {
        val d = vm.db ?: return@LaunchedEffect
        suggestions = runCatching { d.session.columnSuggestions(ts.info.schema, ts.info.name) }
            .getOrDefault(emptyMap())
    }

    fun newValue(col: ColumnInfo): String? {
        val f = fields[col.name]!!
        if (f.isNull) return null
        if (f.text.isEmpty() && !isTextType(col)) return null
        return f.text
    }

    val stmt: RowSql.Stmt? = if (!editable) null else if (insert) {
        RowSql.insert(ts.info, detail.columns.filter { col -> !col.generated && !fields[col.name]!!.useDefault }.map { it to newValue(it) })
    } else {
        val changes = detail.columns.filter { !it.generated && newValue(it) != valueOf(it) }.map { it to newValue(it) }
        if (changes.isEmpty()) null else RowSql.update(ts.info, changes, key!!)
    }

    NvSheet(
        if (insert) "Nueva fila" else if (editable) "Editar fila" else "Fila",
        onDismiss,
        subtitle = ts.info.name + if (!insert && key?.cols?.isNotEmpty() == true) " · " + key.cols.zip(key.values).joinToString { "${it.first.name} = ${it.second}" } else "",
        dragOnlyFromHeader = true,
    ) {
        if (!editable && !insert) {
            Text(
                if (!ts.info.kind.editable) "Las vistas son de solo lectura." else "Esta tabla no tiene llave primaria; no se puede editar con seguridad.",
                style = Nv.t.small, color = c.text3, modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        detail.columns.forEach { col ->
            val f = fields[col.name]!!
            val fkVal = (if (f.isNull) null else f.text.takeIf { it.isNotBlank() } ?: valueOf(col)?.takeIf { !f.isNull })
                ?.takeIf { it.isNotBlank() }
            val typeHint = ErrorExplainer.spanishType(col.baseType) + if (col.notNull && !col.isPk && col.default == null && !col.identity) " · obligatoria" else ""
            when {
                col.generated -> ReadOnly(
                    col.name, valueOf(col) ?: "Se calcula sola", typeHint,
                    fkTable = col.fk?.table?.takeIf { fkVal != null },
                    onFkClick = if (col.fk != null && fkVal != null) ({ onDismiss(); vm.openRecord(col.fk, fkVal) }) else null,
                )
                !editable -> ReadOnly(
                    col.name, valueOf(col) ?: "NULL", typeHint,
                    fkTable = col.fk?.table?.takeIf { fkVal != null },
                    onFkClick = if (col.fk != null && fkVal != null) ({ onDismiss(); vm.openRecord(col.fk, fkVal) }) else null,
                )
                col.baseType == "bool" -> Column {
                    Text(col.name, style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 6.dp))
                    val opts = buildList { add("Sí"); add("No"); if (!col.notNull) add("NULL"); if (insert && col.default != null) add("Por defecto") }
                    val sel = when {
                        f.useDefault -> opts.indexOf("Por defecto")
                        f.isNull -> opts.indexOf("NULL")
                        f.text.equals("t", true) || f.text.equals("true", true) -> 0
                        f.text.isEmpty() -> -1
                        else -> 1
                    }
                    NvSegmented(opts, sel.coerceAtLeast(0).takeIf { sel >= 0 } ?: 0, { i ->
                        f.useDefault = opts[i] == "Por defecto"
                        f.isNull = opts[i] == "NULL"
                        f.text = when (opts[i]) { "Sí" -> "true"; "No" -> "false"; else -> "" }
                    })
                }
                else -> {
                    val placeholder = when {
                        f.useDefault && col.identity -> "Automático"
                        f.useDefault && col.default != null -> "Por defecto: ${col.default}"
                        f.isNull -> "NULL"
                        else -> ""
                    }
                    val long = col.baseType in setOf("json", "jsonb", "text") && (f.text.length > 40 || f.text.contains('\n'))
                    val opts = suggestions[col.name].orEmpty()
                    var menuOpen by remember(col.name) { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth()) {
                            NvField(
                                f.text,
                                { f.text = it; f.isNull = false; f.useDefault = false },
                                label = col.name + (if (col.isPk) " · llave" else ""),
                                hint = typeHint,
                                placeholder = placeholder,
                                mono = !isTextType(col),
                                singleLine = !long,
                                keyboard = KeyboardOptions(keyboardType = if (isNumber(col)) KeyboardType.Decimal else KeyboardType.Text, autoCorrectEnabled = false),
                                trailing = if (opts.isNotEmpty() || !col.notNull) ({
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 6.dp)) {
                                        if (opts.isNotEmpty()) {
                                            NvIconButton(R.drawable.lc_chevron_down, "Valores sugeridos", { menuOpen = true }, tint = c.accentText)
                                        }
                                        if (!col.notNull) {
                                            NvChip("NULL", f.isNull, { f.isNull = !f.isNull; if (f.isNull) { f.text = ""; f.useDefault = false } })
                                        }
                                    }
                                }) else null,
                            )
                            if (opts.isNotEmpty()) {
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    opts.forEach { opt ->
                                        DropdownMenuItem(
                                            text = { Text(opt, style = Nv.t.code, color = if (f.text == opt && !f.isNull) c.accentText else c.text) },
                                            trailingIcon = if (f.text == opt && !f.isNull) ({ NvIcon(R.drawable.lc_check, c.accentText, 16.dp) }) else null,
                                            onClick = {
                                                f.text = opt
                                                f.isNull = false
                                                f.useDefault = false
                                                menuOpen = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (col.fk != null && fkVal != null) {
                            Spacer(Modifier.padding(top = 6.dp))
                            Row(
                                Modifier
                                    .clickable { onDismiss(); vm.openRecord(col.fk, fkVal) }
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                NvIcon(R.drawable.lc_link, c.info, 13.dp)
                                Text(
                                    "Ver detalle en «${col.fk.table}»",
                                    style = Nv.t.small,
                                    color = c.info,
                                )
                                NvIcon(R.drawable.lc_chevron_right, c.info, 14.dp)
                            }
                        }
                    }
                }
            }
            Gap(14)
        }

        if (editable) {
            err?.let { ErrorCard(it, stmt?.sql); Gap(14) }
            if (stmt != null) {
                NvLink(if (showSql) "Ocultar SQL" else "Ver SQL", { showSql = !showSql })
                if (showSql) { SqlPreview(stmt.preview); Gap(12) }
            }
            if (confirmDelete && key != null) {
                val del = RowSql.delete(ts.info, key)
                Text("¿Eliminar esta fila? No se puede deshacer.", style = Nv.t.bodyStrong, color = c.text)
                Gap(10)
                SqlPreview(del.preview)
                Gap(14)
                NvButton("Eliminar fila", {
                    busy = true
                    scope.launch {
                        err = vm.runRow(del, "Fila eliminada", expectOne = true)
                        busy = false
                        if (err == null) onDismiss() else confirmDelete = false
                    }
                }, Modifier.fillMaxWidth(), kind = BtnKind.Danger, loading = busy, icon = R.drawable.lc_trash_2)
                Gap(8)
                NvButton("Cancelar", { confirmDelete = false }, Modifier.fillMaxWidth(), kind = BtnKind.Ghost)
            } else {
                NvButton(
                    if (insert) "Agregar fila" else "Guardar cambios",
                    {
                        val s = stmt ?: return@NvButton
                        busy = true
                        scope.launch {
                            err = vm.runRow(s, if (insert) "Fila agregada" else "Cambios guardados", expectOne = !insert)
                            busy = false
                            if (err == null) onDismiss()
                        }
                    },
                    Modifier.fillMaxWidth(), enabled = stmt != null, loading = busy, icon = R.drawable.lc_check,
                )
                if (!insert) {
                    val pkCol = detail.pkColumns.firstOrNull()
                    val pkVal = pkCol?.let { valueOf(it) }
                    if (onInspectRelations != null && pkCol != null && pkVal != null) {
                        Gap(8)
                        NvButton(
                            "Relaciones de esta fila",
                            { onDismiss(); onInspectRelations(pkCol.name, pkVal) },
                            Modifier.fillMaxWidth(),
                            kind = BtnKind.Secondary,
                            icon = R.drawable.lc_list_tree,
                        )
                    }
                    Gap(8)
                    NvButton("Eliminar fila", { confirmDelete = true; showSql = false }, Modifier.fillMaxWidth(), kind = BtnKind.Danger, icon = R.drawable.lc_trash_2)
                }
            }
        }
    }
}

@Composable
private fun ReadOnly(
    label: String,
    value: String,
    hint: String,
    fkTable: String? = null,
    onFkClick: (() -> Unit)? = null,
) {
    val c = Nv.c
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Nv.t.label, color = c.text2, modifier = Modifier.weight(1f))
            if (fkTable != null && onFkClick != null) {
                Row(
                    Modifier
                        .clickable { onFkClick() }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(fkTable, style = Nv.t.small, color = c.info)
                    NvIcon(R.drawable.lc_chevron_right, c.info, 14.dp)
                }
            } else {
                Text(hint, style = Nv.t.small, color = c.text3)
            }
        }
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(value, style = Nv.t.cell.copy(fontSize = Nv.t.body.fontSize), color = c.text)
        }
    }
}

/** Filtro sin escribir SQL: columna, condición y valor. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterSheet(
    vm: AppViewModel,
    ts: TableState,
    editing: Filter?,
    onApply: (Filter) -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val c = Nv.c
    val cols = ts.detail?.columns ?: return
    var col by remember { mutableStateOf(editing?.let { e -> cols.firstOrNull { it.name == e.column } } ?: cols.firstOrNull { isTextType(it) } ?: cols.first()) }
    var op by remember(col) { mutableStateOf(if (editing != null && editing.column == col.name) editing.op else defaultOp(col)) }
    var value by remember(col) { mutableStateOf(if (editing != null && editing.column == col.name) editing.value else "") }
    val f = Filter(col.name, col.type, op, value)
    val isDate = col.baseType in setOf("date", "timestamp", "timestamptz")
    // Valores más comunes de la columna elegida: tocar uno lo usa como valor.
    var top by remember(col) { mutableStateOf<List<Pair<String, Long>>?>(null) }
    LaunchedEffect(col) { top = if (col.baseType == "bool" || col.baseType == "bytea") emptyList() else vm.topValues(ts, col.name) }

    NvSheet(
        if (editing != null) "Editar filtro" else if (ts.filters.isEmpty()) "Filtrar" else "Agregar otro filtro", onDismiss,
        subtitle = if (editing == null && ts.filters.isNotEmpty()) "Se suma a los ${ts.filters.size} que ya tienes: deben cumplirse todos" else "Muestra solo las filas que cumplan",
        dragOnlyFromHeader = true,
    ) {
        Text("Columna", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cols.forEach { NvChip(it.name, it == col, { col = it }) }
        }
        Gap(18)
        Text("Condición", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            opsFor(col).forEach { NvChip(opLabel(it, col), it == op, { op = it }) }
        }
        if (op.needsValue) {
            Gap(18)
            if (col.baseType == "bool") {
                NvSegmented(listOf("Sí", "No"), if (value == "false") 1 else 0, { value = if (it == 0) "true" else "false" })
                if (value.isEmpty()) value = "true"
            } else {
                NvField(
                    value, { value = it }, label = "Valor",
                    hint = if (isDate) "AAAA-MM-DD" else ErrorExplainer.spanishType(col.baseType),
                    mono = !isTextType(col),
                    keyboard = KeyboardOptions(keyboardType = if (isNumber(col)) KeyboardType.Decimal else KeyboardType.Text, autoCorrectEnabled = false),
                    trailing = if (value.isNotEmpty()) ({ NvIconButton(R.drawable.lc_x, "Borrar valor", { value = "" }, tint = c.text3) }) else null,
                )
                if (isDate) {
                    Gap(10)
                    val today = java.time.LocalDate.now()
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val quick = listOf("Hoy" to today, "Ayer" to today.minusDays(1), "Hace 7 días" to today.minusDays(7),
                            "Hace 30 días" to today.minusDays(30), "Inicio de mes" to today.withDayOfMonth(1), "Inicio de año" to today.withDayOfYear(1))
                        items(quick.size) { i -> val (l, d) = quick[i]; NvChip(l, value == d.toString(), { value = d.toString() }) }
                    }
                }
                val tv = top
                if (tv == null) {
                    Gap(12); Text("Buscando valores frecuentes…", style = Nv.t.small, color = c.text3)
                } else if (tv.isNotEmpty() && !isDate) {
                    Gap(14)
                    Text("Valores frecuentes", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        tv.forEach { (v, n) ->
                            NvChip(
                                (if (v.length > 28) v.take(27) + "…" else v.ifEmpty { "(vacío)" }) + "  " + n.miles(),
                                v == value, { value = v; if (op == FilterOp.Contains || op == FilterOp.StartsWith) op = FilterOp.Eq }, mono = !isTextType(col),
                            )
                        }
                    }
                }
            }
        }
        Gap(18)
        // La condición en palabras, para saber exactamente qué se va a ver.
        val ready = !op.needsValue || value.isNotEmpty()
        Row(verticalAlignment = Alignment.Top) {
            NvIcon(R.drawable.lc_list_filter, c.text3, 16.dp, Modifier.padding(top = 2.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (ready) "Mostrar filas donde ${col.name} ${opLabel(op, col)}" + (if (op.needsValue) " «$value»" else "") + "."
                else "Elige o escribe un valor.",
                style = Nv.t.body, color = c.text2,
            )
        }
        Gap(10)
        SqlPreview("WHERE " + f.preview(), label = "Condición en SQL")
        Gap(18)
        NvButton(
            if (editing != null) "Guardar cambios" else "Aplicar filtro", { onApply(f) }, Modifier.fillMaxWidth(),
            enabled = ready, icon = if (editing != null) R.drawable.lc_check else R.drawable.lc_list_filter,
        )
        if (onRemove != null) {
            Gap(8)
            NvButton("Quitar este filtro", onRemove, Modifier.fillMaxWidth(), kind = BtnKind.Ghost, icon = R.drawable.lc_x)
        }
    }
}

private fun defaultOp(col: ColumnInfo) = if (isTextType(col)) FilterOp.Contains else FilterOp.Eq

/** Condiciones que tienen sentido según el tipo de la columna. */
private fun opsFor(col: ColumnInfo): List<FilterOp> {
    val nullable = !col.notNull
    val base = when {
        col.baseType == "bool" -> listOf(FilterOp.Eq)
        isTextType(col) -> listOf(FilterOp.Contains, FilterOp.Eq, FilterOp.StartsWith, FilterOp.Ne)
        else -> listOf(FilterOp.Eq, FilterOp.Ne, FilterOp.Gt, FilterOp.Ge, FilterOp.Lt, FilterOp.Le)
    }
    return base + if (nullable) listOf(FilterOp.IsNull, FilterOp.NotNull) else emptyList()
}

/** Etiqueta en palabras normales: en fechas "antes de" / "después de". */
fun opLabel(op: FilterOp, col: ColumnInfo?): String {
    val date = col?.baseType in setOf("date", "timestamp", "timestamptz", "time", "timetz")
    return if (!date) op.label else when (op) {
        FilterOp.Gt -> "después de"
        FilterOp.Ge -> "desde"
        FilterOp.Lt -> "antes de"
        FilterOp.Le -> "hasta"
        else -> op.label
    }
}

/** Formulario de columna, compartido por "Agregar columna", "Editar columna" y "Nueva tabla". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnForm(
    vm: AppViewModel,
    d: ColumnDraft,
    onChange: (ColumnDraft) -> Unit,
    creating: Boolean,
    editingExisting: ColumnInfo?,
) {
    val c = Nv.c
    NvField(d.name, { onChange(d.copy(name = it)) }, label = "Nombre", placeholder = "fecha_alta",
        keyboard = KeyboardOptions(autoCorrectEnabled = false))
    Gap(18)
    Text("Tipo", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
    if (editingExisting?.identity == true) {
        Text("Autonumérico (${editingExisting.type}). El tipo no se cambia desde aquí.", style = Nv.t.body, color = c.text2)
    } else {
        val opt = TYPE_OPTIONS.firstOrNull { it.sql.equals(d.type, true) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TYPE_OPTIONS.filter { creating || editingExisting == null || !it.sql.contains("IDENTITY") }.forEach { o ->
                NvChip(o.label, o == opt, {
                    onChange(d.copy(type = o.sql, default = if (o.sql.contains("IDENTITY")) "" else d.default, pk = if (o.sql.contains("IDENTITY") && creating) true else d.pk,
                        notNull = d.notNull || o.sql.contains("IDENTITY")))
                })
            }
        }
        opt?.let { Gap(6); Text(it.detail, style = Nv.t.small, color = c.text3) }
        Gap(12)
        NvField(d.type, { onChange(d.copy(type = it)) }, label = "Tipo exacto", hint = "Puedes escribir cualquiera", mono = true,
            keyboard = KeyboardOptions(autoCorrectEnabled = false))
    }
    Gap(10)
    if (!d.isIdentity) {
        NvSwitch(d.notNull || d.pk, { onChange(d.copy(notNull = it)) }, "Obligatoria", detail = "No acepta valores vacíos (NULL)")
    }
    if (creating || editingExisting == null) {
        NvSwitch(d.unique, { onChange(d.copy(unique = it)) }, "Única", detail = "No se pueden repetir valores")
    }
    if (creating) {
        NvSwitch(d.pk, { onChange(d.copy(pk = it)) }, "Llave primaria", detail = "Identifica cada fila; normalmente el id")
    }
    if (!d.isIdentity) {
        Gap(10)
        NvField(d.default, { onChange(d.copy(default = it)) }, label = "Valor por defecto", hint = "Opcional · expresión SQL", mono = true,
            placeholder = "Sin valor por defecto", keyboard = KeyboardOptions(autoCorrectEnabled = false))
        val quick = TYPE_OPTIONS.firstOrNull { it.sql.equals(d.type, true) }?.defaults.orEmpty()
        if (quick.isNotEmpty()) {
            Gap(8)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                quick.forEach { q -> NvChip(q, d.default == q, { onChange(d.copy(default = if (d.default == q) "" else q)) }, mono = true) }
            }
        }
    }
    if (editingExisting == null) {
        Gap(10)
        NvSwitch(d.fk != null, { on ->
            onChange(d.copy(fk = if (on) vm.db?.tables?.firstOrNull { it.kind.editable }?.let { t -> FkTarget(t.schema, t.name, vm.db?.completions?.get(t.name)?.firstOrNull() ?: "id") } else null))
        }, "Relacionar con otra tabla", detail = "Llave foránea: el valor debe existir en la otra tabla")
        d.fk?.let { fk ->
            Gap(8)
            Text("Tabla", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.db?.tables?.filter { it.kind.editable }?.forEach { t ->
                    NvChip(t.name, t.name == fk.table, { onChange(d.copy(fk = FkTarget(t.schema, t.name, vm.db?.completions?.get(t.name)?.firstOrNull() ?: "id", fk.onDelete))) })
                }
            }
            Gap(12)
            Text("Columna de «${fk.table}»", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                vm.db?.completions?.get(fk.table).orEmpty().forEach { col -> NvChip(col, col == fk.column, { onChange(d.copy(fk = fk.copy(column = col))) }) }
            }
            Gap(12)
            Text("Si se borra el registro de «${fk.table}»", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
            val modes = listOf("NO ACTION", "CASCADE", "SET NULL")
            NvSegmented(listOf("Impedirlo", "Borrar también", "Dejar vacío"), modes.indexOf(fk.onDelete).coerceAtLeast(0), { onChange(d.copy(fk = fk.copy(onDelete = modes[it]))) })
        }
    }
}

/** Agregar o editar una columna de una tabla existente. */
@Composable
fun ColumnSheet(vm: AppViewModel, ts: TableState, col: ColumnInfo?, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var d by remember { mutableStateOf(col?.let { Ddl.draftOf(it) } ?: ColumnDraft()) }
    var err by remember { mutableStateOf<Explained?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmDrop by remember { mutableStateOf(false) }
    val stmts = if (col == null) Ddl.addColumn(ts.info, d) else Ddl.alterColumn(ts.info, col, d)
    val problem = d.problem()
    NvSheet(if (col == null) "Nueva columna" else "Editar «${col.name}»", onDismiss, subtitle = ts.info.name) {
        if (confirmDrop && col != null) {
            Text("Se borra la columna y todos sus valores. No se puede deshacer.", style = Nv.t.body, color = Nv.c.text2)
            Gap(14)
            SqlPreview(Ddl.dropColumn(ts.info, col))
            err?.let { Gap(14); ErrorCard(it) }
            Gap(18)
            NvButton("Eliminar columna", {
                busy = true
                scope.launch { err = vm.runDdl(listOf(Ddl.dropColumn(ts.info, col)), "Columna eliminada"); busy = false; if (err == null) onDismiss() }
            }, Modifier.fillMaxWidth(), kind = BtnKind.Danger, loading = busy, icon = R.drawable.lc_trash_2)
            Gap(8)
            NvButton("Cancelar", { confirmDrop = false; err = null }, Modifier.fillMaxWidth(), kind = BtnKind.Ghost)
            return@NvSheet
        }
        ColumnForm(vm, d, { d = it; err = null }, creating = false, editingExisting = col)
        Gap(18)
        if (stmts.isNotEmpty() && problem == null) SqlPreview(stmts.joinToString("\n"))
        err?.let { Gap(14); ErrorCard(it, stmts.joinToString("\n")) }
        Gap(18)
        NvButton(
            if (col == null) "Agregar columna" else "Guardar cambios",
            {
                busy = true
                scope.launch {
                    err = vm.runDdl(stmts, if (col == null) "Columna agregada" else "Columna actualizada")
                    busy = false
                    if (err == null) onDismiss()
                }
            },
            Modifier.fillMaxWidth(), enabled = problem == null && stmts.isNotEmpty(), loading = busy, icon = R.drawable.lc_check,
        )
        if (col != null && !col.isPk) {
            Gap(8)
            NvButton("Eliminar columna", { confirmDrop = true; err = null }, Modifier.fillMaxWidth(), kind = BtnKind.Danger, icon = R.drawable.lc_trash_2)
        }
    }
}

/** Crear un índice eligiendo columnas. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IndexSheet(vm: AppViewModel, ts: TableState, onDismiss: () -> Unit) {
    val c = Nv.c
    val cols = ts.detail?.columns ?: return
    val scope = rememberCoroutineScope()
    val picked = remember { mutableStateListOf<String>() }
    var unique by remember { mutableStateOf(false) }
    var customName by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<Explained?>(null) }
    var busy by remember { mutableStateOf(false) }
    val name = customName ?: (listOf(ts.info.name) + picked + "idx").joinToString("_").take(63)
    val sql = Ddl.createIndex(ts.info, name, picked, unique)
    NvSheet("Nuevo índice", onDismiss, subtitle = ts.info.name) {
        Text("Columnas, en orden", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            cols.forEach { col ->
                val i = picked.indexOf(col.name)
                NvChip(if (i >= 0) "${i + 1}. ${col.name}" else col.name, i >= 0, { if (i >= 0) picked.remove(col.name) else picked.add(col.name) })
            }
        }
        Gap(14)
        NvSwitch(unique, { unique = it }, "Único", detail = "Además impide valores repetidos")
        Gap(8)
        NvField(name, { customName = it }, label = "Nombre", mono = true, keyboard = KeyboardOptions(autoCorrectEnabled = false))
        if (picked.isNotEmpty()) { Gap(14); SqlPreview(sql) }
        err?.let { Gap(14); ErrorCard(it, sql) }
        Gap(18)
        NvButton("Crear índice", {
            busy = true
            scope.launch { err = vm.runDdl(listOf(sql), "Índice creado"); busy = false; if (err == null) onDismiss() }
        }, Modifier.fillMaxWidth(), enabled = picked.isNotEmpty() && name.isNotBlank(), loading = busy, icon = R.drawable.lc_check)
    }

}
