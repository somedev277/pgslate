package com.pgslate.android.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.pgslate.android.AppViewModel
import com.pgslate.android.R
import com.pgslate.android.Screen
import com.pgslate.android.data.ConnectionProfile
import com.pgslate.android.data.ConnectionsTransfer
import com.pgslate.android.ui.components.BtnKind
import com.pgslate.android.ui.components.Divider
import com.pgslate.android.ui.components.EmptyState
import com.pgslate.android.ui.components.ErrorCard
import com.pgslate.android.ui.components.Gap
import com.pgslate.android.ui.components.IconCircle
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvField
import com.pgslate.android.ui.components.NvIcon
import com.pgslate.android.ui.components.NvIconButton
import com.pgslate.android.ui.components.NvSegmented
import com.pgslate.android.ui.components.NvSheet
import com.pgslate.android.ui.components.NvSwitch
import com.pgslate.android.ui.components.R12
import com.pgslate.android.ui.components.R14
import com.pgslate.android.ui.components.Spinner
import com.pgslate.android.ui.components.Tone
import com.pgslate.android.ui.components.nvCard
import com.pgslate.android.ui.components.nvSunken
import com.pgslate.android.ui.components.rememberCardReorderState
import com.pgslate.android.ui.components.rememberLazyGroupReorderState
import com.pgslate.android.ui.components.springLarge
import com.pgslate.android.ui.components.springSmall
import com.pgslate.android.ui.theme.Nv
import com.pgslate.android.ui.theme.ThemeMode
import com.pgslate.android.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ConnectionsScreen(vm: AppViewModel) {
    // Mientras conecta, atrás cancela la conexión en lugar de salir de la app.
    androidx.activity.compose.BackHandler(enabled = vm.connecting != null && vm.screen is Screen.Connections) { vm.cancelConnect() }
    val c = Nv.c
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var settings by remember { mutableStateOf(false) }
    var transferOpen by remember { mutableStateOf(false) }
    var transferTab by remember { mutableIntStateOf(if (vm.connections.isEmpty()) 1 else 0) }
    var pendingExportJson by remember { mutableStateOf<String?>(null) }
    var importRaw by remember { mutableStateOf("") }
    var importPassphrase by remember { mutableStateOf("") }
    var decryptedList by remember { mutableStateOf<List<ConnectionProfile>?>(null) }
    var importError by remember { mutableStateOf<String?>(null) }

    val saveDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val json = pendingExportJson ?: return@rememberLauncherForActivityResult
        pendingExportJson = null
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        }.onSuccess {
            vm.toast.show("Archivo de conexiones guardado")
            transferOpen = false
        }.onFailure {
            vm.toast.show("No se pudo guardar el archivo", Tone.Error)
        }
    }

    val openDocLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        }.onSuccess { text ->
            importRaw = text
            decryptedList = null
            importPassphrase = ""
            importError = null
        }.onFailure {
            importError = "No se pudo leer el archivo seleccionado."
        }
    }

    var moving by remember { mutableStateOf<ConnectionProfile?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val groups = vm.groups
    val groupDrag = rememberLazyGroupReorderState(
        listState = listState,
        getGroups = { vm.groups },
        onMove = { from, to -> vm.moveGroup(from, to) },
        onCommit = { vm.commitGroupOrder() },
    )
    val canReorder = groups.size > 1 || vm.connections.size > 1
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
        ) {
            item(key = "header") {
                Row(
                    Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BrandMark()
                    Spacer(Modifier.weight(1f))
                    com.pgslate.android.ui.components.NvChip(
                        vm.lang.code.uppercase(),
                        selected = false,
                        onClick = { vm.toggleLang() },
                    )
                    Spacer(Modifier.width(4.dp))
                    NvIconButton(
                        R.drawable.lc_monitor_smartphone,
                        tr("Exportar o importar conexiones", "Export or import connections"),
                        {
                            transferTab = if (vm.connections.isEmpty()) 1 else 0
                            importRaw = ""
                            importPassphrase = ""
                            decryptedList = null
                            importError = null
                            transferOpen = true
                        },
                        round = true,
                    )
                    Spacer(Modifier.width(4.dp))
                    NvIconButton(R.drawable.lc_settings_2, tr("Ajustes", "Settings"), { settings = true }, round = true)
                }
                Text(tr("Conexiones", "Connections"), style = Nv.t.page, color = c.text, modifier = Modifier.padding(top = 18.dp, bottom = 4.dp))
                Text(
                    when {
                        vm.connections.isEmpty() -> tr("Agrega un servidor para empezar.", "Add a server to get started.")
                        canReorder -> tr("Toca para conectar. Mantén presionado para ordenar.", "Tap to connect. Press and hold to reorder.")
                        else -> tr("Toca una para entrar a la base.", "Tap a server to open its databases.")
                    },
                    style = Nv.t.body, color = c.text2, modifier = Modifier.padding(bottom = 20.dp),
                )
            }
            if (vm.connections.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        R.drawable.lc_server, tr("Sin conexiones", "No connections"),
                        tr(
                            "Necesitas el servidor, el puerto, la base, el usuario y su contraseña. Si tienes una URL postgres://, también sirve.",
                            "Enter host, port, database, user, and password. You can also paste a postgres:// URL.",
                        ),
                    )
                }
            } else {
                val loose = vm.connections.filter { it.group.isBlank() }
                if (loose.isNotEmpty()) item(key = "loose") {
                    ConnectionCard(
                        vm = vm,
                        group = "",
                        members = loose,
                        onMoveToGroup = { moving = it },
                        dragEnabled = groupDrag.draggingGroup == null,
                    )
                    Gap(16)
                }
                items(groups, key = { "g:$it" }) { g ->
                    val members = vm.connections.filter { it.group == g }
                    val open = g !in vm.collapsedGroups
                    val dragging = groupDrag.draggingGroup == g
                    val activeOrSettling = groupDrag.isDraggingOrSettling(g)
                    val scale by animateFloatAsState(if (dragging) 1.02f else 1f, springSmall(), label = "grpScale")
                    val placementMod = if (activeOrSettling) {
                        Modifier
                    } else {
                        Modifier.animateItem(
                            fadeInSpec = null,
                            fadeOutSpec = null,
                            placementSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        )
                    }
                    Column(
                        placementMod
                            .fillMaxWidth()
                            .zIndex(if (dragging) 2f else if (activeOrSettling) 1f else 0f)
                            .graphicsLayer {
                                translationY = groupDrag.offsetFor(g)
                                scaleX = scale
                                scaleY = scale
                            },
                    ) {
                        GroupHeader(
                            name = g,
                            count = members.size,
                            open = open,
                            dragging = dragging,
                            canReorder = groups.size > 1,
                            onToggle = { vm.toggleGroup(g) },
                            onRename = { renaming = g },
                            onAdd = { vm.push(Screen.EditConnection(ConnectionProfile(host = "", port = 5432, group = g))) },
                            onDragStart = { groupDrag.start(g) },
                            onDrag = { groupDrag.dragBy(it) },
                            onDragEnd = { groupDrag.end() },
                        )
                        AnimatedVisibility(
                            open,
                            enter = expandVertically(springLarge()) + fadeIn(),
                            exit = shrinkVertically(springLarge()) + fadeOut(),
                        ) {
                            Box(Modifier.padding(top = 8.dp)) {
                                ConnectionCard(
                                    vm = vm,
                                    group = g,
                                    members = members,
                                    onMoveToGroup = { moving = it },
                                    dragEnabled = groupDrag.draggingGroup == null,
                                )
                            }
                        }
                        Gap(16)
                    }
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars)
                .padding(16.dp).widthIn(max = 608.dp).fillMaxWidth(),
        ) {
            NvButton("Nueva conexión", { vm.push(Screen.EditConnection(null)) }, Modifier.fillMaxWidth(), icon = R.drawable.lc_plus)
        }
    }

    vm.connectError?.let { (p, e) ->
        NvSheet("No se pudo conectar", { vm.connectError = null }, subtitle = p.label) {
            ErrorCard(e)
            Gap(16)
            NvButton("Reintentar", { vm.connectError = null; vm.open(p) }, Modifier.fillMaxWidth(), icon = R.drawable.lc_refresh_cw)
            Gap(8)
            NvButton("Editar conexión", { vm.connectError = null; vm.push(Screen.EditConnection(p)) }, Modifier.fillMaxWidth(), kind = BtnKind.Secondary, icon = R.drawable.lc_pencil)
        }
    }

    moving?.let { p ->
        var newGroup by remember { mutableStateOf("") }
        NvSheet("Mover a grupo", { moving = null }, subtitle = p.label) {
            if (vm.groups.isNotEmpty()) {
                Text("Grupos", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    vm.groups.forEach { g ->
                        com.pgslate.android.ui.components.NvChip(g, g == p.group, { vm.moveToGroup(p, g); moving = null }, icon = R.drawable.lc_folder)
                    }
                }
                Gap(18)
            }
            com.pgslate.android.ui.components.NvField(newGroup, { newGroup = it }, label = "Grupo nuevo", placeholder = "Clientes, Producción…", leading = R.drawable.lc_folder)
            Gap(16)
            NvButton("Mover", { vm.moveToGroup(p, newGroup); moving = null }, Modifier.fillMaxWidth(), enabled = newGroup.isNotBlank(), icon = R.drawable.lc_folder_input)
            if (p.group.isNotBlank()) {
                Gap(8)
                NvButton("Sacar del grupo", { vm.moveToGroup(p, ""); moving = null }, Modifier.fillMaxWidth(), kind = BtnKind.Ghost)
            }
        }
    }

    renaming?.let { g ->
        var name by remember { mutableStateOf(g) }
        NvSheet("Grupo «$g»", { renaming = null }) {
            com.pgslate.android.ui.components.NvField(name, { name = it }, label = "Nombre", leading = R.drawable.lc_folder)
            Gap(16)
            NvButton("Renombrar", { vm.renameGroup(g, name); renaming = null }, Modifier.fillMaxWidth(), enabled = name.isNotBlank() && name.trim() != g, icon = R.drawable.lc_check)
            Gap(8)
            NvButton("Deshacer grupo", { vm.renameGroup(g, ""); renaming = null }, Modifier.fillMaxWidth(), kind = BtnKind.Secondary)
            Gap(8)
            Text("Al deshacer el grupo, sus conexiones se quedan, solo salen de la carpeta.", style = Nv.t.small, color = c.text3)
        }
    }

    if (settings) {
        NvSheet("Ajustes", { settings = false }) {
            Text("Tema", style = Nv.t.label, color = c.text2, modifier = Modifier.padding(bottom = 8.dp))
            NvSegmented(listOf("Oscuro", "Claro", "Sistema"), vm.theme.ordinal, { vm.changeTheme(ThemeMode.entries[it]) })
            Gap(20)
            NvButton(
                "Exportar / Importar conexiones",
                {
                    settings = false
                    transferTab = if (vm.connections.isEmpty()) 1 else 0
                    importRaw = ""
                    importPassphrase = ""
                    decryptedList = null
                    importError = null
                    transferOpen = true
                },
                Modifier.fillMaxWidth(),
                kind = BtnKind.Secondary,
                icon = R.drawable.lc_monitor_smartphone,
            )
            Gap(16)
            Text(
                "Las contraseñas se guardan cifradas con el almacén de llaves del teléfono y nunca salen de él.",
                style = Nv.t.small, color = c.text3,
            )
        }
    }

    if (transferOpen) {
        var includePasswords by remember { mutableStateOf(true) }
        var exportPassphrase by remember { mutableStateOf("") }
        var importOverwrite by remember { mutableStateOf(false) }
        val parsedImport = remember(importRaw) { ConnectionsTransfer.inspectImport(importRaw) }
        val readyList = decryptedList ?: (parsedImport as? ConnectionsTransfer.InspectResult.Ready)?.connections

        NvSheet("Transferir conexiones", { transferOpen = false }, subtitle = "Entre tu celular y tu PC con PgSlate") {
            NvSegmented(listOf("Exportar", "Importar"), transferTab, {
                transferTab = it
                importError = null
            })
            Gap(16)
            if (transferTab == 0) {
                if (vm.connections.isEmpty()) {
                    Text(
                        "Aún no tienes conexiones guardadas para exportar.",
                        style = Nv.t.body,
                        color = c.text2,
                    )
                } else {
                    Text(
                        "Exporta tus ${vm.connections.size} ${if (vm.connections.size == 1) "conexión" else "conexiones"} en un archivo .pgslate compatible con PgSlate en escritorio y Android.",
                        style = Nv.t.small,
                        color = c.text2,
                    )
                    Gap(12)
                    NvSwitch(
                        checked = includePasswords,
                        onChange = { includePasswords = it },
                        label = "Incluir contraseñas",
                        detail = "Desactívalo si solo quieres compartir servidores",
                    )
                    Gap(12)
                    NvField(
                        value = exportPassphrase,
                        onValueChange = { exportPassphrase = it },
                        label = "Clave de cifrado",
                        hint = "Opcional",
                        placeholder = "Vacío = JSON sin cifrar",
                        leading = R.drawable.lc_key_round,
                        password = true,
                        mono = true,
                    )
                    Gap(6)
                    Text(
                        if (exportPassphrase.isNotBlank()) "Se cifrará con AES-256-GCM. Úsala al importar en otro dispositivo."
                        else if (includePasswords) "Sin clave, las contraseñas quedarán visibles en el JSON."
                        else "El archivo se guardará sin contraseñas.",
                        style = Nv.t.small,
                        color = c.text3,
                    )
                    Gap(16)
                    val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                    val defaultFile = "pgslate-connections-$stamp.pgslate"
                    NvButton(
                        "Compartir / Enviar archivo",
                        {
                            val json = ConnectionsTransfer.buildExport(vm.connections.toList(), includePasswords, exportPassphrase)
                            ConnectionsTransfer.shareJsonFile(ctx, json, defaultFile)
                            transferOpen = false
                        },
                        Modifier.fillMaxWidth(),
                        icon = R.drawable.lc_share_2,
                    )
                    Gap(8)
                    NvButton(
                        "Guardar en dispositivo",
                        {
                            pendingExportJson = ConnectionsTransfer.buildExport(vm.connections.toList(), includePasswords, exportPassphrase)
                            saveDocLauncher.launch(defaultFile)
                        },
                        Modifier.fillMaxWidth(),
                        kind = BtnKind.Secondary,
                        icon = R.drawable.lc_save,
                    )
                    Gap(8)
                    NvButton(
                        "Copiar JSON",
                        {
                            val json = ConnectionsTransfer.buildExport(vm.connections.toList(), includePasswords, exportPassphrase)
                            clipboard.setText(AnnotatedString(json))
                            vm.toast.show("Conexiones copiadas al portapapeles")
                            transferOpen = false
                        },
                        Modifier.fillMaxWidth(),
                        kind = BtnKind.Ghost,
                        icon = R.drawable.lc_copy,
                    )
                }
            } else {
                Text(
                    "Abre un archivo .pgslate o .json exportado desde PgSlate, o pega el contenido / URLs postgres://.",
                    style = Nv.t.small,
                    color = c.text2,
                )
                Gap(12)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NvButton(
                        "Elegir archivo",
                        { openDocLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
                        Modifier.weight(1f),
                        kind = BtnKind.Secondary,
                        compact = true,
                        icon = R.drawable.lc_folder_open,
                    )
                    NvButton(
                        "Pegar",
                        {
                            val txt = clipboard.getText()?.text.orEmpty()
                            if (txt.isBlank()) {
                                vm.toast.show("El portapapeles está vacío", Tone.Warn)
                            } else {
                                importRaw = txt
                                decryptedList = null
                                importPassphrase = ""
                                importError = null
                            }
                        },
                        Modifier.weight(1f),
                        kind = BtnKind.Secondary,
                        compact = true,
                        icon = R.drawable.lc_copy,
                    )
                }
                Gap(12)
                NvField(
                    value = importRaw,
                    onValueChange = {
                        importRaw = it
                        decryptedList = null
                        importError = null
                    },
                    label = "Contenido",
                    placeholder = "{\"format\": \"pgslate-connections\", ...}",
                    mono = true,
                    singleLine = false,
                )

                val parseErr = importError ?: (parsedImport as? ConnectionsTransfer.InspectResult.Error)?.message
                if (parseErr != null) {
                    Gap(10)
                    Text(parseErr, style = Nv.t.small, color = c.danger)
                }

                if (parsedImport is ConnectionsTransfer.InspectResult.Encrypted && decryptedList == null) {
                    Gap(12)
                    NvField(
                        value = importPassphrase,
                        onValueChange = {
                            importPassphrase = it
                            importError = null
                        },
                        label = "Archivo cifrado · escribe la clave",
                        leading = R.drawable.lc_key_round,
                        password = true,
                        mono = true,
                    )
                    Gap(10)
                    NvButton(
                        "Descifrar",
                        {
                            ConnectionsTransfer.decrypt(parsedImport.bundle, importPassphrase)
                                .onSuccess { decryptedList = it; importError = null }
                                .onFailure { importError = it.message ?: "Clave incorrecta" }
                        },
                        Modifier.fillMaxWidth(),
                        kind = BtnKind.Secondary,
                        enabled = importPassphrase.isNotEmpty(),
                        icon = R.drawable.lc_key_round,
                    )
                }

                if (readyList != null && readyList.isNotEmpty()) {
                    Gap(12)
                    Text("Listas para importar (${readyList.size})", style = Nv.t.label, color = c.text2)
                    Gap(6)
                    Column(
                        Modifier.fillMaxWidth().nvSunken(c).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        readyList.take(8).forEach { item ->
                            val exists = ConnectionsTransfer.findMatch(vm.connections, item) != null
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.label, style = Nv.t.bodyStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${item.user}@${item.host}:${item.port}" + (if (item.database.isNotBlank()) "/${item.database}" else ""),
                                        style = Nv.t.small,
                                        color = c.text3,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    if (exists) "Ya existe" else "Nueva",
                                    style = Nv.t.small,
                                    color = if (exists) c.text3 else c.accentText,
                                )
                            }
                        }
                        if (readyList.size > 8) {
                            Text("Y ${readyList.size - 8} más…", style = Nv.t.small, color = c.text3)
                        }
                    }
                    Gap(8)
                    NvSwitch(
                        checked = importOverwrite,
                        onChange = { importOverwrite = it },
                        label = "Actualizar si ya existe",
                    )
                    Gap(12)
                    NvButton(
                        "Importar (${readyList.size})",
                        {
                            vm.importConnections(readyList, importOverwrite)
                            transferOpen = false
                        },
                        Modifier.fillMaxWidth(),
                        icon = R.drawable.lc_check,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    vm: AppViewModel,
    group: String,
    members: List<ConnectionProfile>,
    onMoveToGroup: (ConnectionProfile) -> Unit,
    dragEnabled: Boolean,
) {
    val c = Nv.c
    val reorder = rememberCardReorderState(
        getIds = { vm.connections.filter { it.group.trim() == group }.map { it.id } },
        onMove = { from, to -> vm.moveConnectionInGroup(group, from, to) },
        onCommit = { vm.commitConnectionOrder() },
    )
    val canDrag = dragEnabled && members.size > 1
    Column(Modifier.fillMaxWidth().nvCard(c)) {
        members.forEachIndexed { i, p ->
            key(p.id) {
                val dragging = reorder.isActive(p.id)
                val settling = reorder.settlingId == p.id
                val prevDragging = i > 0 && reorder.isActive(members[i - 1].id)
                val scale by animateFloatAsState(if (dragging) 1.02f else 1f, springSmall(), label = "rowScale")
                val elev by animateDpAsState(
                    if (dragging) (if (c.dark) 14.dp else 8.dp) else 0.dp,
                    springSmall(),
                    label = "rowElev",
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(if (dragging) 2f else if (settling) 1f else 0f)
                        .onSizeChanged { reorder.heights[p.id] = it.height.toFloat() }
                        .graphicsLayer {
                            translationY = reorder.offsetFor(p.id)
                            scaleX = scale
                            scaleY = scale
                        }
                        .then(
                            if (dragging) {
                                Modifier
                                    .shadow(
                                        elev,
                                        R14,
                                        ambientColor = Color.Black.copy(alpha = if (c.dark) .55f else .14f),
                                        spotColor = Color.Black.copy(alpha = if (c.dark) .55f else .18f),
                                    )
                                    .clip(R14)
                                    .background(c.cardSolid)
                                    .border(1.dp, c.accent.copy(alpha = .45f), R14)
                            } else {
                                Modifier
                            },
                        )
                        .pointerInput(p.id, canDrag) {
                            if (!canDrag) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = { reorder.start(p.id) },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    reorder.dragBy(dragAmount.y)
                                },
                                onDragEnd = { reorder.end() },
                                onDragCancel = { reorder.end() },
                            )
                        },
                ) {
                    if (i > 0 && !dragging && !prevDragging) {
                        Divider(Modifier.padding(start = 70.dp))
                    }
                    ConnectionRow(
                        vm = vm,
                        p = p,
                        clickEnabled = reorder.draggingId == null && dragEnabled,
                        onMove = { onMoveToGroup(p) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ConnectionRow(
    vm: AppViewModel,
    p: ConnectionProfile,
    clickEnabled: Boolean,
    onMove: () -> Unit,
) {
    val c = Nv.c
    var menu by remember { mutableStateOf(false) }
    val busy = vm.connecting == p.id
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp)
            .clickable(enabled = clickEnabled, role = Role.Button, onClickLabel = "Conectar") { vm.open(p) }
            .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconCircle(R.drawable.lc_database, c.accentText)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(p.label, style = Nv.t.title, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${p.user}@${p.host}:${p.port}" + (if (p.database.isNotBlank()) "/${p.database}" else ""), style = Nv.t.small, color = c.text3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (busy) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Spinner() }
        Box {
            NvIconButton(R.drawable.lc_ellipsis_vertical, "Opciones de ${p.label}", { menu = true }, tint = c.text2)
            DropdownMenu(menu, { menu = false }, shape = R12, containerColor = c.cardSolid) {
                DropdownMenuItem({ Text("Editar", style = Nv.t.body, color = c.text) }, { menu = false; vm.push(Screen.EditConnection(p)) },
                    leadingIcon = { NvIcon(R.drawable.lc_pencil, c.text2, 18.dp) })
                DropdownMenuItem({ Text("Mover a grupo", style = Nv.t.body, color = c.text) }, { menu = false; onMove() },
                    leadingIcon = { NvIcon(R.drawable.lc_folder_input, c.text2, 18.dp) })
                DropdownMenuItem({ Text("Duplicar", style = Nv.t.body, color = c.text) }, {
                    menu = false; vm.push(Screen.EditConnection(p.copy(id = java.util.UUID.randomUUID().toString(), name = p.label + " (copia)")))
                }, leadingIcon = { NvIcon(R.drawable.lc_copy, c.text2, 18.dp) })
                DropdownMenuItem({ Text("Eliminar", style = Nv.t.body, color = c.danger) }, { menu = false; vm.deleteConnection(p) },
                    leadingIcon = { NvIcon(R.drawable.lc_trash_2, c.danger, 18.dp) })
            }
        }
    }
}

@Composable
private fun GroupHeader(
    name: String,
    count: Int,
    open: Boolean,
    dragging: Boolean,
    canReorder: Boolean,
    onToggle: () -> Unit,
    onRename: () -> Unit,
    onAdd: () -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val c = Nv.c
    val rot by animateFloatAsState(if (open) 0f else -90f, springSmall(), label = "chev")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(R12)
            .then(
                if (dragging) {
                    Modifier
                        .background(c.accentSoft)
                        .border(1.dp, c.accent.copy(alpha = .45f), R12)
                } else {
                    Modifier
                },
            )
            .pointerInput(name, canReorder) {
                if (!canReorder) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = { onDragStart() },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        onDrag(dragAmount.y)
                    },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() },
                )
            }
            .clickable(enabled = !dragging, onClickLabel = if (open) "Plegar grupo" else "Abrir grupo", onClick = onToggle)
            .padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NvIcon(R.drawable.lc_chevron_down, c.text3, 18.dp, Modifier.graphicsLayer { rotationZ = rot })
        Spacer(Modifier.width(8.dp))
        NvIcon(if (open) R.drawable.lc_folder_open else R.drawable.lc_folder, c.accentText, 20.dp)
        Spacer(Modifier.width(10.dp))
        Text(name, style = Nv.t.section, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        Spacer(Modifier.width(8.dp))
        Text(count.toString(), style = Nv.t.label, color = c.text3)
        Spacer(Modifier.weight(1f))
        NvIconButton(R.drawable.lc_plus, "Nueva conexión en $name", onAdd, tint = c.text3)
        NvIconButton(R.drawable.lc_pencil, "Editar grupo $name", onRename, tint = c.text3)
    }
}

/** PgSlate mark + wordmark. */
@Composable
fun BrandMark() {
    val c = Nv.c
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painterResource(R.drawable.pgslate_mark), null,
            Modifier.size(32.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.W700, color = c.accent)) { append("Pg") }
                withStyle(SpanStyle(fontWeight = FontWeight.W700, color = c.text)) { append("Slate") }
            },
            style = Nv.t.section,
        )
    }
}

