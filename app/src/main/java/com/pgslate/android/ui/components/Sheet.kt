package com.pgslate.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.pgslate.android.R
import com.pgslate.android.ui.theme.Nv

/** Absorbe el desplazamiento vertical sobrante del cuerpo para que solo la zona superior arrastre la hoja. */
private val BlockSheetDrag = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        Offset(0f, available.y)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        Velocity(0f, available.y)
}

/** Hoja que sube desde abajo (radio 26 arriba), con título y cierre. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NvSheet(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    scroll: Boolean = true,
    dragOnlyFromHeader: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Nv.c
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
        containerColor = c.cardSolid,
        scrimColor = Color.Black.copy(alpha = if (c.dark) .55f else .32f),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 4.dp).width(36.dp).height(4.dp).clip(Pill).background(c.lineStrong))
        },
    ) {
        // Nunca llega a la barra de estado: deja ver arriba un poco de la pantalla de atrás.
        val maxH = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp - 72.dp
        Column(Modifier.fillMaxWidth().heightIn(max = maxH).imePadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = Nv.t.section.copy(fontSize = Nv.t.section.fontSize * 1.1f), color = c.text)
                    if (subtitle != null) Text(subtitle, style = Nv.t.small, color = c.text3)
                }
                NvIconButton(R.drawable.lc_x, "Cerrar", onDismiss, round = true)
            }
            Column(
                Modifier
                    .then(if (dragOnlyFromHeader) Modifier.nestedScroll(BlockSheetDrag) else Modifier)
                    .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 20.dp),
                content = content,
            )
        }
    }
}

/** Confirmación de algo destructivo: explica, muestra el SQL y pide confirmar. */
@Composable
fun ConfirmSheet(
    title: String,
    body: String,
    sql: String?,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    danger: Boolean = true,
) {
    NvSheet(title, onDismiss) {
        Text(body, style = Nv.t.body, color = Nv.c.text2)
        if (sql != null) {
            Spacer(Modifier.height(14.dp))
            SqlPreview(sql)
        }
        Spacer(Modifier.height(20.dp))
        NvButton(confirm, onConfirm, Modifier.fillMaxWidth(), kind = if (danger) BtnKind.Danger else BtnKind.Primary, loading = busy,
            icon = if (danger) R.drawable.lc_trash_2 else null)
        Spacer(Modifier.height(8.dp))
        NvButton("Cancelar", onDismiss, Modifier.fillMaxWidth(), kind = BtnKind.Ghost)
    }
}

/** SQL de solo lectura, resaltado, en un recuadro hundido. */
@Composable
fun SqlPreview(sql: String, modifier: Modifier = Modifier, label: String = "SQL que se va a ejecutar") {
    val c = Nv.c
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 6.dp)) {
            NvIcon(R.drawable.lc_file_code, c.text3, 15.dp)
            Spacer(Modifier.width(6.dp))
            Text(label, style = Nv.t.label, color = c.text2)
        }
        Box(Modifier.fillMaxWidth().nvSunken(c).padding(12.dp)) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(highlightSql(sql, c), style = Nv.t.code.copy(fontSize = Nv.t.cell.fontSize, lineHeight = Nv.t.cell.lineHeight))
            }
        }
    }
}

@Composable
fun Gap(h: Int) = Spacer(Modifier.height(h.dp))

@Composable
fun HGap(w: Int) = Spacer(Modifier.width(w.dp))

@Suppress("unused")
private val keep = Modifier.size(0.dp)
