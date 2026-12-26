package com.pgslate.android.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pgslate.android.AppViewModel
import com.pgslate.android.R
import com.pgslate.android.RecordState
import com.pgslate.android.db.RelationNode
import com.pgslate.android.db.RelationPreviewRow
import com.pgslate.android.ui.components.NvChip
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import com.pgslate.android.ui.components.BtnKind
import com.pgslate.android.ui.components.Divider
import com.pgslate.android.ui.components.EmptyState
import com.pgslate.android.ui.components.ErrorCard
import com.pgslate.android.ui.components.Gap
import com.pgslate.android.ui.components.IconCircle
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvIcon
import com.pgslate.android.ui.components.SectionTitle
import com.pgslate.android.ui.components.Spinner
import com.pgslate.android.ui.components.TopBar
import com.pgslate.android.ui.components.miles
import com.pgslate.android.ui.components.nvCard
import com.pgslate.android.ui.theme.Nv

/**
 * Un registro al que se llegó siguiendo una referencia. Muestra todos sus campos; los que a su vez
 * son referencias se pueden seguir, y abajo aparece qué otras tablas apuntan a este registro.
 * Todo sale del catálogo de Postgres, así que funciona igual en cualquier base.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecordScreen(vm: AppViewModel, rs: RecordState) {
    val c = Nv.c
    val clipboard = LocalClipboardManager.current
    val t = rs.table
    Column(Modifier.fillMaxSize()) {
        TopBar(t.name, subtitle = "${rs.column} = ${rs.value}" + if (t.schema != "public") " · ${t.schema}" else "", onBack = { vm.back() })
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
        ) {
            val err = rs.error
            val row = rs.row
            when {
                err != null -> { item { ErrorCard(err, onRetry = { vm.loadRecord(rs) }) }; return@LazyColumn }
                row == null -> { item { Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { Spinner() } }; return@LazyColumn }
                row.isEmpty() -> {
                    item {
                        EmptyState(R.drawable.lc_search, "No existe ese registro",
                            "Ninguna fila de «${t.name}» tiene ${rs.column} = ${rs.value}. Puede que se haya borrado.")
                    }
                    return@LazyColumn
                }
            }
            if (rs.multiple) item {
                Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    NvIcon(R.drawable.lc_circle_alert, c.warn, 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Hay más de una fila con ese valor; se muestra la primera.", style = Nv.t.small, color = c.text2)
                }
            }
            val cols = rs.detail?.columns.orEmpty().associateBy { it.name }
            item {
                Column(Modifier.fillMaxWidth().nvCard(c)) {
                    row!!.forEachIndexed { i, (name, v) ->
                        if (i > 0) Divider()
                        val ci = cols[name]
                        val fk = ci?.fk
                        val link = fk != null && v != null
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                                .combinedClickable(
                                    onClickLabel = if (link) "Ir a ${fk!!.table}" else null,
                                    onClick = { if (link) vm.openRecord(fk!!, v!!) },
                                    onLongClickLabel = "Copiar valor",
                                    onLongClick = { clipboard.setText(AnnotatedString(v ?: "NULL")); vm.copied() },
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (ci?.isPk == true) { NvIcon(R.drawable.lc_key_round, c.warn, 13.dp); Spacer(Modifier.width(4.dp)) }
                                    Text(name, style = Nv.t.label, color = c.text2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (ci != null) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(ci.type, style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Spacer(Modifier.padding(top = 2.dp))
                                Text(
                                    v ?: "NULL",
                                    style = Nv.t.code,
                                    color = when { v == null -> c.text3; link -> c.info; else -> c.text },
                                    maxLines = 6, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (link) {
                                Spacer(Modifier.width(10.dp))
                                Text(fk!!.table, style = Nv.t.small, color = c.info, maxLines = 1)
                                Spacer(Modifier.width(4.dp))
                                NvIcon(R.drawable.lc_chevron_right, c.info, 16.dp)
                            }
                        }
                    }
                }
            }
            val rels = rs.relations
            val relNodes = rels?.nodes.orEmpty()
            if (relNodes.isNotEmpty()) {
                val activeIncoming = relNodes.filter { it.parentId == null && it.direction != "outgoing" && (it.count ?: 0L) != 0L }
                    .sortedByDescending { it.count ?: -1L }
                val byParent = relNodes.filter { it.parentId != null }.groupBy { it.parentId!! }
                val activeOutgoing = relNodes.filter { it.parentId == null && it.direction == "outgoing" && (it.count ?: 0L) != 0L }
                val emptyRoots = relNodes.filter { it.parentId == null && it.count == 0L }

                if (activeIncoming.isNotEmpty()) {
                    item { Gap(24); SectionTitle("Donde aparece y entidades conectadas"); Gap(8) }
                    item {
                        Column(Modifier.fillMaxWidth().nvCard(c)) {
                            activeIncoming.forEachIndexed { i, root ->
                                if (i > 0) Divider(Modifier.padding(start = 70.dp))
                                RelationBranchRows(root, byParent, vm, hasValue = true, indent = 0)
                            }
                        }
                    }
                }
                if (activeOutgoing.isNotEmpty()) {
                    item { Gap(20); SectionTitle("Referencias salientes"); Gap(8) }
                    item {
                        Column(Modifier.fillMaxWidth().nvCard(c)) {
                            activeOutgoing.forEachIndexed { i, root ->
                                if (i > 0) Divider(Modifier.padding(start = 70.dp))
                                RelationBranchRows(root, byParent, vm, hasValue = true, indent = 0)
                            }
                        }
                    }
                }
                if (emptyRoots.isNotEmpty()) {
                    item {
                        var showEmpty by remember(rs.id) { mutableStateOf(false) }
                        Gap(16)
                        Row(
                            Modifier.fillMaxWidth().clickable { showEmpty = !showEmpty }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Tablas conectadas sin coincidencias (${emptyRoots.size})",
                                style = Nv.t.small, color = c.text3, modifier = Modifier.weight(1f),
                            )
                            NvIcon(if (showEmpty) R.drawable.lc_chevron_up else R.drawable.lc_chevron_down, c.text3, 16.dp)
                        }
                        if (showEmpty) {
                            Column(Modifier.fillMaxWidth().nvCard(c)) {
                                emptyRoots.forEachIndexed { i, root ->
                                    if (i > 0) Divider(Modifier.padding(start = 70.dp))
                                    RelationBranchRows(root, emptyMap(), vm, hasValue = true, indent = 0)
                                }
                            }
                        }
                    }
                }
            }
            item {
                Gap(20)
                NvButton("Ver en la tabla «${t.name}»", { vm.openRecordInTable(rs) }, Modifier.fillMaxWidth(), kind = BtnKind.Secondary, icon = R.drawable.lc_table_2)
                Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RelationBranchRows(
    node: RelationNode,
    byParent: Map<String, List<RelationNode>>,
    vm: AppViewModel,
    hasValue: Boolean,
    indent: Int,
) {
    val c = Nv.c
    val n = node.count
    val empty = hasValue && n == 0L
    val targetName = if (node.schema == "public") node.table else "${node.schema}.${node.table}"
    Column(Modifier.fillMaxWidth().padding(start = (indent * 18).dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp)
                .combinedClickableIf(!empty) { vm.openRelationNode(node, hasValue) }
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            IconCircle(
                if (indent > 0) R.drawable.lc_link else R.drawable.lc_table_2,
                when {
                    empty -> c.text3
                    indent > 0 -> c.info
                    else -> c.accent
                },
                if (indent > 0) 34.dp else 40.dp,
            )
            Column(Modifier.weight(1f)) {
                Text(targetName, style = Nv.t.title, color = if (empty) c.text2 else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(node.pathLabel, style = Nv.t.small, color = c.text3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(
                when {
                    !hasValue -> if (node.estRows > 0) "~${node.estRows.miles()}" else ""
                    n == null -> "…"
                    n == 0L -> "Ninguna"
                    n > 5000L -> "5,000+ filas"
                    n == 1L -> "1 fila"
                    else -> "${n.miles()} filas"
                },
                style = Nv.t.label, color = if (empty) c.text3 else c.text2,
            )
            if (!empty) NvIcon(R.drawable.lc_chevron_right, c.text3, 16.dp)
        }
        if (hasValue && node.previews.isNotEmpty()) {
            FlowRow(
                Modifier.fillMaxWidth().padding(start = 68.dp, end = 16.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                node.previews.forEach { p ->
                    val label = if (p.pkValue != null) "#${p.pkValue} · ${p.label}" else p.label
                    NvChip(label, selected = false, onClick = { vm.openRelationPreview(node, p) })
                }
            }
        }
        val children = byParent[node.id].orEmpty().filter { !hasValue || it.count != 0L }
        children.forEach { child ->
            Divider(Modifier.padding(start = 56.dp))
            RelationBranchRows(child, byParent, vm, hasValue, (indent + 1).coerceAtMost(2))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableIf(enabled: Boolean, onClick: () -> Unit): Modifier =
    if (enabled) this.combinedClickable(onClickLabel = "Ver filas", onClick = onClick) else this
