package com.pgslate.android.db

import com.pgslate.android.util.Fuzzy

/**
 * Búsqueda en los datos de una tabla, hecha por el servidor y sin extensiones: une el texto de todas las
 * columnas de la fila, le quita tildes y mayúsculas, y busca cada palabra. Las palabras de 4 letras o más
 * también se buscan con un error de dedo (una letra cambiada, de más, de menos o dos letras volteadas).
 */
object Search {
    private const val FROM = "ÁÀÂÄÃÉÈÊËÍÌÎÏÓÒÔÖÕÚÙÛÜÑÇáàâäãéèêëíìîïóòôöõúùûüñç"
    private const val TO = "aaaaaeeeeiiiiooooouuuuncaaaaaeeeeiiiiooooouuuunc"

    private val SKIP_TYPES = setOf("bytea")

    /** Texto normalizado de toda la fila. */
    fun rowText(columns: List<ColumnInfo>): String {
        val parts = columns.filter { it.baseType !in SKIP_TYPES }.joinToString(", ") { Sql.ident(it.name) + "::text" }
        return "lower(translate(concat_ws(' ', $parts), '$FROM', '$TO'))"
    }

    private fun words(q: String) = Fuzzy.norm(q).split(' ').map { it.trim() }.filter { it.isNotEmpty() }

    private fun esc(ch: Char) = when (ch) { '%', '_', '\\' -> "\\$ch"; else -> ch.toString() }

    /** Patrones LIKE de una palabra: la exacta y, si es larga, sus variantes con un error. */
    private fun patterns(w: String): List<String> {
        val c = w.map { esc(it) }
        val out = linkedSetOf(c.joinToString(""))
        if (w.length >= 4) {
            for (i in c.indices) {
                out += (c.take(i) + "_" + c.drop(i + 1)).joinToString("")          // letra cambiada
                out += (c.take(i) + "_" + c.drop(i)).joinToString("")              // le falta una letra
                if (w.length > 4) out += (c.take(i) + c.drop(i + 1)).joinToString("") // le sobra una letra
                if (i < c.size - 1) out += (c.take(i) + c[i + 1] + c[i] + c.drop(i + 2)).joinToString("") // volteadas
            }
        }
        return out.map { "%$it%" }
    }

    private fun array(items: List<String>) =
        "{" + items.joinToString(",") { "\"" + it.replace("\\", "\\\\").replace("\"", "\\\"") + "\"" } + "}"

    /** Condición WHERE (una por palabra, todas deben aparecer) con sus parámetros. */
    fun where(q: String, columns: List<ColumnInfo>): Pair<String, List<String>>? {
        val ws = words(q)
        if (ws.isEmpty() || columns.isEmpty()) return null
        val expr = rowText(columns)
        return ws.joinToString(" AND ") { "$expr LIKE ANY (CAST(? AS text[]))" } to ws.map { array(patterns(it)) }
    }

    /** Orden por relevancia: primero las filas donde las palabras aparecen tal cual (sin errores). */
    fun relevance(q: String, columns: List<ColumnInfo>): Pair<String, List<String>>? {
        val ws = words(q)
        if (ws.isEmpty() || columns.isEmpty()) return null
        return "(${rowText(columns)} LIKE ALL (CAST(? AS text[]))) DESC" to listOf(array(ws.map { "%" + it.map { ch -> esc(ch) }.joinToString("") + "%" }))
    }
}
