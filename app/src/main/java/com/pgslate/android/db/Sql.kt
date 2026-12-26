package com.pgslate.android.db

/** Utilidades para armar SQL legible y seguro. */
object Sql {
    private val plain = Regex("^[a-z_][a-z0-9_$]*$")

    val reserved = setOf(
        "all", "analyse", "analyze", "and", "any", "array", "as", "asc", "asymmetric", "both", "case", "cast",
        "check", "collate", "column", "constraint", "create", "current_catalog", "current_date", "current_role",
        "current_time", "current_timestamp", "current_user", "default", "deferrable", "desc", "distinct", "do",
        "else", "end", "except", "false", "fetch", "for", "foreign", "from", "grant", "group", "having", "in",
        "initially", "intersect", "into", "lateral", "leading", "limit", "localtime", "localtimestamp", "not",
        "null", "offset", "on", "only", "or", "order", "placing", "primary", "references", "returning", "select",
        "session_user", "some", "symmetric", "table", "then", "to", "trailing", "true", "union", "unique", "user",
        "using", "variadic", "when", "where", "window", "with", "authorization", "binary", "collation", "concurrently",
        "cross", "current_schema", "freeze", "full", "ilike", "inner", "is", "isnull", "join", "left", "like",
        "natural", "notnull", "outer", "overlaps", "right", "similar", "tablesample", "verbose",
    )

    fun ident(s: String): String =
        if (plain.matches(s) && s !in reserved) s else "\"" + s.replace("\"", "\"\"") + "\""

    fun table(schema: String, name: String) =
        if (schema == "public") ident(name) else ident(schema) + "." + ident(name)

    /** Siempre con esquema, para consultas internas. */
    fun qualified(schema: String, name: String) = ident(schema) + "." + ident(name)

    fun literal(v: String?): String = if (v == null) "NULL" else "'" + v.replace("'", "''") + "'"

    /** Tipos cuyos valores se pueden escribir sin comillas en el SQL de vista previa. */
    fun isNumeric(type: String) = type.startsWith("int") || type in setOf(
        "integer", "bigint", "smallint", "numeric", "real", "double precision", "oid",
    ) || type.startsWith("numeric") || type.startsWith("decimal")
}

enum class FilterOp(val label: String, val needsValue: Boolean = true) {
    Eq("es igual a"), Ne("es distinto de"), Contains("contiene"), StartsWith("empieza con"),
    Gt("mayor que"), Ge("mayor o igual que"), Lt("menor que"), Le("menor o igual que"),
    In("está en"), IsNull("está vacío (NULL)", false), NotNull("no está vacío", false);
}

data class Filter(val column: String, val type: String, val op: FilterOp, val value: String = "") {
    private fun parseInItems(): List<String> {
        val t = value.trim()
        if (t.startsWith("[")) {
            val arr = runCatching { org.json.JSONArray(t) }.getOrNull()
            if (arr != null) return List(arr.length()) { arr.optString(it) }.filter { it.isNotEmpty() }
        }
        return value.split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Fragmento con parámetro y su valor (si lleva). */
    fun clause(): Pair<String, String?> {
        val c = Sql.ident(column)
        return when (op) {
            FilterOp.Eq -> "$c = CAST(? AS $type)" to value
            FilterOp.Ne -> "$c IS DISTINCT FROM CAST(? AS $type)" to value
            FilterOp.Gt -> "$c > CAST(? AS $type)" to value
            FilterOp.Ge -> "$c >= CAST(? AS $type)" to value
            FilterOp.Lt -> "$c < CAST(? AS $type)" to value
            FilterOp.Le -> "$c <= CAST(? AS $type)" to value
            FilterOp.Contains -> "$c::text ILIKE ?" to "%" + escapeLike(value) + "%"
            FilterOp.StartsWith -> "$c::text ILIKE ?" to escapeLike(value) + "%"
            FilterOp.In -> {
                val items = parseInItems()
                when (items.size) {
                    0 -> "1 = 0" to null
                    1 -> "$c = CAST(? AS $type)" to items.first()
                    else -> {
                        val json = org.json.JSONArray(items).toString()
                        "$c = ANY(ARRAY(SELECT CAST(e AS $type) FROM jsonb_array_elements_text(CAST(? AS jsonb)) AS _t(e)))" to json
                    }
                }
            }
            FilterOp.IsNull -> "$c IS NULL" to null
            FilterOp.NotNull -> "$c IS NOT NULL" to null
        }
    }

    /** Versión legible para mostrar el SQL que se ejecuta. */
    fun preview(): String {
        val c = Sql.ident(column)
        val lit = if (Sql.isNumeric(type) && value.toDoubleOrNull() != null) value else Sql.literal(value)
        return when (op) {
            FilterOp.Eq -> "$c = $lit"
            FilterOp.Ne -> "$c <> $lit"
            FilterOp.Gt -> "$c > $lit"
            FilterOp.Ge -> "$c >= $lit"
            FilterOp.Lt -> "$c < $lit"
            FilterOp.Le -> "$c <= $lit"
            FilterOp.Contains -> "$c::text ILIKE " + Sql.literal("%$value%")
            FilterOp.StartsWith -> "$c::text ILIKE " + Sql.literal("$value%")
            FilterOp.In -> {
                val items = parseInItems()
                if (items.size == 1) {
                    val v = items.first()
                    val oneLit = if (Sql.isNumeric(type) && v.toDoubleOrNull() != null) v else Sql.literal(v)
                    "$c = $oneLit"
                } else {
                    val shown = items.take(5).joinToString(", ") { v ->
                        if (Sql.isNumeric(type) && v.toDoubleOrNull() != null) v else Sql.literal(v)
                    }
                    val extra = if (items.size > 5) ", … +${items.size - 5}" else ""
                    "$c IN ($shown$extra)"
                }
            }
            FilterOp.IsNull -> "$c IS NULL"
            FilterOp.NotNull -> "$c IS NOT NULL"
        }
    }

    val chipLabel: String
        get() = when {
            !op.needsValue -> "$column ${op.label}"
            op == FilterOp.In -> {
                val items = parseInItems()
                val shown = if (items.size > 3) "(${items.take(3).joinToString(", ")}, … +${items.size - 3})" else "(${items.joinToString(", ")})"
                "$column ${op.label} $shown"
            }
            else -> "$column ${op.label} $value"
        }

    private fun escapeLike(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}

data class Sort(val column: String, val asc: Boolean)
