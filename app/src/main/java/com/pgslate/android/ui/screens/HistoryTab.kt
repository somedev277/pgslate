package com.pgslate.android.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pgslate.android.AppViewModel
import com.pgslate.android.DbState
import com.pgslate.android.R
import com.pgslate.android.data.HistoryEntry
import com.pgslate.android.ui.components.Divider
import com.pgslate.android.ui.components.EmptyState
import com.pgslate.android.ui.components.Gap
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvField
import com.pgslate.android.ui.components.NvIcon
import com.pgslate.android.ui.components.NvIconButton
import com.pgslate.android.ui.components.NvSegmented
import com.pgslate.android.ui.components.NvSheet
import com.pgslate.android.ui.components.R12
import com.pgslate.android.ui.components.highlightSql
import com.pgslate.android.ui.components.miles
import com.pgslate.android.ui.components.nvCard
import com.pgslate.android.ui.theme.Nv
import com.pgslate.android.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val dateFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "MX"))

@Composable
fun HistoryTab(vm: AppViewModel, d: DbState) {
    val c = Nv.c
    var seg by rememberSaveable { mutableIntStateOf(0) }
    var naming by remember { mutableStateOf<HistoryEntry?>(null) }
    val list = vm.history.filter { it.connectionId == d.profile.id && (if (seg == 1) it.saved else !it.saved) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 640.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = com.pgslate.android.ui.components.LocalBottomSpace.current + 24.dp),
        ) {
            item {
                NvSegmented(listOf(tr("Recientes", "Recent"), tr("Guardadas", "Saved")), seg, { seg = it })
                Gap(16)
            }
            if (list.isEmpty()) item {
                if (seg == 1) EmptyState(R.drawable.lc_bookmark, tr("Sin consultas guardadas", "No saved queries"), tr("Guarda las que uses seguido desde el editor SQL o desde aquí.", "Save frequently used queries from the SQL editor or here."))
                else EmptyState(R.drawable.lc_history, tr("Aún no hay historial", "No history yet"), tr("Todo lo que ejecutes en esta base, incluidas las ediciones de filas, aparecerá aquí.", "Everything you run on this database, including row edits, will appear here."))
            } else item {
                Column(Modifier.fillMaxWidth().nvCard(c)) {
                    list.forEachIndexed { i, e ->
                        if (i > 0) Divider()
                        HistoryRow(vm, e, onSave = { naming = e })
                    }
                }
            }
        }
    }
    naming?.let { e ->
        var title by remember { mutableStateOf("") }
        NvSheet(tr("Guardar consulta", "Save query"), { naming = null }) {
            NvField(title, { title = it }, label = tr("Nombre", "Name"), placeholder = tr("Clientes activos", "Active customers"))
            Gap(16)
            NvButton(tr("Guardar", "Save"), { vm.saveQuery(e, title.ifBlank { e.sql.lineSequence().first().take(40) }); naming = null },
                Modifier.fillMaxWidth(), icon = R.drawable.lc_bookmark)
        }
    }
}

@Composable
private fun HistoryRow(vm: AppViewModel, e: HistoryEntry, onSave: () -> Unit) {
    val c = Nv.c
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Abrir en el editor") { vm.setQuery(e.sql) }
            .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            if (e.saved && e.title.isNotBlank()) {
                Text(e.title, style = Nv.t.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Gap(4)
            }
            Text(highlightSql(e.sql, c), style = Nv.t.cell, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Gap(6)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    dateFmt.format(Date(e.at)) + if (!e.saved && e.ok) " · ${e.millis} ms" + (if (e.rows > 0) " · ${e.rows.miles()} filas" else "") else "",
                    style = Nv.t.small, color = c.text3,
                )
                if (!e.saved && !e.ok) {
                    Spacer(Modifier.width(8.dp))
                    NvIcon(R.drawable.lc_circle_alert, c.danger, 14.dp)
                    Spacer(Modifier.width(4.dp))
                    Text(tr("Con error", "Error"), style = Nv.t.small, color = c.danger)
                }
            }
        }
        Box {
            NvIconButton(R.drawable.lc_ellipsis_vertical, tr("Opciones", "Options"), { menu = true }, tint = c.text2)
            DropdownMenu(menu, { menu = false }, shape = R12, containerColor = c.cardSolid) {
                DropdownMenuItem({ Text(tr("Ejecutar", "Run"), style = Nv.t.body, color = c.text) }, { menu = false; vm.setQuery(e.sql, run = true) },
                    leadingIcon = { NvIcon(R.drawable.lc_play, c.text2, 18.dp) })
                if (!e.saved) DropdownMenuItem({ Text(tr("Guardar", "Save"), style = Nv.t.body, color = c.text) }, { menu = false; onSave() },
                    leadingIcon = { NvIcon(R.drawable.lc_bookmark, c.text2, 18.dp) })
                DropdownMenuItem({ Text(tr("Copiar", "Copy"), style = Nv.t.body, color = c.text) }, { menu = false; clipboard.setText(AnnotatedString(e.sql)); vm.copied() },
                    leadingIcon = { NvIcon(R.drawable.lc_copy, c.text2, 18.dp) })
                DropdownMenuItem({ Text(tr("Eliminar", "Delete"), style = Nv.t.body, color = c.danger) }, { menu = false; vm.deleteHistory(e) },
                    leadingIcon = { NvIcon(R.drawable.lc_trash_2, c.danger, 18.dp) })
            }
        }
    }
}
