package com.pgslate.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pgslate.android.AppViewModel
import com.pgslate.android.R
import com.pgslate.android.db.ColumnDraft
import com.pgslate.android.db.Ddl
import com.pgslate.android.db.RelKind
import com.pgslate.android.db.TableInfo
import com.pgslate.android.db.TYPE_OPTIONS
import com.pgslate.android.errors.Explained
import com.pgslate.android.ui.components.BtnKind
import com.pgslate.android.ui.components.Divider
import com.pgslate.android.ui.components.ErrorCard
import com.pgslate.android.ui.components.Gap
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvCard
import com.pgslate.android.ui.components.NvChip
import com.pgslate.android.ui.components.NvField
import com.pgslate.android.ui.components.NvIcon
import com.pgslate.android.ui.components.NvSheet
import com.pgslate.android.ui.components.SectionTitle
import com.pgslate.android.ui.components.SqlPreview
import com.pgslate.android.ui.components.TopBar
import com.pgslate.android.ui.components.nvCard
import com.pgslate.android.ui.theme.Nv
import kotlinx.coroutines.launch

/** Asistente para crear una tabla sin escribir SQL; el SQL se muestra en vivo. */
@Composable
fun CreateTableScreen(vm: AppViewModel, initialSchema: String) {
    val c = Nv.c
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var schema by remember { mutableStateOf(initialSchema) }
    val cols = remember { mutableStateListOf(ColumnDraft("id", TYPE_OPTIONS[0].sql, notNull = true, pk = true)) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var tried by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<Explained?>(null) }
    var busy by remember { mutableStateOf(false) }
    val sql = Ddl.createTable(schema, name.ifBlank { "nueva_tabla" }, cols)
    val nameErr = if (tried && name.isBlank()) "Ponle nombre a la tabla" else null
    val colErr = cols.firstNotNullOfOrNull { it.problem() }

    Column(Modifier.fillMaxSize()) {
        TopBar("Nueva tabla", subtitle = vm.db?.name?.let { "$it · $schema" }, onBack = { vm.back() })
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
                    .padding(horizontal = 16.dp).padding(bottom = 24.dp),
            ) {
                NvCard {
                    NvField(name, { name = it; err = null }, label = "Nombre de la tabla", placeholder = "Ej.: facturas", error = nameErr,
                        leading = R.drawable.lc_table_2, keyboard = KeyboardOptions(autoCorrectEnabled = false))
                    val schemas = vm.db?.schemas.orEmpty()
                    if (schemas.size > 1) {
                        Gap(14)
                        Text("Esquema", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(schemas) { s -> NvChip(s, s == schema, { schema = s }) }
                        }
                    }
                }
                Gap(20)
                SectionTitle("Columnas") {
                    NvButton("Columna", { cols.add(ColumnDraft()); editing = cols.lastIndex }, kind = BtnKind.Secondary, compact = true, icon = R.drawable.lc_plus)
                }
                Column(Modifier.fillMaxWidth().nvCard(c)) {
                    cols.forEachIndexed { i, d ->
                        if (i > 0) Divider()
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable { editing = i }.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (d.pk) { NvIcon(R.drawable.lc_key_round, c.warn, 16.dp); Spacer(Modifier.width(8.dp)) }
                            Column(Modifier.weight(1f)) {
                                Text(d.name.ifBlank { "Sin nombre" }, style = Nv.t.title, color = if (d.name.isBlank()) c.danger else c.text)
                                Text(
                                    (TYPE_OPTIONS.firstOrNull { it.sql.equals(d.type, true) }?.label ?: d.type) +
                                        (if (d.notNull && !d.pk) " · obligatoria" else "") + (if (d.unique) " · única" else "") +
                                        (d.fk?.let { " · → ${it.table}.${it.column}" } ?: "") + (if (d.default.isNotBlank()) " · por defecto ${d.default}" else ""),
                                    style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            NvIcon(R.drawable.lc_chevron_right, c.text3, 16.dp)
                        }
                    }
                }
                Gap(20)
                SqlPreview(sql)
                err?.let { Gap(16); ErrorCard(it, sql) }
            }
        }
        Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(16.dp)) {
            NvButton("Crear tabla", {
                tried = true
                if (name.isBlank() || colErr != null || cols.isEmpty()) {
                    if (colErr != null) vm.toast.show(colErr, com.pgslate.android.ui.components.Tone.Warn)
                    return@NvButton
                }
                busy = true
                scope.launch {
                    err = vm.runDdl(listOf(sql), "Tabla creada")
                    busy = false
                    if (err == null) {
                        vm.back()
                        vm.openTable(TableInfo(schema, name.trim(), RelKind.Table, 0, 0, null))
                    }
                }
            }, Modifier.fillMaxWidth(), loading = busy, icon = R.drawable.lc_check)
        }
    }

    editing?.let { i ->
        if (i !in cols.indices) { editing = null; return@let }
        NvSheet(if (cols[i].name.isBlank()) "Nueva columna" else "Columna «${cols[i].name}»", { editing = null }) {
            ColumnForm(vm, cols[i], { cols[i] = it }, creating = true, editingExisting = null)
            Gap(20)
            NvButton("Listo", { editing = null }, Modifier.fillMaxWidth(), enabled = cols[i].problem() == null, icon = R.drawable.lc_check)
            if (cols.size > 1) {
                Gap(8)
                NvButton("Quitar columna", { cols.removeAt(i); editing = null }, Modifier.fillMaxWidth(), kind = BtnKind.Danger, icon = R.drawable.lc_trash_2)
            }
        }
    }
}
