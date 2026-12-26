package com.pgslate.android.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.pgslate.android.R
import com.pgslate.android.errors.Explained
import com.pgslate.android.ui.theme.Nv
import com.pgslate.android.i18n.tr

/**
 * Diagnóstico de error: qué pasó, dónde (marcador dentro del SQL) y cómo arreglarlo.
 * Es el movimiento firma de la app.
 */
@Composable
fun ErrorCard(
    e: Explained,
    sql: String? = null,
    modifier: Modifier = Modifier,
    onSuggestion: ((String) -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
) {
    val c = Nv.c
    var showOriginal by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    Column(
        modifier
            .fillMaxWidth()
            .nvCard(c)
            .border(1.dp, c.danger.copy(alpha = .35f), R20)
            .animateContentSize(springLarge())
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            IconCircle(R.drawable.lc_circle_alert, c.danger, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, style = Nv.t.section, color = c.text)
                Spacer(Modifier.height(4.dp))
                Text(e.explanation, style = Nv.t.body, color = c.text2)
            }
        }

        if (sql != null && e.position != null && e.position in 0..sql.length) {
            Spacer(Modifier.height(14.dp))
            SqlMarker(sql, e.position)
        }

        if (e.facts.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().nvSunken(c).padding(horizontal = 12.dp, vertical = 4.dp)) {
                e.facts.forEachIndexed { i, (k, v) ->
                    if (i > 0) Divider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(k, style = Nv.t.small, color = c.text3, modifier = Modifier.width(92.dp))
                        Text(v, style = Nv.t.cell, color = c.text, modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        if (e.suggestion != null) {
            Spacer(Modifier.height(12.dp))
            val name = Regex("«(.+)»").find(e.suggestion)?.groupValues?.get(1)
            if (onSuggestion != null && name != null) {
                NvChip(e.suggestion, selected = true, onClick = { onSuggestion(name) }, icon = R.drawable.lc_wand_sparkles)
            } else Text(e.suggestion, style = Nv.t.bodyStrong, color = c.accentText)
        }

        if (e.fix != null) {
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.Top) {
                NvIcon(R.drawable.lc_lightbulb, c.warn, 18.dp, Modifier.padding(top = 1.dp))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(tr("Cómo arreglarlo", "How to fix"), style = Nv.t.label, color = c.text)
                    Spacer(Modifier.height(2.dp))
                    Text(e.fix, style = Nv.t.body, color = c.text2)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NvLink(if (showOriginal) tr("Ocultar mensaje original", "Hide original message") else tr("Ver mensaje original", "Show original message"), { showOriginal = !showOriginal }, color = c.text2)
            Spacer(Modifier.weight(1f))
            if (onRetry != null) NvButton(tr("Reintentar", "Retry"), onRetry, kind = BtnKind.Secondary, compact = true, icon = R.drawable.lc_refresh_cw)
        }
        if (showOriginal) {
            Column(Modifier.fillMaxWidth().nvSunken(c).padding(12.dp)) {
                if (e.code != null) Text(tr("Código SQLSTATE ${e.code}", "SQLSTATE code ${e.code}"), style = Nv.t.label, color = c.text2)
                SelectionContainer { Text(e.original, style = Nv.t.cell, color = c.text2) }
                NvLink(tr("Copiar", "Copy"), { clipboard.setText(AnnotatedString((e.code?.let { "[$it] " } ?: "") + e.original)) })
            }
        }
    }
}

/** Muestra la línea del SQL donde está el problema, con la palabra marcada y una flecha debajo. */
@Composable
private fun SqlMarker(sql: String, pos: Int) {
    val c = Nv.c
    val start = if (pos == 0) 0 else sql.lastIndexOf('\n', pos - 1) + 1
    val end = sql.indexOf('\n', pos).let { if (it < 0) sql.length else it }
    val lineNo = sql.substring(0, start).count { it == '\n' } + 1
    var line = sql.substring(start, end)
    var col = pos - start
    // Ventana alrededor del error si la línea es muy larga.
    val from = (col - 28).coerceAtLeast(0)
    if (line.length > 64) {
        val to = (from + 64).coerceAtMost(line.length)
        line = (if (from > 0) "…" else "") + line.substring(from, to) + (if (to < line.length) "…" else "")
        col = col - from + (if (from > 0) 1 else 0)
    }
    val tokenEnd = (col until line.length).firstOrNull { !(line[it].isLetterOrDigit() || line[it] == '_' || line[it] == '"' || line[it] == '\'') }
        ?.let { if (it == col) col + 1 else it } ?: line.length
    val tokenLen = (tokenEnd - col).coerceAtLeast(1)
    val marked = highlightSql(line, c).let { base ->
        androidx.compose.ui.text.buildAnnotatedString {
            append(base)
            if (col < line.length) addStyle(
                SpanStyle(background = c.danger.copy(alpha = .22f), color = c.text, fontWeight = FontWeight.W600, textDecoration = TextDecoration.Underline),
                col, (col + tokenLen).coerceAtMost(line.length),
            )
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Text(tr("Línea $lineNo, posición ${col + 1}", "Line $lineNo, position ${col + 1}"), style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 6.dp))
        Box(Modifier.fillMaxWidth().nvSunken(c).horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Column {
                Text(marked, style = Nv.t.cell, softWrap = false)
                Text(" ".repeat(col) + "^" + "~".repeat((tokenLen - 1).coerceAtMost(40)), style = Nv.t.cell.copy(fontWeight = FontWeight.W600), color = c.danger, softWrap = false)
            }
        }
    }
}

