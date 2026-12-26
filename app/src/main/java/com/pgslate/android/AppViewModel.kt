package com.pgslate.android

import com.pgslate.android.db.FilterOp
import com.pgslate.android.db.RelKind
import com.pgslate.android.db.RefIn
import com.pgslate.android.db.FkRef
import android.app.Application
import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pgslate.android.data.ConnectionProfile
import com.pgslate.android.data.ConnectionStore
import com.pgslate.android.data.HistoryEntry
import com.pgslate.android.data.HistoryStore
import com.pgslate.android.db.ColumnInfo
import com.pgslate.android.db.Filter
import com.pgslate.android.db.PgSession
import com.pgslate.android.db.QueryResult
import com.pgslate.android.db.RowSql
import com.pgslate.android.db.Sort
import com.pgslate.android.db.Sql
import com.pgslate.android.db.TableDetail
import com.pgslate.android.db.TableInfo
import com.pgslate.android.errors.ErrorExplainer
import com.pgslate.android.errors.Explained
import com.pgslate.android.errors.NameHints
import com.pgslate.android.ui.components.ToastState
import com.pgslate.android.ui.components.Tone
import com.pgslate.android.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Connections : Screen
    data class EditConnection(val profile: ConnectionProfile?) : Screen
    data object Database : Screen
    /** Cada tabla abierta lleva su propio estado: puede haber varias en la pila (tabla → registro → otra tabla). */
    class Table(val state: TableState) : Screen { val info get() = state.info }
    /** Un registro concreto al que se llegó siguiendo una referencia. */
    class Record(val state: RecordState) : Screen
    data class CreateTable(val schema: String) : Screen
}

@Stable
class DbState(val profile: ConnectionProfile, val session: PgSession) {
    var schemas by mutableStateOf(listOf<String>())
    /** Vacío = Frecuentes (todos los esquemas); si no, el esquema elegido. */
    var schema by mutableStateOf("")
    val targetSchema: String get() = schema.ifBlank { schemas.firstOrNull() ?: "public" }
    var tables by mutableStateOf(listOf<TableInfo>())
    var allTablesCache by mutableStateOf(listOf<TableInfo>())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<Explained?>(null)
    var tab by mutableStateOf(0)
    var search by mutableStateOf("")
    /** Base en uso y las demás del servidor, para cambiar sin salir. */
    val name: String get() = session.currentDb.ifBlank { profile.database }
    var databases by mutableStateOf(listOf<String>())
    var pickDb by mutableStateOf(false)
    var switching by mutableStateOf<String?>(null)

    // Editor SQL: varias pestañas; los campos de abajo son los de la pestaña activa.
    val docs = mutableStateListOf(SqlDoc(title = "Consulta 1"))
    var active by mutableStateOf(0)
    // Pestañas de tablas abiertas en esta base.
    val tableTabs = mutableStateListOf<TableState>()
    var activeTableTab by mutableStateOf(0)
    val doc: SqlDoc get() = docs[active.coerceIn(0, docs.lastIndex)]
    var query: TextFieldValue get() = doc.query; set(v) { doc.query = v }
    var running: Boolean get() = doc.running; set(v) { doc.running = v }
    var result: QueryResult? get() = doc.result; set(v) { doc.result = v }
    var sqlError: Explained? get() = doc.sqlError; set(v) { doc.sqlError = v }
    var ranSql: String get() = doc.ranSql; set(v) { doc.ranSql = v }
    var completions by mutableStateOf<Map<String, List<String>>>(emptyMap())
    var fks by mutableStateOf<List<com.pgslate.android.db.SchemaFk>>(emptyList())
    /** Valores frecuentes ya consultados para sugerir en el editor ("tabla.columna" → valores). */
    val valueCache = mutableMapOf<String, List<String>>()
}

/** Una pestaña del editor SQL. Solo el texto y el nombre se guardan; el resultado vive mientras la app está abierta. */
@Stable
class SqlDoc(val id: String = java.util.UUID.randomUUID().toString(), title: String, text: String = "") {
    var title by mutableStateOf(title)
    var query by mutableStateOf(TextFieldValue(text, TextRange(text.length)))
    var running by mutableStateOf(false)
    var result by mutableStateOf<QueryResult?>(null)
    var sqlError by mutableStateOf<Explained?>(null)
    var ranSql by mutableStateOf("")
}

@Stable
private var screenIds = 0L
fun nextScreenId() = ++screenIds

/** Registro abierto desde una llave foránea: la fila de [table] donde [column] = [value]. */
@Stable
class RecordState(val table: TableInfo, val column: String, val value: String) {
    val id = nextScreenId()
    var detail by mutableStateOf<TableDetail?>(null)
    var row by mutableStateOf<List<Pair<String, String?>>?>(null)
    var multiple by mutableStateOf(false)
    var refs by mutableStateOf<List<RefIn>>(emptyList())
    var relations by mutableStateOf<com.pgslate.android.db.RelationExploreResponse?>(null)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<Explained?>(null)
}

class TableState(
    info: TableInfo,
    val tabId: String = java.util.UUID.randomUUID().toString(),
    initialTitle: String = info.name,
) {
    val id = nextScreenId()
    var title by mutableStateOf(initialTitle)
    var info by mutableStateOf(info)
    var detail by mutableStateOf<TableDetail?>(null)
    var page by mutableStateOf<QueryResult?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<Explained?>(null)
    val filters = mutableStateListOf<Filter>()
    var sort by mutableStateOf<Sort?>(null)
    var offset by mutableStateOf(0)
    var total by mutableStateOf<Long?>(null)
    var totalExact by mutableStateOf(false)
    var previewSql by mutableStateOf("")
    var segment by mutableStateOf(0)
    /** Búsqueda aplicada a los datos (en todas las columnas) y si la barra de búsqueda está abierta. */
    var search by mutableStateOf("")
    var searchOpen by mutableStateOf(false)
    /** Si la tabla no tiene llave primaria, la primera columna del resultado es ctid (oculta). */
    var hasCtid by mutableStateOf(false)
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val connStore = ConnectionStore(app)
    private val historyStore = HistoryStore(app)
    private val tabsStore = com.pgslate.android.data.SqlTabsStore(app)
    private val tableTabsStore = com.pgslate.android.data.TableTabsStore(app)
    private val usageStore = com.pgslate.android.data.TableUsageStore(app)
    private val savedTabs = mutableMapOf<String, com.pgslate.android.data.SavedTabs>()
    private val savedTableTabs = mutableMapOf<String, com.pgslate.android.data.SavedTableTabs>()
    private var tabsLoaded = false
    private var tableTabsLoaded = false
    val tableUsage = androidx.compose.runtime.mutableStateMapOf<String, com.pgslate.android.data.TableUsage>()

    var theme by mutableStateOf(ThemeMode.entries[prefs.getInt("theme", 0)])
        private set
    var lang by mutableStateOf(
        com.pgslate.android.i18n.AppLang.fromCode(prefs.getString("lang", "en")).also {
            com.pgslate.android.i18n.I18n.lang = it
        },
    )
        private set
    val connections = mutableStateListOf<ConnectionProfile>()
    val stack = mutableStateListOf<Screen>(Screen.Connections)
    val toast = ToastState()
    val history = mutableStateListOf<HistoryEntry>()

    /** Grupos plegados en la lista de conexiones. */
    val collapsedGroups = mutableStateListOf<String>().apply { addAll(prefs.getStringSet("collapsed", emptySet()).orEmpty()) }

    /** Orden personalizado de los grupos de carpetas. */
    private val groupOrder = mutableStateListOf<String>().apply {
        runCatching {
            val raw = prefs.getString("group_order", null) ?: return@runCatching
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) add(arr.getString(i))
        }
    }

    private fun persistGroupOrder() {
        val arr = org.json.JSONArray()
        groupOrder.forEach { arr.put(it) }
        prefs.edit().putString("group_order", arr.toString()).apply()
    }

    /** Grupos existentes, respetando el orden personalizado y dejando los nuevos al final en orden alfabético. */
    val groups: List<String> get() {
        val present = connections.map { it.group.trim() }.filter { it.isNotEmpty() }.distinct()
        val ordered = groupOrder.filter { it in present }
        val extras = present.filter { it !in ordered }.sortedBy { it.lowercase() }
        return ordered + extras
    }

    fun toggleGroup(g: String) {
        if (g in collapsedGroups) collapsedGroups.remove(g) else collapsedGroups.add(g)
        prefs.edit().putStringSet("collapsed", collapsedGroups.toSet()).apply()
    }

    fun moveGroup(from: Int, to: Int) {
        val current = groups.toMutableList()
        if (from !in current.indices || to !in current.indices || from == to) return
        val item = current.removeAt(from)
        current.add(to, item)
        groupOrder.clear()
        groupOrder.addAll(current)
    }

    fun commitGroupOrder() {
        persistGroupOrder()
    }

    fun moveConnectionInGroup(group: String, from: Int, to: Int) {
        val g = group.trim()
        val indices = connections.indices.filter { connections[it].group.trim() == g }
        if (from !in indices.indices || to !in indices.indices || from == to) return
        val members = indices.map { connections[it] }.toMutableList()
        val moved = members.removeAt(from)
        members.add(to, moved)
        indices.forEachIndexed { pos, globalIdx -> connections[globalIdx] = members[pos] }
    }

    fun commitConnectionOrder() {
        persistConnections()
    }

    fun moveToGroup(p: ConnectionProfile, g: String) {
        val i = connections.indexOfFirst { it.id == p.id }
        if (i < 0) return
        connections[i] = p.copy(group = g.trim())
        persistConnections()
        toast.show(if (g.isBlank()) "Quitada del grupo" else "Movida a «${g.trim()}»")
    }

    fun renameGroup(from: String, to: String) {
        val t = to.trim()
        for (i in connections.indices) if (connections[i].group == from) connections[i] = connections[i].copy(group = t)
        if (from in collapsedGroups) { collapsedGroups.remove(from); if (t.isNotEmpty()) collapsedGroups.add(t) }
        prefs.edit().putStringSet("collapsed", collapsedGroups.toSet()).apply()
        val idx = groupOrder.indexOf(from)
        if (idx >= 0) {
            if (t.isEmpty() || t in groupOrder) groupOrder.removeAt(idx) else groupOrder[idx] = t
            persistGroupOrder()
        }
        persistConnections()
        toast.show(if (t.isEmpty()) "Grupo deshecho" else "Grupo renombrado")
    }

    var connecting by mutableStateOf<String?>(null)
        private set
    var connectError by mutableStateOf<Pair<ConnectionProfile, Explained>?>(null)
    var db by mutableStateOf<DbState?>(null)
        private set
    /** La tabla activa de más arriba (pestaña seleccionada o pantalla superior). */
    val table: TableState? get() = db?.let { d -> d.tableTabs.getOrNull(d.activeTableTab) }
        ?: (stack.lastOrNull { it is Screen.Table } as? Screen.Table)?.state

    private var sqlJob: Job? = null

    val screen: Screen get() = stack.last()

    init {
        viewModelScope.launch {
            val (c, h, u) = withContext(Dispatchers.IO) { Triple(connStore.load(), historyStore.load(), usageStore.load()) }
            connections.addAll(c)
            history.addAll(h)
            tableUsage.putAll(u)
        }
        viewModelScope.launch {
            savedTabs.putAll(withContext(Dispatchers.IO) { tabsStore.load() })
            tabsLoaded = true
            db?.let { restoreTabs(it) }
            // Cada cambio en las pestañas de la base abierta se guarda medio segundo después de dejar de escribir.
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            androidx.compose.runtime.snapshotFlow { db?.let { d -> d.profile.id to snapshotTabs(d) } }
                .debounce(500)
                .collect { it?.let { (id, t) -> storeTabs(id, t) } }
        }
        viewModelScope.launch {
            savedTableTabs.putAll(withContext(Dispatchers.IO) { tableTabsStore.load() })
            tableTabsLoaded = true
            db?.let { restoreTableTabs(it) }
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            androidx.compose.runtime.snapshotFlow { db?.let { d -> tableTabsKey(d) to snapshotTableTabs(d) } }
                .debounce(500)
                .collect { it?.let { (k, t) -> storeTableTabs(k, t) } }
        }
    }

    fun changeTheme(m: ThemeMode) { theme = m; prefs.edit().putInt("theme", m.ordinal).apply() }

    fun changeLang(next: com.pgslate.android.i18n.AppLang) {
        lang = next
        com.pgslate.android.i18n.I18n.lang = next
        prefs.edit().putString("lang", next.code).apply()
    }

    fun toggleLang() = changeLang(
        if (lang == com.pgslate.android.i18n.AppLang.En) com.pgslate.android.i18n.AppLang.Es
        else com.pgslate.android.i18n.AppLang.En,
    )

    fun push(s: Screen) { stack.add(s) }

    fun back(): Boolean {
        if (stack.size <= 1) return false
        val gone = stack.removeAt(stack.lastIndex)
        // La pantalla que se va sigue dibujándose mientras anima: su estado se suelta después.
        val oldDb = db
        if (gone is Screen.Database) sqlJob?.cancel()
        viewModelScope.launch {
            kotlinx.coroutines.delay(700)
            when (gone) {
                is Screen.Database -> if (db === oldDb) { if (Screen.Database !in stack) closeSession() } else oldDb?.session?.close()
                else -> {}
            }
        }
        return true
    }

    // ---------- Conexiones ----------

    private fun persistConnections() {
        val snapshot = connections.toList()
        viewModelScope.launch(Dispatchers.IO) { connStore.save(snapshot) }
    }

    fun saveConnection(p: ConnectionProfile) {
        val i = connections.indexOfFirst { it.id == p.id }
        if (i >= 0) connections[i] = p else connections.add(0, p)
        persistConnections()
        toast.show(if (i >= 0) "Conexión actualizada" else "Conexión guardada")
    }

    fun importConnections(incoming: List<ConnectionProfile>, overwriteExisting: Boolean) {
        val plan = com.pgslate.android.data.ConnectionsTransfer.prepareMerge(
            connections.toList(),
            incoming,
            overwriteExisting,
        )
        if (plan.added == 0 && plan.updated == 0) {
            toast.show(
                if (plan.skipped == 1) "La conexión ya existía (sin cambios)"
                else "Las ${plan.skipped} conexiones ya existían (sin cambios)",
                Tone.Info,
            )
            return
        }
        connections.clear()
        connections.addAll(plan.updatedList)
        persistConnections()
        val parts = buildList {
            if (plan.added > 0) add("${plan.added} ${if (plan.added == 1) "agregada" else "agregadas"}")
            if (plan.updated > 0) add("${plan.updated} ${if (plan.updated == 1) "actualizada" else "actualizadas"}")
            if (plan.skipped > 0) add("${plan.skipped} ${if (plan.skipped == 1) "omitida" else "omitidas"}")
        }
        toast.show(parts.joinToString(" · "))
    }

    fun deleteConnection(p: ConnectionProfile) {
        val i = connections.indexOfFirst { it.id == p.id }
        if (i < 0) return
        connections.removeAt(i)
        persistConnections()
        toast.show("Conexión eliminada", Tone.Info, "Deshacer") {
            connections.add(i.coerceAtMost(connections.size), p); persistConnections()
        }
    }

    /** Prueba una conexión sin abrir la base. Devuelve la versión y el tiempo, o el error explicado. */
    suspend fun test(p: ConnectionProfile): Result<String> {
        val s = PgSession(p)
        return try {
            val t0 = System.nanoTime()
            s.connect()
            val ms = (System.nanoTime() - t0) / 1_000_000
            Result.success("${s.serverVersion.substringBefore(' ').let { "PostgreSQL $it" }} · $ms ms")
        } catch (e: Throwable) {
            Result.failure(e)
        } finally {
            s.close()
        }
    }

    fun explain(e: Throwable, sql: String? = null): Explained {
        android.util.Log.w("PgSlate", "Error", e)
        return ErrorExplainer.explain(e, sql, hints())
    }

    private fun hints(): NameHints = object : NameHints {
        override fun tables() = db?.let { d -> d.tables.map { it.name } + d.completions.keys } ?: emptyList()
        override fun columns() = (db?.completions?.values?.flatten() ?: emptyList()) + (table?.detail?.columns?.map { it.name } ?: emptyList())
    }

    private var connectSeq = 0
    private var connectToast = 0L

    fun open(p: ConnectionProfile) {
        if (connecting != null) return
        val seq = ++connectSeq
        connecting = p.id
        connectError = null
        connectToast = 0L
        // El aviso solo sale si tarda: una conexión rápida no debe hacer parpadear nada arriba.
        viewModelScope.launch {
            kotlinx.coroutines.delay(1000)
            if (seq == connectSeq && connecting == p.id) connectToast = toast.progress("Conectando a ${p.label}…") { cancelConnect() }
        }
        viewModelScope.launch {
            val s = PgSession(p)
            try {
                s.connect()
                // Se canceló mientras esperaba: la conexión que llegó tarde se cierra sin abrir nada.
                if (seq != connectSeq) { s.close(); return@launch }
                toast.dismiss(connectToast)
                val used = p.copy(lastUsed = System.currentTimeMillis())
                val idx = connections.indexOfFirst { it.id == p.id }
                if (idx >= 0) connections[idx] = used else connections.add(0, used)
                persistConnections()
                db = DbState(used, s).also { d ->
                    if (tabsLoaded) restoreTabs(d)
                    if (tableTabsLoaded) restoreTableTabs(d)
                }
                push(Screen.Database)
                // Primero tablas (lo que el usuario ve al entrar); bases del servidor después para no hacer cola en el hilo JDBC.
                loadSchemas(offerDatabases = p.database.isBlank())
            } catch (e: Throwable) {
                s.close()
                if (seq != connectSeq || e is CancellationException) return@launch
                toast.dismiss(connectToast)
                connectError = p to explain(e)
            } finally {
                if (seq == connectSeq) connecting = null
            }
        }
    }

    /** Deja de esperar la conexión en curso (botón X del aviso o gesto de atrás en Conexiones). */
    fun cancelConnect() {
        if (connecting == null) return
        connectSeq++
        connecting = null
        toast.show("Conexión cancelada", Tone.Info)
    }

    private fun loadDatabases(d: DbState, offer: Boolean) {
        viewModelScope.launch {
            runCatching { d.session.databases() }.onSuccess { list ->
                d.databases = list
                if (offer && list.count { it != d.name } > 0) d.pickDb = true
            }
        }
    }

    /** Cambia a otra base del mismo servidor con las mismas credenciales. */
    fun switchDatabase(name: String) {
        val d = db ?: return
        if (name == d.name) { d.pickDb = false; return }
        if (d.switching != null) return
        d.switching = name
        viewModelScope.launch {
            val s = PgSession(d.profile.copy(database = name))
            try {
                s.connect()
                sqlJob?.cancel()
                val nd = DbState(d.profile, s).apply {
                    databases = d.databases; tab = d.tab
                    docs.clear(); docs.addAll(d.docs); active = d.active
                }
                if (tableTabsLoaded) restoreTableTabs(nd)
                db = nd
                d.session.close()
                loadSchemas()
            } catch (e: Throwable) {
                s.close()
                d.switching = null
                toast.show(explain(e).title, Tone.Warn)
            }
        }
    }

    // ---------- Pestañas SQL ----------

    private fun snapshotTabs(d: DbState) = com.pgslate.android.data.SavedTabs(
        d.active, d.docs.map { com.pgslate.android.data.SavedTab(it.id, it.title, it.query.text) },
    )

    private fun storeTabs(id: String, t: com.pgslate.android.data.SavedTabs) {
        if (!tabsLoaded) return
        val empty = t.tabs.size == 1 && t.tabs[0].text.isBlank()
        if (empty) { if (savedTabs.remove(id) == null) return } else {
            if (savedTabs[id] == t) return
            savedTabs[id] = t
        }
        val snap = savedTabs.toMap()
        viewModelScope.launch(Dispatchers.IO) { runCatching { tabsStore.save(snap) } }
    }

    private fun restoreTabs(d: DbState) {
        val saved = savedTabs[d.profile.id] ?: return
        if (saved.tabs.isEmpty()) return
        d.docs.clear()
        d.docs.addAll(saved.tabs.map { SqlDoc(it.id, it.title, it.text) })
        d.active = saved.active.coerceIn(0, d.docs.lastIndex)
    }

    private fun nextTabTitle(d: DbState): String {
        val n = d.docs.mapNotNull { Regex("^Consulta (\\d+)$").find(it.title)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0
        return "Consulta ${n + 1}"
    }

    fun newTab(text: String = "") {
        val d = db ?: return
        d.docs.add(SqlDoc(title = nextTabTitle(d), text = text))
        d.active = d.docs.lastIndex
    }

    fun selectTab(i: Int) { db?.let { if (i in it.docs.indices) it.active = i } }

    fun renameTab(doc: SqlDoc, title: String) { if (title.isNotBlank()) doc.title = title.trim() }

    fun closeTab(doc: SqlDoc) {
        val d = db ?: return
        val i = d.docs.indexOf(doc)
        if (i < 0) return
        if (doc.running) d.session.cancel()
        val wasActive = d.active
        d.docs.removeAt(i)
        if (d.docs.isEmpty()) d.docs.add(SqlDoc(title = "Consulta 1"))
        d.active = when {
            i < wasActive -> wasActive - 1
            i == wasActive -> (i - 1).coerceAtLeast(0).coerceAtMost(d.docs.lastIndex)
            else -> wasActive
        }.coerceIn(0, d.docs.lastIndex)
        if (doc.query.text.isNotBlank()) toast.show("Se cerró «${doc.title}»", Tone.Info, "Deshacer") {
            val dd = db ?: return@show
            if (dd !== d) return@show
            // Si solo quedaba la pestaña vacía de reemplazo, se quita.
            if (dd.docs.size == 1 && dd.docs[0].query.text.isBlank()) dd.docs.clear()
            val at = i.coerceAtMost(dd.docs.size)
            dd.docs.add(at, doc)
            dd.active = at
        }
    }

    private fun closeSession() {
        sqlJob?.cancel()
        db?.session?.close()
        db = null
    }

    // ---------- Base ----------

    fun loadSchemas(offerDatabases: Boolean = false) {
        val d = db ?: return
        d.loading = true
        d.error = null
        viewModelScope.launch {
            try {
                // Una sola consulta rápida trae todas las tablas + particiones: la lista aparece de inmediato.
                val all = d.session.allTables()
                d.allTablesCache = all
                val fromTables = all.map { it.schema }.distinct().sortedWith(compareBy<String> { it != "public" }.thenBy { it })
                if (d.schemas.isEmpty()) d.schemas = fromTables
                if (d.schema.isNotBlank() && d.schema !in d.schemas) d.schema = ""
                d.tables = if (d.schema.isBlank()) all else all.filter { it.schema == d.schema }
                d.loading = false

                // Lo secundario (esquemas vacíos, lista de bases y autocompletado SQL) se carga en segundo plano.
                runCatching { d.session.schemas() }.onSuccess { s ->
                    d.schemas = s
                    if (d.schema.isNotBlank() && d.schema !in s) {
                        d.schema = ""
                        d.tables = d.allTablesCache
                    }
                }
                if (d.databases.isEmpty() || offerDatabases) {
                    loadDatabases(d, offer = offerDatabases)
                }
                runCatching { d.completions = d.session.allCompletions() }
                runCatching { d.fks = d.session.allForeignKeys() }
            } catch (e: Throwable) {
                d.error = explain(e)
                d.loading = false
            }
        }
    }

    fun selectSchema(s: String) {
        val d = db ?: return
        if (d.schema == s) return
        d.schema = s
        if (d.allTablesCache.isNotEmpty()) {
            d.tables = if (s.isBlank()) d.allTablesCache else d.allTablesCache.filter { it.schema == s }
        } else {
            d.tables = emptyList()
            loadTables()
        }
    }

    fun loadTables() {
        val d = db ?: return
        d.loading = true
        d.error = null
        viewModelScope.launch {
            try {
                val all = d.session.allTables()
                d.allTablesCache = all
                val selected = d.schema
                d.tables = if (selected.isBlank()) all else all.filter { it.schema == selected }
                d.loading = false
                runCatching { d.completions = d.session.allCompletions() }
                runCatching { d.fks = d.session.allForeignKeys() }
            } catch (e: Throwable) {
                d.error = explain(e)
                d.loading = false
            }
        }
    }

    // ---------- Pestañas de tablas ----------

    private fun tableTabsKey(d: DbState) = "${d.profile.id}|${d.name}"

    private fun snapshotTableTabs(d: DbState) = com.pgslate.android.data.SavedTableTabs(
        d.activeTableTab,
        d.tableTabs.map { ts ->
            com.pgslate.android.data.SavedTableTab(
                id = ts.tabId,
                title = ts.title,
                schema = ts.info.schema,
                table = ts.info.name,
                kind = ts.info.kind.name,
                filters = ts.filters.map { f ->
                    com.pgslate.android.data.SavedTableFilter(f.column, f.type, f.op.name, f.value)
                },
                sortColumn = ts.sort?.column,
                sortAsc = ts.sort?.asc ?: true,
                search = ts.search,
                offset = ts.offset,
                segment = ts.segment,
            )
        },
    )

    private fun storeTableTabs(key: String, t: com.pgslate.android.data.SavedTableTabs) {
        if (!tableTabsLoaded) return
        if (t.tabs.isEmpty()) {
            if (savedTableTabs.remove(key) == null) return
        } else {
            if (savedTableTabs[key] == t) return
            savedTableTabs[key] = t
        }
        val snap = savedTableTabs.toMap()
        viewModelScope.launch(Dispatchers.IO) { runCatching { tableTabsStore.save(snap) } }
    }

    private fun restoreTableTabs(d: DbState) {
        val saved = savedTableTabs[tableTabsKey(d)] ?: return
        if (saved.tabs.isEmpty()) return
        d.tableTabs.clear()
        saved.tabs.forEach { st ->
            val kind = runCatching { RelKind.valueOf(st.kind) }.getOrDefault(RelKind.Table)
            val info = TableInfo(st.schema, st.table, kind, 0, 0, null)
            val ts = TableState(info, st.id, st.title.ifBlank { st.table }).apply {
                st.filters.forEach { sf ->
                    val op = runCatching { FilterOp.valueOf(sf.op) }.getOrNull() ?: return@forEach
                    filters.add(Filter(sf.column, sf.type, op, sf.value))
                }
                sort = st.sortColumn?.takeIf { it.isNotBlank() }?.let { Sort(it, st.sortAsc) }
                search = st.search
                searchOpen = st.search.isNotBlank()
                offset = st.offset.coerceAtLeast(0)
                segment = st.segment.coerceIn(0, 2)
            }
            d.tableTabs.add(ts)
        }
        d.activeTableTab = saved.active.coerceIn(0, d.tableTabs.lastIndex)
    }

    fun selectTableTab(i: Int) {
        val d = db ?: return
        if (i !in d.tableTabs.indices) return
        d.activeTableTab = i
        val ts = d.tableTabs[i]
        if (ts.detail == null && !ts.loading) reloadTable(ts, keepPage = true)
    }

    fun openTableTabAt(i: Int) {
        val d = db ?: return
        if (i !in d.tableTabs.indices) return
        d.activeTableTab = i
        val ts = d.tableTabs[i]
        if (stack.lastOrNull() !is Screen.Table) push(Screen.Table(ts))
        if (ts.detail == null && !ts.loading) reloadTable(ts, keepPage = true)
    }

    fun duplicateTableTab(ts: TableState) {
        val d = db ?: return
        val copy = TableState(ts.info, initialTitle = "${ts.title} (2)").apply {
            filters.addAll(ts.filters)
            sort = ts.sort
            search = ts.search
            searchOpen = ts.searchOpen
            offset = ts.offset
            segment = ts.segment
        }
        val at = (d.tableTabs.indexOf(ts).takeIf { it >= 0 } ?: d.tableTabs.lastIndex) + 1
        d.tableTabs.add(at, copy)
        d.activeTableTab = at
        reloadTable(copy, keepPage = true)
    }

    fun renameTableTab(ts: TableState, title: String) {
        if (title.isNotBlank()) ts.title = title.trim()
    }

    fun closeTableTab(ts: TableState) {
        val d = db ?: return
        val i = d.tableTabs.indexOf(ts)
        if (i < 0) return
        val wasActive = d.activeTableTab
        d.tableTabs.removeAt(i)
        if (d.tableTabs.isEmpty()) {
            d.activeTableTab = 0
            if (stack.lastOrNull() is Screen.Table) back()
        } else {
            d.activeTableTab = when {
                i < wasActive -> wasActive - 1
                i == wasActive -> (i - 1).coerceAtLeast(0).coerceAtMost(d.tableTabs.lastIndex)
                else -> wasActive
            }.coerceIn(0, d.tableTabs.lastIndex)
            val next = d.tableTabs[d.activeTableTab]
            if (next.detail == null && !next.loading) reloadTable(next, keepPage = true)
        }
        toast.show("Se cerró «${ts.title}»", Tone.Info, "Deshacer") {
            val dd = db ?: return@show
            if (dd !== d) return@show
            val at = i.coerceAtMost(dd.tableTabs.size)
            dd.tableTabs.add(at, ts)
            dd.activeTableTab = at
            if (stack.lastOrNull() !is Screen.Table) push(Screen.Table(ts))
        }
    }

    // ---------- Tabla ----------

    private fun tableUsageKey(d: DbState, t: TableInfo) = "${d.profile.id}|${d.name}|${t.schema}|${t.name}"

    fun tableUsageOf(d: DbState, t: TableInfo): com.pgslate.android.data.TableUsage? = tableUsage[tableUsageKey(d, t)]

    private fun recordTableUsage(t: TableInfo) {
        val d = db ?: return
        val key = tableUsageKey(d, t)
        val prev = tableUsage[key]
        tableUsage[key] = com.pgslate.android.data.TableUsage((prev?.count ?: 0) + 1, System.currentTimeMillis())
        val snap = tableUsage.toMap()
        viewModelScope.launch(Dispatchers.IO) { runCatching { usageStore.save(snap) } }
    }

    fun openTable(t: TableInfo, filter: Filter? = null, forceNewTab: Boolean = false) {
        val d = db ?: return
        recordTableUsage(t)
        if (filter == null && !forceNewTab) {
            val existingIdx = d.tableTabs.indexOfFirst { it.info.schema == t.schema && it.info.name == t.name }
            if (existingIdx >= 0) {
                val existing = d.tableTabs[existingIdx]
                d.activeTableTab = existingIdx
                if (stack.lastOrNull() !is Screen.Table) push(Screen.Table(existing))
                if (existing.detail == null && !existing.loading) reloadTable(existing, keepPage = true)
                return
            }
        }
        val ts = TableState(t)
        if (filter != null) ts.filters.add(filter)
        d.tableTabs.add(ts)
        d.activeTableTab = d.tableTabs.lastIndex
        if (stack.lastOrNull() !is Screen.Table) push(Screen.Table(ts))
        reloadTable(ts, keepPage = ts.offset > 0)
    }

    // ---------- Referencias ----------

    /** Sigue una llave foránea: abre la fila exacta a la que apunta [value]. Funciona igual para cualquier tabla. */
    fun openRecord(fk: FkRef, value: String) {
        val known = db?.tables?.firstOrNull { it.schema == fk.schema && it.name == fk.table }
        val t = known ?: TableInfo(fk.schema, fk.table, RelKind.Table, 0, 0, null)
        val rs = RecordState(t, fk.column, value)
        push(Screen.Record(rs))
        loadRecord(rs)
    }

    fun loadRecord(rs: RecordState) {
        val d = db ?: return
        rs.loading = true; rs.error = null
        viewModelScope.launch {
            try {
                val detail = d.session.detail(rs.table)
                rs.detail = detail
                val type = detail.columns.firstOrNull { it.name == rs.column }?.type ?: "text"
                val r = d.session.prepared(
                    "SELECT * FROM ${Sql.qualified(rs.table.schema, rs.table.name)} WHERE ${Sql.ident(rs.column)} = CAST(? AS $type) LIMIT 2",
                    listOf(rs.value), maxRows = 2,
                )
                rs.multiple = r.rows.size > 1
                val first = r.rows.firstOrNull()
                rs.row = first?.let { row -> r.columns.mapIndexed { i, col -> col.name to row[i] } } ?: emptyList()
                rs.loading = false
                // Grafo multi-salto de relaciones desde este registro (entrantes y entidades conectadas).
                rs.relations = runCatching {
                    d.session.exploreRelations(rs.table.schema, rs.table.name, rs.column, rs.value, maxDepth = 3)
                }.getOrNull()
            } catch (e: Throwable) {
                rs.error = explain(e); rs.loading = false
            }
        }
    }

    /** Abre la tabla que referencia al registro, ya filtrada a las filas que apuntan a él. */
    fun openReferencing(ref: RefIn, value: String) {
        val known = db?.tables?.firstOrNull { it.schema == ref.schema && it.name == ref.table }
        val t = known ?: TableInfo(ref.schema, ref.table, RelKind.Table, 0, 0, null)
        openTable(t, Filter(ref.column, ref.type, FilterOp.Eq, value))
    }

    /** Abre un nodo descubierto por el explorador multi-salto de relaciones, filtrado si aplica. */
    fun openRelationNode(node: com.pgslate.android.db.RelationNode, hasValue: Boolean) {
        if (hasValue && node.count == 0L) return
        val known = db?.tables?.firstOrNull { it.schema == node.schema && it.name == node.table }
        val t = known ?: TableInfo(node.schema, node.table, RelKind.Table, 0, 0, null)
        val filter = if (hasValue && !node.filterValue.isNullOrEmpty()) {
            Filter(node.column, node.columnType, node.filterOp, node.filterValue)
        } else null
        openTable(t, filter)
    }

    /** Abre un registro específico desde la vista previa de relaciones. */
    fun openRelationPreview(node: com.pgslate.android.db.RelationNode, preview: com.pgslate.android.db.RelationPreviewRow) {
        val pkCol = preview.pkColumn
        val pkVal = preview.pkValue
        if (pkCol != null && pkVal != null) {
            val known = db?.tables?.firstOrNull { it.schema == node.schema && it.name == node.table }
            val t = known ?: TableInfo(node.schema, node.table, RelKind.Table, 0, 0, null)
            openTable(t, Filter(pkCol, preview.pkType ?: "text", FilterOp.Eq, pkVal))
        } else {
            openRelationNode(node, hasValue = true)
        }
    }

    /** Abre la tabla del registro filtrada a esa fila, para editarla ahí. */
    fun openRecordInTable(rs: RecordState) {
        val type = rs.detail?.columns?.firstOrNull { it.name == rs.column }?.type ?: "text"
        openTable(rs.table, Filter(rs.column, type, FilterOp.Eq, rs.value))
    }

    fun reloadTable(tableState: TableState? = table, keepPage: Boolean = false) {
        val ts = tableState ?: return
        val d = db ?: return
        ts.loading = true
        ts.error = null
        viewModelScope.launch {
            try {
                ts.detail = d.session.detail(ts.info)
                if (!keepPage) ts.offset = 0
                loadPage(ts)
            } catch (e: Throwable) {
                ts.error = explain(e); ts.loading = false
            }
        }
    }

    private fun orderClause(ts: TableState): String {
        ts.sort?.let { return " ORDER BY ${Sql.ident(it.column)} ${if (it.asc) "ASC" else "DESC"} NULLS LAST" }
        val pk = ts.detail?.pkColumns.orEmpty()
        return if (pk.isNotEmpty()) " ORDER BY " + pk.joinToString(", ") { Sql.ident(it.name) } else ""
    }

    private suspend fun loadPage(ts: TableState) {
        val d = db ?: return
        val detail = ts.detail ?: return
        val t = ts.info
        val clauses = ts.filters.map { it.clause() }.toMutableList()
        val searched = com.pgslate.android.db.Search.where(ts.search, detail.columns)
        if (searched != null) clauses += searched.first to null
        val where = if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ") { it.first }
        val params = ts.filters.mapNotNull { it.clause().second } + (searched?.second ?: emptyList())
        // Sin orden elegido, al buscar van primero las filas que coinciden sin errores.
        val rel = if (ts.sort == null) com.pgslate.android.db.Search.relevance(ts.search, detail.columns) else null
        val ctid = detail.pkColumns.isEmpty() && t.kind.editable
        val order = if (rel != null) " ORDER BY ${rel.first}" + orderClause(ts).replace(" ORDER BY ", ", ") else orderClause(ts)
        val sql = "SELECT ${if (ctid) "ctid::text AS \"__ctid\", " else ""}* FROM ${Sql.qualified(t.schema, t.name)}$where$order LIMIT ${PgSession.PAGE} OFFSET ${ts.offset}"
        ts.previewSql = "SELECT * FROM ${Sql.table(t.schema, t.name)}" +
            (if (ts.filters.isEmpty()) "" else "\nWHERE " + ts.filters.joinToString("\n  AND ") { it.preview() }) +
            (if (searched == null) "" else "\n-- búsqueda «${ts.search.trim()}» en todas las columnas (sin mayúsculas ni tildes, tolera un error)") +
            orderClause(ts).replace(" ORDER BY", "\nORDER BY").replace(" NULLS LAST", "") +
            "\nLIMIT ${PgSession.PAGE}" + (if (ts.offset > 0) " OFFSET ${ts.offset}" else "") + ";"
        try {
            ts.page = d.session.prepared(sql, params + (rel?.second ?: emptyList()))
            ts.hasCtid = ctid
            if (ts.filters.isEmpty() && searched == null && t.estRows > 200_000) {
                ts.total = t.estRows; ts.totalExact = false
            } else {
                val n = d.session.countOrNull("SELECT count(*) FROM ${Sql.qualified(t.schema, t.name)}$where", params)
                ts.total = n ?: t.estRows.takeIf { ts.filters.isEmpty() && searched == null }
                ts.totalExact = n != null
            }
        } catch (e: Throwable) {
            ts.error = explain(e, sql)
        } finally { ts.loading = false }
    }

    fun refreshPage(tableState: TableState? = table) {
        val ts = tableState ?: return
        ts.loading = true
        ts.error = null
        viewModelScope.launch { loadPage(ts) }
    }

    fun setSearch(ts: TableState, q: String) {
        if (q.trim() == ts.search.trim()) return
        ts.search = q; ts.offset = 0; refreshPage(ts)
    }

    fun addFilter(f: Filter) { val ts = table ?: return; ts.filters.add(f); ts.offset = 0; refreshPage(ts) }
    fun replaceFilter(old: Filter, new: Filter) {
        val ts = table ?: return
        val i = ts.filters.indexOf(old)
        if (i >= 0) ts.filters[i] = new else ts.filters.add(new)
        ts.offset = 0; refreshPage(ts)
    }

    /** Valores más comunes de una columna para sugerirlos en el editor SQL. Se guardan mientras la base esté abierta. */
    suspend fun columnValues(table: String, column: String): List<String> {
        val d = db ?: return emptyList()
        val key = "$table.$column".lowercase()
        d.valueCache[key]?.let { return it }
        val info = d.tables.firstOrNull {
            "${it.schema}.${it.name}".equals(table, true) || it.name.equals(table.substringAfterLast('.'), true)
        } ?: return emptyList()
        val v = runCatching { d.session.topValues(info, column, 15).map { it.first } }.getOrDefault(emptyList())
        d.valueCache[key] = v
        return v
    }

    suspend fun topValues(ts: TableState, column: String): List<Pair<String, Long>> =
        db?.session?.topValues(ts.info, column).orEmpty()

    fun removeFilter(f: Filter) { val ts = table ?: return; ts.filters.remove(f); ts.offset = 0; refreshPage(ts) }
    fun clearFilters() { val ts = table ?: return; ts.filters.clear(); ts.offset = 0; refreshPage(ts) }

    /** Ascendente, descendente y sin orden. */
    fun toggleSort(col: String) {
        val ts = table ?: return
        val s = ts.sort
        ts.sort = when {
            s?.column != col -> Sort(col, true)
            s.asc -> Sort(col, false)
            else -> null
        }
        ts.offset = 0
        refreshPage(ts)
    }

    fun page(delta: Int) {
        val ts = table ?: return
        val next = (ts.offset + delta * PgSession.PAGE).coerceAtLeast(0)
        if (next == ts.offset) return
        ts.offset = next
        refreshPage(ts)
    }

    fun rowKey(ts: TableState, row: Array<String?>): RowSql.RowKey? {
        val page = ts.page ?: return null
        val detail = ts.detail ?: return null
        if (ts.hasCtid) return RowSql.RowKey(emptyList(), emptyList(), row[0])
        val pk = detail.pkColumns
        if (pk.isEmpty()) return null
        val idx = pk.map { c -> page.columns.indexOfFirst { it.name == c.name } }
        if (idx.any { it < 0 }) return null
        return RowSql.RowKey(pk, idx.map { row[it] }, null)
    }

    /** Ejecuta una sentencia de fila; devuelve el error explicado o null si salió bien. */
    suspend fun runRow(stmt: RowSql.Stmt, okMsg: String, expectOne: Boolean): Explained? {
        val d = db ?: return null
        return try {
            val r = d.session.prepared(stmt.sql, stmt.params)
            if (expectOne && r.updateCount == 0) {
                Explained("La fila ya no existe", "Nadie se modificó: otra sesión pudo haberla cambiado o borrado.", "Recarga la tabla.", null, original = "0 filas afectadas")
            } else {
                record(stmt.preview, true, r.millis, r.updateCount.coerceAtLeast(0))
                toast.show(okMsg)
                table?.let { refreshPage(it) }
                null
            }
        } catch (e: Throwable) {
            record(stmt.preview, false, 0, 0)
            explain(e, stmt.sql)
        }
    }

    /** Ejecuta DDL en una transacción. */
    suspend fun runDdl(statements: List<String>, okMsg: String, reload: Boolean = true): Explained? {
        val d = db ?: return null
        return try {
            val ms = d.session.transaction(statements)
            record(statements.joinToString("\n"), true, ms, 0)
            toast.show(okMsg)
            if (reload) {
                table?.let { reloadTable(it, keepPage = true) }
                loadTables()
            }
            null
        } catch (e: Throwable) {
            record(statements.joinToString("\n"), false, 0, 0)
            explain(e, statements.joinToString("\n"))
        }
    }

    fun onTableRenamed(newName: String) {
        val ts = table ?: return
        val oldName = ts.info.name
        ts.info = ts.info.copy(name = newName)
        if (ts.title == oldName) ts.title = newName
        reloadTable(ts)
        loadTables()
    }

    fun onTableDropped() {
        val d = db
        val ts = table
        if (d != null && ts != null) {
            d.tableTabs.removeAll { it.info.schema == ts.info.schema && it.info.name == ts.info.name }
            if (d.tableTabs.isEmpty()) {
                d.activeTableTab = 0
                if (stack.lastOrNull() is Screen.Table) back()
            } else {
                d.activeTableTab = d.activeTableTab.coerceIn(0, d.tableTabs.lastIndex)
                val next = d.tableTabs[d.activeTableTab]
                if (next.detail == null && !next.loading) reloadTable(next, keepPage = true)
            }
        } else {
            back()
        }
        loadTables()
    }

    // ---------- Editor SQL ----------

    fun runSql() {
        val ds = db ?: return
        // Los resultados van a la pestaña desde la que se ejecutó, aunque mientras tanto se cambie de pestaña.
        val d = ds.doc
        val sel = d.query.selection
        val selected = if (!sel.collapsed) d.query.text.substring(sel.min, sel.max).trim() else ""
        val sql = if (selected.any { it.isWhitespace() }) selected else d.query.text.trim()
        if (sql.isEmpty() || d.running) return
        if (ds.docs.any { it.running }) { toast.show("Espera a que termine la consulta de la otra pestaña", Tone.Warn); return }
        d.running = true
        d.sqlError = null
        d.ranSql = sql
        sqlJob = viewModelScope.launch {
            try {
                val r = ds.session.execute(sql)
                d.result = r
                record(sql, true, r.millis, if (r.hasRows) r.rows.size else r.updateCount)
                if (!r.hasRows) toast.show(
                    if (r.updateCount > 0) "${r.updateCount} ${if (r.updateCount == 1) "fila afectada" else "filas afectadas"}" else "Listo · ${r.millis} ms",
                )
                if (Regex("^\\s*(create|alter|drop|truncate|comment)\\b", RegexOption.IGNORE_CASE).containsMatchIn(sql)) loadTables()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // La posición es relativa al texto ejecutado.
                d.sqlError = explain(e, sql)
                d.result = null
                record(sql, false, 0, 0)
            } finally { d.running = false }
        }
    }

    fun cancelSql() { db?.session?.cancel() }

    fun setQuery(sql: String, run: Boolean = false) {
        val d = db ?: return
        // No se pisa lo que ya estaba escrito: si la pestaña tiene otra consulta, se abre una nueva.
        if (d.query.text.isNotBlank() && d.query.text.trim() != sql.trim()) newTab()
        d.query = TextFieldValue(sql, TextRange(sql.length))
        d.tab = 1
        d.sqlError = null
        if (run) runSql()
    }

    /** Sustituye el nombre equivocado por el sugerido en el SQL ("¿Quisiste decir…?") y lo vuelve a ejecutar. */
    fun applySuggestion(name: String) {
        val d = db ?: return
        val e = d.sqlError ?: return
        val pos = e.position ?: return
        val text = d.ranSql
        if (pos !in text.indices) return
        val end = (pos until text.length).firstOrNull { !(text[it].isLetterOrDigit() || text[it] == '_' || text[it] == '"' || text[it] == '.') } ?: text.length
        val token = text.substring(pos, end)
        // En "c.nombre" solo se cambia la última parte.
        val prefix = if ('.' in token) token.substringBeforeLast('.') + "." else ""
        val fixed = text.substring(0, pos) + prefix + Sql.ident(name) + text.substring(end)
        val full = d.query.text
        val newFull = if (full.trim() == text) fixed else full.replaceFirst(text, fixed)
        d.query = TextFieldValue(newFull, TextRange(newFull.length))
        d.sqlError = null
        runSql()
    }

    // ---------- Historial ----------

    private fun record(sql: String, ok: Boolean, ms: Long, rows: Int) {
        val d = db ?: return
        history.add(0, HistoryEntry(sql, System.currentTimeMillis(), ok, ms, rows, d.profile.id))
        // Se guardan las últimas 300 por conexión más todas las guardadas.
        val keep = history.filter { it.saved || it.connectionId != d.profile.id } +
            history.filter { !it.saved && it.connectionId == d.profile.id }.take(300)
        val ordered = history.filter { it in keep }
        history.clear(); history.addAll(ordered)
        persistHistory()
    }

    private fun persistHistory() {
        val snap = history.toList()
        viewModelScope.launch(Dispatchers.IO) { historyStore.save(snap) }
    }

    fun saveQuery(e: HistoryEntry, title: String) {
        val i = history.indexOf(e)
        if (i >= 0) history[i] = e.copy(saved = true, title = title) else history.add(0, e.copy(saved = true, title = title))
        persistHistory()
        toast.show("Consulta guardada")
    }

    fun saveCurrentQuery(title: String) {
        val d = db ?: return
        val sql = d.query.text.trim()
        if (sql.isEmpty()) return
        history.add(0, HistoryEntry(sql, System.currentTimeMillis(), true, 0, 0, d.profile.id, saved = true, title = title))
        persistHistory()
        toast.show("Consulta guardada")
    }

    fun deleteHistory(e: HistoryEntry) {
        val i = history.indexOf(e)
        if (i < 0) return
        history.removeAt(i)
        persistHistory()
        toast.show(if (e.saved) "Consulta eliminada" else "Quitada del historial", Tone.Info, "Deshacer") {
            history.add(i.coerceAtMost(history.size), e); persistHistory()
        }
    }

    fun copied() = toast.show("Copiado")

    override fun onCleared() {
        db?.let { d -> if (tabsLoaded) savedTabs[d.profile.id] = snapshotTabs(d); runCatching { tabsStore.save(savedTabs.toMap()) } }
        closeSession()
    }

    @Suppress("unused")
    private fun colByName(ts: TableState, n: String): ColumnInfo? = ts.detail?.columns?.firstOrNull { it.name == n }
}
