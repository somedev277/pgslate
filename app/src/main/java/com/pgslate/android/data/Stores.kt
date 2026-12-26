package com.pgslate.android.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class ConnectionStore(context: Context) {
    private val file = File(context.filesDir, "connections.json")

    fun load(): List<ConnectionProfile> = runCatching {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            ConnectionProfile.fromJson(o, Crypto.decrypt(o.optString("password")))
        }
    }.getOrDefault(emptyList())

    fun save(list: List<ConnectionProfile>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson(Crypto.encrypt(it.password))) }
        file.writeText(arr.toString())
    }
}

data class HistoryEntry(
    val sql: String,
    val at: Long,
    val ok: Boolean,
    val millis: Long,
    val rows: Int,
    val connectionId: String,
    val saved: Boolean = false,
    val title: String = "",
)

/** Historial y consultas guardadas, por conexión. */
class HistoryStore(context: Context) {
    private val file = File(context.filesDir, "history.json")

    fun load(): List<HistoryEntry> = runCatching {
        val arr = JSONArray(file.readText())
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            HistoryEntry(
                o.getString("sql"), o.getLong("at"), o.getBoolean("ok"), o.optLong("ms"),
                o.optInt("rows"), o.optString("conn"), o.optBoolean("saved"), o.optString("title"),
            )
        }
    }.getOrDefault(emptyList())

    fun save(list: List<HistoryEntry>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().apply {
                put("sql", it.sql); put("at", it.at); put("ok", it.ok); put("ms", it.millis)
                put("rows", it.rows); put("conn", it.connectionId); put("saved", it.saved); put("title", it.title)
            })
        }
        file.writeText(arr.toString())
    }
}

data class SavedTab(val id: String, val title: String, val text: String)
data class SavedTabs(val active: Int, val tabs: List<SavedTab>)

/** Pestañas del editor SQL por conexión: se guardan solas y duran hasta que se cierran. */
class SqlTabsStore(context: Context) {
    private val file = File(context.filesDir, "sql_tabs.json")

    fun load(): Map<String, SavedTabs> = runCatching {
        val o = JSONObject(file.readText())
        o.keys().asSequence().associateWith { k ->
            val e = o.getJSONObject(k)
            val arr = e.getJSONArray("tabs")
            SavedTabs(e.optInt("active"), (0 until arr.length()).map {
                val t = arr.getJSONObject(it)
                SavedTab(t.getString("id"), t.optString("title"), t.optString("text"))
            })
        }
    }.getOrDefault(emptyMap())

    fun save(all: Map<String, SavedTabs>) {
        val o = JSONObject()
        all.forEach { (k, v) ->
            o.put(k, JSONObject().apply {
                put("active", v.active)
                put("tabs", JSONArray().apply {
                    v.tabs.forEach { t -> put(JSONObject().apply { put("id", t.id); put("title", t.title); put("text", t.text) }) }
                })
            })
        }
        // Se escribe aparte y se reemplaza de golpe: si la app muere a la mitad no se pierden las pestañas.
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }
}

data class TableUsage(val count: Int, val lastUsed: Long)

/** Frecuencia y último uso de cada tabla, por conexión/base/esquema/tabla. */
class TableUsageStore(context: Context) {
    private val file = File(context.filesDir, "table_usage.json")

    fun load(): Map<String, TableUsage> = runCatching {
        val o = JSONObject(file.readText())
        o.keys().asSequence().associateWith { k ->
            val e = o.getJSONObject(k)
            TableUsage(e.optInt("count", 0), e.optLong("at", 0L))
        }
    }.getOrDefault(emptyMap())

    fun save(all: Map<String, TableUsage>) {
        val o = JSONObject()
        all.forEach { (k, v) ->
            o.put(k, JSONObject().apply {
                put("count", v.count)
                put("at", v.lastUsed)
            })
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }
}

data class SavedTableFilter(val column: String, val type: String, val op: String, val value: String)
data class SavedTableTab(
    val id: String,
    val title: String,
    val schema: String,
    val table: String,
    val kind: String,
    val filters: List<SavedTableFilter>,
    val sortColumn: String?,
    val sortAsc: Boolean,
    val search: String,
    val offset: Int,
    val segment: Int,
)
data class SavedTableTabs(val active: Int, val tabs: List<SavedTableTab>)

/** Pestañas de tablas abiertas por conexión y base: se guardan solas hasta que se cierran. */
class TableTabsStore(context: Context) {
    private val file = File(context.filesDir, "table_tabs.json")

    fun load(): Map<String, SavedTableTabs> = runCatching {
        val o = JSONObject(file.readText())
        o.keys().asSequence().associateWith { k ->
            val e = o.getJSONObject(k)
            val arr = e.getJSONArray("tabs")
            SavedTableTabs(
                e.optInt("active"),
                (0 until arr.length()).map { idx ->
                    val t = arr.getJSONObject(idx)
                    val fArr = t.optJSONArray("filters") ?: JSONArray()
                    val filters = (0 until fArr.length()).map { fi ->
                        val f = fArr.getJSONObject(fi)
                        SavedTableFilter(
                            f.getString("column"),
                            f.optString("type", "text"),
                            f.optString("op", "eq"),
                            f.optString("value"),
                        )
                    }
                    SavedTableTab(
                        id = t.getString("id"),
                        title = t.optString("title", t.optString("table")),
                        schema = t.optString("schema", "public"),
                        table = t.getString("table"),
                        kind = t.optString("kind", "Table"),
                        filters = filters,
                        sortColumn = t.optString("sortColumn").ifBlank { null },
                        sortAsc = t.optBoolean("sortAsc", true),
                        search = t.optString("search"),
                        offset = t.optInt("offset", 0),
                        segment = t.optInt("segment", 0),
                    )
                },
            )
        }
    }.getOrDefault(emptyMap())

    fun save(all: Map<String, SavedTableTabs>) {
        val o = JSONObject()
        all.forEach { (k, v) ->
            o.put(k, JSONObject().apply {
                put("active", v.active)
                put("tabs", JSONArray().apply {
                    v.tabs.forEach { t ->
                        put(JSONObject().apply {
                            put("id", t.id)
                            put("title", t.title)
                            put("schema", t.schema)
                            put("table", t.table)
                            put("kind", t.kind)
                            put("filters", JSONArray().apply {
                                t.filters.forEach { f ->
                                    put(JSONObject().apply {
                                        put("column", f.column)
                                        put("type", f.type)
                                        put("op", f.op)
                                        put("value", f.value)
                                    })
                                }
                            })
                            put("sortColumn", t.sortColumn ?: "")
                            put("sortAsc", t.sortAsc)
                            put("search", t.search)
                            put("offset", t.offset)
                            put("segment", t.segment)
                        })
                    }
                })
            })
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(file)
    }
}
