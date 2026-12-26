package com.pgslate.android.ui.screens

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.pgslate.android.AppViewModel
import com.pgslate.android.R
import com.pgslate.android.data.ConnectionProfile
import com.pgslate.android.errors.Explained
import com.pgslate.android.ui.components.BtnKind
import com.pgslate.android.ui.components.ErrorCard
import com.pgslate.android.ui.components.Gap
import com.pgslate.android.ui.components.NvButton
import com.pgslate.android.ui.components.NvCard
import com.pgslate.android.ui.components.NvField
import com.pgslate.android.ui.components.NvIconButton
import com.pgslate.android.ui.components.NvLink
import com.pgslate.android.ui.components.NvSwitch
import com.pgslate.android.ui.components.TopBar
import com.pgslate.android.ui.components.Tone
import com.pgslate.android.ui.theme.Nv
import com.pgslate.android.i18n.tr
import kotlinx.coroutines.launch

@Composable
fun ConnectionEditorScreen(vm: AppViewModel, initial: ConnectionProfile?) {
    val c = Nv.c
    val editing = initial != null && vm.connections.any { it.id == initial.id }
    var p by remember { mutableStateOf(initial ?: ConnectionProfile(host = "", port = 5432)) }
    var portText by remember { mutableStateOf(p.port.toString()) }
    var showPass by remember { mutableStateOf(false) }
    var tried by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testOk by remember { mutableStateOf<String?>(null) }
    var testErr by remember { mutableStateOf<Explained?>(null) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val hostErr = if (tried && p.host.isBlank()) tr("Escribe el servidor (IP o dominio)", "Enter the host (IP or domain)") else null
    val port = portText.toIntOrNull()
    val portErr = if (tried && (port == null || port !in 1..65535)) tr("Puerto entre 1 y 65535", "Port must be 1–65535") else null
    val userErr = if (tried && p.user.isBlank()) tr("Escribe el usuario", "Enter the username") else null
    fun valid() = p.host.isNotBlank() && port != null && port in 1..65535 && p.user.isNotBlank()
    fun current() = p.copy(port = port ?: 5432, host = p.host.trim(), group = p.group.trim(), database = p.database.trim(), user = p.user.trim())

    fun pasteUrl() {
        val text = clipboard.getText()?.text?.trim().orEmpty()
        val parsed = parseUrl(text)
        if (parsed == null) { vm.toast.show("El portapapeles no tiene una URL postgres://", Tone.Warn); return }
        p = parsed.copy(id = p.id, name = p.name.ifBlank { parsed.name })
        portText = parsed.port.toString()
        vm.toast.show("Datos tomados de la URL")
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(if (editing) tr("Editar conexión", "Edit connection") else tr("Nueva conexión", "New connection"), onBack = { vm.back() })
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
                    .padding(horizontal = 16.dp).padding(bottom = 24.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("¿Tienes una URL de conexión?", style = Nv.t.small, color = c.text3, modifier = Modifier.weight(1f))
                    NvLink("Pegar URL", ::pasteUrl)
                }
                Gap(4)
                NvCard {
                    NvField(p.name, { p = p.copy(name = it) }, label = "Nombre", hint = "Opcional", placeholder = "Producción, Local…",
                        keyboard = KeyboardOptions(imeAction = ImeAction.Next))
                    Gap(16)
                    NvField(p.group, { p = p.copy(group = it) }, label = "Grupo", hint = "Opcional", placeholder = "Sin grupo",
                        leading = R.drawable.lc_folder, keyboard = KeyboardOptions(imeAction = ImeAction.Next))
                    if (vm.groups.isNotEmpty()) {
                        Gap(8)
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(vm.groups.size) { i ->
                                val g = vm.groups[i]
                                com.pgslate.android.ui.components.NvChip(g, p.group == g, { p = p.copy(group = if (p.group == g) "" else g) }, icon = R.drawable.lc_folder)
                            }
                        }
                    }
                    Gap(16)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        NvField(p.host, { p = p.copy(host = it) }, Modifier.weight(1f), label = "Servidor", placeholder = "192.168.1.20",
                            error = hostErr, leading = R.drawable.lc_server,
                            keyboard = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false))
                        NvField(portText, { portText = it.filter(Char::isDigit).take(5) }, Modifier.width(104.dp), label = "Puerto",
                            error = portErr?.let { "1–65535" }, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next))
                    }
                    Gap(16)
                    NvField(p.database, { p = p.copy(database = it) }, label = "Base de datos", hint = "Opcional", placeholder = "Todas las del servidor",
                        leading = R.drawable.lc_database, keyboard = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false))
                    Gap(16)
                    NvField(p.user, { p = p.copy(user = it) }, label = "Usuario", placeholder = "postgres", error = userErr,
                        keyboard = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false))
                    Gap(16)
                    NvField(
                        p.password, { p = p.copy(password = it) }, label = "Contraseña", password = !showPass,
                        keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        trailing = {
                            NvIconButton(if (showPass) R.drawable.lc_eye_off else R.drawable.lc_eye, if (showPass) "Ocultar contraseña" else "Mostrar contraseña",
                                { showPass = !showPass }, tint = if (showPass) c.accentText else c.text3)
                        },
                    )
                    Gap(12)
                    Text("SSL / TLS", style = Nv.t.label, color = c.text2)
                    Gap(8)
                    val sslModes = listOf(
                        "disable" to tr("Desactivado", "Disabled"),
                        "require" to tr("SSL sin verificar", "Unverified"),
                        "verify-full" to tr("Verificar cert.", "Verify full"),
                    )
                    val currentSslIdx = sslModes.indexOfFirst { it.first == p.effectiveSslMode }.coerceAtLeast(0)
                    com.pgslate.android.ui.components.NvSegmented(
                        sslModes.map { it.second },
                        currentSslIdx,
                        { idx ->
                            val mode = sslModes[idx].first
                            p = p.copy(ssl = mode != "disable", sslMode = mode)
                        },
                    )
                    if (p.effectiveSslMode == "require") {
                        Gap(6)
                        Text(
                            tr(
                                "Cifra la conexión pero no verifica el certificado del servidor. Úsalo solo si confías en la red o el servidor usa certificado autofirmado.",
                                "Encrypts traffic without verifying the server certificate. Only use on trusted networks or with self-signed certificates.",
                            ),
                            style = Nv.t.small,
                            color = c.warn,
                        )
                    } else if (p.effectiveSslMode == "verify-full") {
                        Gap(6)
                        Text(
                            tr(
                                "Verifica el certificado y el nombre del servidor con las autoridades del sistema.",
                                "Verifies the server certificate and hostname against system certificate authorities.",
                            ),
                            style = Nv.t.small,
                            color = c.text3,
                        )
                    }
                }

                if (testOk != null || testErr != null) Gap(16)
                testOk?.let {
                    NvCard(Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.pgslate.android.ui.components.IconCircle(R.drawable.lc_circle_check, c.ok, 36.dp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("Conexión correcta", style = Nv.t.title, color = c.text)
                                Text(it, style = Nv.t.small, color = c.text3)
                            }
                        }
                    }
                }
                testErr?.let { ErrorCard(it) }

                if (editing) {
                    Gap(12)
                    NvLink("Eliminar conexión", { vm.deleteConnection(initial!!); vm.back() }, color = c.danger)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).imePadding().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NvButton(tr("Probar", "Test"), {
                tried = true
                if (!valid()) return@NvButton
                testing = true; testOk = null; testErr = null
                scope.launch {
                    vm.test(current()).onSuccess { testOk = it }.onFailure { testErr = vm.explain(it) }
                    testing = false
                }
            }, Modifier.weight(1f), kind = BtnKind.Secondary, loading = testing, icon = R.drawable.lc_plug)
            NvButton(tr("Guardar", "Save"), {
                tried = true
                if (!valid()) return@NvButton
                vm.saveConnection(current()); vm.back()
            }, Modifier.weight(1.4f), icon = R.drawable.lc_check)
        }
    }
}

/** postgres://usuario:contraseña@servidor:puerto/base?sslmode=require */
fun parseUrl(s: String): ConnectionProfile? {
    if (!s.startsWith("postgres://") && !s.startsWith("postgresql://")) return null
    return runCatching {
        val u = Uri.parse(s)
        val info = u.encodedUserInfo.orEmpty()
        val user = Uri.decode(info.substringBefore(':'))
        val pass = if (':' in info) Uri.decode(info.substringAfter(':')) else ""
        val sslMode = when (u.getQueryParameter("sslmode")?.lowercase()) {
            "verify-full", "verify_full" -> "verify-full"
            "require", "prefer", "allow", "verify-ca" -> "require"
            "disable", null -> "disable"
            else -> "require"
        }
        ConnectionProfile(
            name = u.host.orEmpty(),
            host = u.host ?: return null,
            port = if (u.port > 0) u.port else 5432,
            database = u.path?.trimStart('/').orEmpty(),
            user = user.ifBlank { "postgres" },
            password = pass,
            ssl = sslMode != "disable",
            sslMode = sslMode,
        )
    }.getOrNull()
}
