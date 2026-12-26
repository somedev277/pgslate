package com.pgslate.android.util

import com.pgslate.android.db.SchemaFk
import com.pgslate.android.db.Sql

/**
 * Autocompletado del editor SQL según el lugar donde está el cursor o la palabra seleccionada
 * (doble toque): tablas después de FROM/JOIN (con soporte multi-esquema), columnas de las tablas
 * de esa consulta, operadores, valores reales, condiciones de JOIN y reemplazos al seleccionar.
 */
object SqlAssist {

    enum class Kind { Table, Column, Keyword, Operator, Value, Snippet }

    /**
     * Una sugerencia. Al aceptarla se reemplaza el texto entre [start] y [end] (o el cursor si [end] < 0)
     * por [insert]; [back] deja el cursor esas letras antes del final (por ejemplo, dentro de paréntesis).
     */
    data class Item(
        val label: String,
        val insert: String,
        val kind: Kind,
        val start: Int,
        val back: Int = 0,
        val noSpace: Boolean = false,
        val end: Int = -1,
    )

    /** Columna cuyo valor se está escribiendo o reemplazando (para pedir sus valores frecuentes). */
    data class ValueTarget(val table: String, val column: String, val like: Boolean) {
        val key get() = "$table.$column".lowercase()
    }

    class Result(
        val items: List<Item>,
        val valueTarget: ValueTarget?,
        /** La sentencia ya tiene su punto y coma después del cursor. */
        val closed: Boolean,
        /** Hay algo escrito antes del cursor en esta sentencia (al aceptar se pone el ; si falta). */
        val started: Boolean,
    )

    class Schema(
        val columns: Map<String, List<String>>,
        val fks: List<SchemaFk>,
        val frequentTables: List<String> = emptyList(),
    )

    // ---------- Lectura del texto ----------

    private enum class T { Word, Str, Num, Sym, Semi }

    private class Tok(val t: T, val text: String, val start: Int, val end: Int, val open: Boolean = false) {
        val low = text.lowercase()
        val kw get() = t == T.Word && low in KEYWORDS
        val ident get() = t == T.Word && low !in KEYWORDS
    }

    private val KEYWORDS = setOf(
        "select", "from", "where", "and", "or", "not", "insert", "into", "values", "update", "set", "delete",
        "join", "left", "right", "inner", "outer", "full", "cross", "on", "group", "order", "by", "having",
        "limit", "offset", "as", "distinct", "is", "null", "in", "like", "ilike", "between", "asc", "desc",
        "returning", "with", "true", "false", "exists", "union", "all", "case", "when", "then", "else", "end",
        "create", "table", "alter", "drop", "truncate", "using", "natural", "nulls", "first", "last",
    )

    private val JOIN_MODS = setOf("left", "right", "inner", "outer", "full", "cross")
    private val JOIN_OPTIONS = listOf("JOIN", "LEFT JOIN", "RIGHT JOIN", "INNER JOIN", "FULL JOIN")

    /** Lee todo el texto. Devuelve null si el cursor está dentro de un comentario. */
    private fun tokenize(s: String, cursor: Int): List<Tok>? {
        val out = ArrayList<Tok>()
        var i = 0
        val n = s.length
        while (i < n) {
            val ch = s[i]
            when {
                ch.isWhitespace() -> i++
                ch == '-' && i + 1 < n && s[i + 1] == '-' -> {
                    val e = s.indexOf('\n', i).let { if (it < 0) n else it }
                    if (cursor in (i + 1)..e) return null
                    i = e
                }
                ch == '/' && i + 1 < n && s[i + 1] == '*' -> {
                    val e = s.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    if (cursor in (i + 1) until e.coerceAtLeast(i + 2)) return null
                    i = e
                }
                ch == '\'' -> {
                    var j = i + 1
                    var closed = false
                    while (j < n) {
                        if (s[j] == '\'') { if (j + 1 < n && s[j + 1] == '\'') { j += 2; continue }; closed = true; j++; break }
                        j++
                    }
                    out += Tok(T.Str, s.substring(i, j), i, j, open = !closed)
                    i = j
                }
                ch == '"' -> {
                    val e = s.indexOf('"', i + 1).let { if (it < 0) n else it + 1 }
                    var j = e
                    while (j < n && (s[j].isLetterOrDigit() || s[j] == '_' || s[j] == '.' || s[j] == '$' || s[j] == '*')) j++
                    out += Tok(T.Word, s.substring(i, j), i, j)
                    i = j
                }
                ch.isDigit() -> {
                    var j = i
                    while (j < n && (s[j].isDigit() || s[j] == '.')) j++
                    out += Tok(T.Num, s.substring(i, j), i, j)
                    i = j
                }
                ch.isLetter() || ch == '_' -> {
                    var j = i
                    while (j < n && (s[j].isLetterOrDigit() || s[j] == '_' || s[j] == '.' || s[j] == '$' || s[j] == '"' || s[j] == '*')) j++
                    out += Tok(T.Word, s.substring(i, j), i, j)
                    i = j
                }
                ch == ';' -> { out += Tok(T.Semi, ";", i, i + 1); i++ }
                ch in "<>=!" -> {
                    var j = i
                    while (j < n && s[j] in "<>=!") j++
                    out += Tok(T.Sym, s.substring(i, j), i, j)
                    i = j
                }
                else -> { out += Tok(T.Sym, ch.toString(), i, i + 1); i++ }
            }
        }
        return out
    }

    private fun bare(name: String): String = name.substringAfterLast('.').trim('"')
    private fun unquote(name: String): String = name.split('.').joinToString(".") { it.trim('"') }
    private fun qualIdent(name: String): String = name.split('.').joinToString(".") { Sql.ident(it.trim('"')) }

    private class Ref(val table: String, val alias: String?) {
        val qual get() = alias ?: table
    }

    /** Tablas (con su alias) que menciona la sentencia, en orden. */
    private fun tablesOf(toks: List<Tok>): List<Ref> {
        val refs = ArrayList<Ref>()
        var i = 0
        while (i < toks.size) {
            val t = toks[i]
            if (t.t == T.Word && t.low in setOf("from", "join", "update", "into")) {
                var j = i + 1
                while (j < toks.size) {
                    val name = toks[j]
                    if (!name.ident) break
                    var alias: String? = null
                    var k = j + 1
                    if (k < toks.size && toks[k].low == "as") k++
                    if (k < toks.size && toks[k].ident) { alias = toks[k].text; k++ }
                    refs += Ref(unquote(name.text), alias?.trim('"'))
                    if (t.low == "from" && k < toks.size && toks[k].text == ",") { j = k + 1; continue }
                    j = k
                    break
                }
                i = maxOf(i + 1, j)
            } else i++
        }
        return refs
    }

    private fun resolveTableCols(cols: Map<String, List<String>>, name: String): List<String> {
        val clean = unquote(name)
        cols.entries.firstOrNull { it.key.equals(clean, true) }?.let { return it.value }
        val b = bare(clean)
        return cols.entries.firstOrNull { bare(it.key).equals(b, true) }?.value.orEmpty()
    }

    private fun orderedTables(schema: Schema, preferSchema: String? = null): List<String> {
        val freqIdx = schema.frequentTables.withIndex().associate { it.value.lowercase() to it.index }
        return schema.columns.keys.sortedWith(
            compareBy<String> { k ->
                if (preferSchema != null) {
                    val sch = if ('.' in k) k.substringBefore('.') else "public"
                    if (sch.equals(preferSchema, true)) 0 else 1
                } else 0
            }.thenBy { k ->
                freqIdx[k.lowercase()] ?: freqIdx[bare(k).lowercase()] ?: Int.MAX_VALUE
            }.thenBy { '.' in it }
                .thenBy { it.lowercase() },
        )
    }

    private fun clauseAt(prior: List<Tok>): Pair<String, List<Tok>> {
        var clause = ""
        var since = ArrayList<Tok>()
        for ((i, t) in prior.withIndex()) {
            val l = t.low
            val newClause = when {
                t.t != T.Word -> null
                l == "by" && i > 0 && prior[i - 1].low in setOf("group", "order") -> prior[i - 1].low + " by"
                l in setOf("select", "from", "join", "on", "where", "having", "limit", "offset", "set", "into", "update", "values", "returning") -> l
                else -> null
            }
            if (newClause != null) { clause = newClause; since = ArrayList(); continue }
            if (l == "group" || l == "order") continue
            if (t.t == T.Word && l in setOf("and", "or") && clause in setOf("where", "on", "having")) {
                if (since.any { it.low == "between" } && since.lastOrNull()?.low != "between") { since.add(t); continue }
                since = ArrayList(); continue
            }
            since.add(t)
        }
        return clause to since
    }

    // ---------- Sugerencias con cursor ----------

    fun suggest(text: String, cursor: Int, schema: Schema, values: List<String>?): Result {
        val toks = tokenize(text, cursor) ?: return Result(emptyList(), null, true, false)
        val semiBefore = toks.lastOrNull { it.t == T.Semi && it.end <= cursor }
        val semiAfter = toks.firstOrNull { it.t == T.Semi && it.start >= cursor }
        val from = semiBefore?.end ?: 0
        val to = semiAfter?.start ?: text.length
        val stmt = toks.filter { it.t != T.Semi && it.start >= from && it.start < to }

        val cur = stmt.firstOrNull { it.start < cursor && cursor <= it.end && (it.t == T.Word || (it.t == T.Str && (it.open || cursor < it.end))) }
        val inString = cur?.t == T.Str
        val word = when {
            cur == null -> ""
            inString -> text.substring(cur.start + 1, cursor)
            else -> text.substring(cur.start, cursor)
        }
        val wordStart = cur?.start ?: cursor
        val prior = stmt.filter { it.end <= wordStart }
        val afterToks = stmt.filter { it.start >= cursor }
        val started = prior.isNotEmpty() || (word.isNotEmpty() && !inString)
        val refs = tablesOf(stmt)

        val main = forContext(prior, afterToks, refs, schema, word, wordStart, inString, values)
        var items = rank(main.first, word, inString)
        var target = main.second

        if (!inString && word.isNotEmpty() && cursor == (cur?.end ?: cursor) && isComplete(word, schema, refs)) {
            val asTok = Tok(T.Word, word, wordStart, cursor)
            val next = forContext(prior + asTok, afterToks, refs, schema, "", cursor, false, values)
            val longer = items.filter { !it.label.equals(word, true) }
            items = (next.first + longer).distinctBy { it.label.lowercase() }
            if (target == null) target = next.second
        }
        return Result(items.take(24), target, semiAfter != null, started)
    }

    // ---------- Sugerencias al seleccionar / doble toque ----------

    /**
     * Cuando el usuario selecciona algo (por ejemplo con doble toque en un operador, tabla, columna
     * o palabra clave), ofrece reemplazos directos en contexto.
     */
    fun suggestSelection(text: String, selStart: Int, selEnd: Int, schema: Schema, values: List<String>?): Result {
        var s = minOf(selStart, selEnd).coerceIn(0, text.length)
        var e = maxOf(selStart, selEnd).coerceIn(0, text.length)
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        if (s >= e) return Result(emptyList(), null, true, false)

        val toks = tokenize(text, s) ?: return Result(emptyList(), null, true, false)
        val semiBefore = toks.lastOrNull { it.t == T.Semi && it.end <= s }
        val semiAfter = toks.firstOrNull { it.t == T.Semi && it.start >= e }
        val from = semiBefore?.end ?: 0
        val to = semiAfter?.start ?: text.length
        val stmt = toks.filter { it.t != T.Semi && it.start >= from && it.start < to }
        if (stmt.isEmpty()) return Result(emptyList(), null, true, false)

        val tokIdx = stmt.indexOfFirst { it.end > s && it.start < e }
        if (tokIdx < 0) return Result(emptyList(), null, true, false)
        val tok = stmt[tokIdx]
        val prior = stmt.subList(0, tokIdx)
        val refs = tablesOf(stmt)
        val (clause, since) = clauseAt(prior)
        val cols = schema.columns
        fun rep(label: String, insert: String, kind: Kind, rStart: Int = tok.start, rEnd: Int = tok.end, back: Int = 0) =
            Item(label, insert, kind, start = rStart, back = back, noSpace = true, end = rEnd)

        // 1. JOIN / LEFT JOIN / RIGHT JOIN / INNER JOIN / FULL JOIN
        if (tok.low == "join" || tok.low in JOIN_MODS) {
            var rStart = tok.start
            var rEnd = tok.end
            var i = tokIdx
            while (i > 0 && stmt[i - 1].low in JOIN_MODS) { i--; rStart = stmt[i].start }
            var j = tokIdx
            while (j + 1 < stmt.size && (stmt[j + 1].low in JOIN_MODS || stmt[j + 1].low == "join")) { j++; rEnd = stmt[j].end }
            val current = text.substring(rStart, rEnd).replace(Regex("\\s+"), " ").trim()
            val items = JOIN_OPTIONS.filter { !it.equals(current, true) }
                .map { rep(it, it, Kind.Keyword, rStart, rEnd) }
            return Result(items, null, semiAfter != null, true)
        }

        // 2. AND / OR
        if (tok.low == "and" || tok.low == "or") {
            val alt = if (tok.low == "and") "OR" else "AND"
            return Result(listOf(rep(alt, alt, Kind.Keyword)), null, semiAfter != null, true)
        }

        // 3. ASC / DESC
        if (tok.low == "asc" || tok.low == "desc") {
            val alt = if (tok.low == "asc") "DESC" else "ASC"
            return Result(listOf(rep(alt, alt, Kind.Keyword)), null, semiAfter != null, true)
        }

        // 4. Operadores de comparación (=, <>, !=, >, <, >=, <=, LIKE, ILIKE, IN, BETWEEN, IS [NOT] NULL)
        val isCompOp = (tok.t == T.Sym && (tok.text in OPS || tok.text == "!=")) ||
            tok.low in setOf("like", "ilike", "in", "between", "is")
        if (isCompOp) {
            var rEnd = tok.end
            if (tok.low == "is") {
                if (tokIdx + 2 < stmt.size && stmt[tokIdx + 1].low == "not" && stmt[tokIdx + 2].low == "null") rEnd = stmt[tokIdx + 2].end
                else if (tokIdx + 1 < stmt.size && stmt[tokIdx + 1].low == "null") rEnd = stmt[tokIdx + 1].end
            }
            val current = text.substring(tok.start, rEnd).replace(Regex("\\s+"), " ").trim()
            val allOps = OPS.map { it to it } + listOf(
                "LIKE" to "LIKE", "ILIKE" to "ILIKE", "IN ( … )" to "IN ()",
                "IS NULL" to "IS NULL", "IS NOT NULL" to "IS NOT NULL", "BETWEEN" to "BETWEEN",
            )
            val items = allOps.filter { !it.second.equals(current, true) && !(current == "!=" && it.second == "<>") }
                .map { (lbl, ins) ->
                    val kind = if (ins in OPS) Kind.Operator else Kind.Keyword
                    val back = if (ins == "IN ()") 1 else 0
                    rep(lbl, ins, kind, tok.start, rEnd, back)
                }
            return Result(items, null, semiAfter != null, true)
        }

        // 5. Booleanos / NULL
        if (tok.low in VALUE_ENDERS) {
            val alts = listOf("true", "false", "NULL").filter { !it.equals(tok.text, true) }
            return Result(alts.map { rep(it, it, Kind.Keyword) }, null, semiAfter != null, true)
        }

        // 6. Número en LIMIT / OFFSET
        if (tok.t == T.Num && clause in setOf("limit", "offset")) {
            val nums = listOf("10", "50", "100", "500", "1000").filter { it != tok.text }
            return Result(nums.map { rep(it, it, Kind.Value) }, null, semiAfter != null, true)
        }

        // 7. Valor comparado (col = 'valor' o col = 123)
        if ((tok.t == T.Str || tok.t == T.Num) && since.size >= 2) {
            val target = findValueTarget(since, refs, cols)
            if (target != null) {
                val items = buildValueItems(target, values, inString = false, at = tok.start, end = tok.end)
                    .filter { !it.insert.equals(tok.text, true) }
                return Result(items.take(24), target, semiAfter != null, true)
            }
        }

        // 8. Nombre de tabla después de FROM / JOIN / UPDATE / INTO
        val isTablePos = clause in setOf("from", "join", "update", "into") &&
            (since.isEmpty() || (clause == "from" && since.last().text == ","))
        if (isTablePos && tok.ident) {
            val currentTable = unquote(tok.text)
            val preferSchema = if ('.' in currentTable) currentTable.substringBefore('.') else null
            val items = orderedTables(schema, preferSchema)
                .filter { !it.equals(currentTable, true) }
                .map { rep(it, qualIdent(it), Kind.Table) }
            return Result(items.take(24), null, semiAfter != null, true)
        }

        // 9. Identificador con punto (alias.columna, esquema.tabla.*, alias.*)
        if (tok.ident && '.' in tok.text) {
            val lastDotLocal = tok.text.lastIndexOf('.')
            val lastDotAbs = tok.start + lastDotLocal
            val prefix = tok.text.substring(0, lastDotLocal)
            val suffix = tok.text.substring(lastDotLocal + 1)

            // Doble toque en la parte de la columna (después del último punto)
            if (s > lastDotAbs) {
                val q = unquote(prefix)
                val ref = refs.firstOrNull { it.alias.equals(q, true) }
                    ?: refs.firstOrNull { it.table.equals(q, true) || bare(it.table).equals(bare(q), true) }
                val table = ref?.table ?: q
                val tableCols = resolveTableCols(cols, table)
                if (tableCols.isNotEmpty()) {
                    val colStart = lastDotAbs + 1
                    val star = if (clause == "select" && suffix != "*") listOf(rep("*", "*", Kind.Keyword, colStart, tok.end)) else emptyList()
                    val items = star + tableCols
                        .filter { !it.equals(suffix.trim('"'), true) }
                        .map { rep(it, Sql.ident(it), Kind.Column, colStart, tok.end) }
                    return Result(items.take(24), null, semiAfter != null, true)
                }
            } else {
                // Doble toque en el prefijo (antes del último punto): ofrecer alias/tablas de la consulta
                val qualifiers = refs.map { it.qual }.distinct().filter { !it.equals(unquote(prefix), true) }
                if (qualifiers.isNotEmpty()) {
                    val items = qualifiers.map { q ->
                        val kind = if (refs.any { it.alias.equals(q, true) }) Kind.Keyword else Kind.Table
                        rep(q, qualIdent(q), kind, tok.start, lastDotAbs)
                    }
                    return Result(items.take(24), null, semiAfter != null, true)
                }
            }
        }

        // 10. "*" en SELECT → ofrecer columnas y alias.*
        if (tok.text == "*" && clause == "select") {
            val aliasStars = if (refs.size > 1) refs.map { r -> rep("${r.qual}.*", "${qualIdent(r.qual)}.*", Kind.Snippet) } else emptyList()
            val colItems = scopedColumns(refs, cols, tok.start, tok.end)
            return Result((aliasStars + colItems + rep("count(*)", "count(*)", Kind.Snippet)).take(24), null, semiAfter != null, true)
        }

        // 11. Columna sin punto en cláusula de columnas
        if (tok.ident && clause in setOf("select", "where", "on", "order by", "group by", "having", "set", "returning")) {
            val current = tok.text.trim('"')
            val aliasStars = if (clause == "select" && refs.size > 1) refs.map { r -> rep("${r.qual}.*", "${qualIdent(r.qual)}.*", Kind.Snippet) } else emptyList()
            val colItems = scopedColumns(refs, cols, tok.start, tok.end)
                .filter { !bare(it.label).equals(current, true) && !it.label.equals(current, true) }
            if (colItems.isNotEmpty() || aliasStars.isNotEmpty()) {
                return Result((aliasStars + colItems).take(24), null, semiAfter != null, true)
            }
        }

        // 12. Respaldo: sugerencias del contexto reemplazando el token seleccionado
        val afterToks = if (tokIdx + 1 < stmt.size) stmt.subList(tokIdx + 1, stmt.size) else emptyList()
        val fallback = forContext(prior, afterToks, refs, schema, "", tok.start, false, values)
        val items = fallback.first
            .filter { !it.insert.equals(tok.text, true) && !it.label.equals(tok.text, true) }
            .map { it.copy(start = tok.start, end = tok.end, noSpace = true) }
        return Result(items.take(24), fallback.second, semiAfter != null, true)
    }

    private fun scopedColumns(refs: List<Ref>, cols: Map<String, List<String>>, at: Int, end: Int = -1): List<Item> {
        val scope = refs.filter { resolveTableCols(cols, it.table).isNotEmpty() }
        val many = scope.size > 1
        val noSp = end >= 0
        val list = if (scope.isEmpty()) {
            cols.values.flatten().distinct().map { Item(it, Sql.ident(it), Kind.Column, at, noSpace = noSp, end = end) }
        } else {
            scope.flatMap { r ->
                resolveTableCols(cols, r.table).map { c ->
                    if (many) Item("${r.qual}.$c", "${qualIdent(r.qual)}.${Sql.ident(c)}", Kind.Column, at, noSpace = noSp, end = end)
                    else Item(c, Sql.ident(c), Kind.Column, at, noSpace = noSp, end = end)
                }
            }
        }
        return list.distinctBy { it.label }
    }

    private fun isComplete(word: String, schema: Schema, refs: List<Ref>): Boolean {
        val clean = unquote(word).lowercase()
        val w = bare(word).lowercase()
        if (w in KEYWORDS) return true
        if (schema.columns.keys.any { it.equals(clean, true) || bare(it).equals(w, true) }) return true
        if (refs.any { it.alias?.equals(w, true) == true }) return true
        return schema.columns.values.any { cols -> cols.any { it.equals(w, true) } }
    }

    /** Ordena por parecido (ignora mayúsculas, acentos y tolera errores) y quita lo que ya está escrito igual. */
    private fun rank(items: List<Item>, word: String, inString: Boolean): List<Item> {
        if (word.isEmpty()) return items
        val q = if (inString) word.trim('%') else word.substringAfterLast('.')
        if (q.isEmpty()) return items
        return items.mapIndexedNotNull { i, it ->
            val target = if (it.kind == Kind.Value) it.label else it.label.substringAfterLast('.')
            if (target.equals(q, true) && it.kind != Kind.Value) return@mapIndexedNotNull null
            val m = Fuzzy.match(q, target) ?: return@mapIndexedNotNull null
            Triple(it, m.score, i)
        }.sortedWith(compareByDescending<Triple<Item, Int, Int>> { it.second }.thenBy { it.third }).map { it.first }
    }

    private fun kw(label: String, at: Int, back: Int = 0) = Item(label, label, Kind.Keyword, at, back)

    private val OPS = listOf("=", "<>", ">", "<", ">=", "<=")
    private val VALUE_ENDERS = setOf("null", "true", "false")

    private fun findValueTarget(since: List<Tok>, refs: List<Ref>, cols: Map<String, List<String>>): ValueTarget? {
        if (since.size < 2) return null
        val op = since.last()
        val isOp = (op.t == T.Sym && (op.text in OPS || op.text == "!=")) || op.low in setOf("like", "ilike")
        if (!isOp) return null
        val colTok = since[since.size - 2]
        if (!colTok.ident) return null
        val raw = colTok.text
        val col = bare(raw)
        val q = if ('.' in raw) unquote(raw.substringBeforeLast('.')) else null
        val table = if (q != null) {
            refs.firstOrNull { it.alias.equals(q, true) }?.table ?: q
        } else {
            refs.firstOrNull { r -> resolveTableCols(cols, r.table).any { it.equals(col, true) } }?.table ?: return null
        }
        val actualCol = resolveTableCols(cols, table).firstOrNull { it.equals(col, true) } ?: col
        return ValueTarget(table, actualCol, op.low in setOf("like", "ilike"))
    }

    private fun buildValueItems(
        t: ValueTarget,
        values: List<String>?,
        inString: Boolean,
        at: Int,
        end: Int = -1,
    ): List<Item> {
        val v = values ?: return emptyList()
        val numeric = v.isNotEmpty() && v.all { it.matches(Regex("-?\\d+(\\.\\d+)?")) || it == "t" || it == "f" }
        return v.map { raw ->
            val shown = if (raw == "t") "true" else if (raw == "f") "false" else raw
            val lit = when {
                t.like -> Sql.literal("%$raw%")
                numeric && !inString -> shown
                else -> Sql.literal(raw)
            }
            Item(shown, lit, Kind.Value, at, noSpace = end >= 0, end = end)
        }
    }

    /** Sugerencias para el contexto de la sentencia antes del cursor. */
    private fun forContext(
        prior: List<Tok>, afterToks: List<Tok>, refs: List<Ref>, schema: Schema, word: String, at: Int, inString: Boolean, values: List<String>?,
    ): Pair<List<Item>, ValueTarget?> {
        val cols = schema.columns
        fun tableCols(name: String) = resolveTableCols(cols, name)
        val (clause, since) = clauseAt(prior)
        val hasAfter = afterToks.map { it.low }.toSet()

        // Escribiendo "esquema.", "alias." o "tabla."
        if (!inString && '.' in word) {
            val prefix = word.substringBeforeLast('.')
            val q = unquote(prefix)
            // Si estamos esperando tabla (FROM/JOIN/UPDATE/INTO) o el prefijo es un esquema conocido → tablas de ese esquema.
            val schemaTables = orderedTables(schema, preferSchema = q).filter {
                '.' in it && it.substringBefore('.').equals(q, true)
            }
            if (schemaTables.isNotEmpty() && (clause in setOf("from", "join", "update", "into") || refs.none { it.alias.equals(q, true) || it.table.equals(q, true) })) {
                return schemaTables.map { Item(it, qualIdent(it), Kind.Table, at) } to null
            }
            val ref = refs.firstOrNull { it.alias.equals(q, true) }
                ?: refs.firstOrNull { it.table.equals(q, true) || bare(it.table).equals(bare(q), true) }
            val table = ref?.table ?: q
            // Si la tabla tiene alias en el FROM/JOIN, usamos el alias para evitar el error 42P01 de Postgres.
            val usePrefix = ref?.alias?.let { Sql.ident(it) } ?: prefix
            val star = if (clause == "select") listOf(Item("$usePrefix.*", "$usePrefix.*", Kind.Snippet, at)) else emptyList()
            return (star + tableCols(table).map { Item("$usePrefix.$it", "$usePrefix.${Sql.ident(it)}", Kind.Column, at) }) to null
        }

        fun columnItems() = scopedColumns(refs, cols, at)
        fun tableItems() = orderedTables(schema).map { Item(it, qualIdent(it), Kind.Table, at) }

        if (prior.isEmpty()) {
            return listOf(
                kw("SELECT * FROM", at), kw("SELECT", at), kw("INSERT INTO", at), kw("UPDATE", at),
                kw("DELETE FROM", at), kw("WITH", at),
            ) to null
        }

        val last = since.lastOrNull()
        fun isValue(t: Tok?) = t != null && (t.t == T.Str || t.t == T.Num || t.low in VALUE_ENDERS || t.text == ")")

        if (inString) {
            val t = findValueTarget(since, refs, cols) ?: return emptyList<Item>() to null
            return buildValueItems(t, values, inString = true, at = at) to t
        }

        // En ON tras un operador (ej. "ON a.producto_id = "): sugerir columnas de la OTRA tabla, no valores literales.
        fun onRightColumns(): List<Item> {
            val leftTok = since.getOrNull(since.size - 2) ?: return columnItems()
            val leftRaw = leftTok.text
            val leftCol = bare(leftRaw).lowercase()
            val leftQual = if ('.' in leftRaw) unquote(leftRaw.substringBeforeLast('.')) else null
            val leftRef = if (leftQual != null) {
                refs.firstOrNull { it.alias.equals(leftQual, true) || it.table.equals(leftQual, true) || bare(it.table).equals(bare(leftQual), true) }
            } else {
                refs.firstOrNull { r -> tableCols(r.table).any { it.equals(leftCol, true) } }
            }
            val others = refs.filter { it !== leftRef }.ifEmpty { refs }
            val leftStem = leftCol.removeSuffix("_id")
            val leftTableStem = leftRef?.let { stem(it.table) }
            val scored = ArrayList<Pair<Int, Item>>()
            for (r in others) {
                val rCols = tableCols(r.table)
                val rStem = stem(r.table)
                val isFkMatch = { col: String ->
                    schema.fks.any { fk ->
                        leftRef != null && (
                            (sameTable(fk.table, leftRef.table) && fk.column.equals(leftCol, true) && sameTable(fk.refTable, r.table) && fk.refColumn.equals(col, true)) ||
                                (sameTable(fk.table, r.table) && fk.column.equals(col, true) && sameTable(fk.refTable, leftRef.table) && fk.refColumn.equals(leftCol, true))
                            )
                    }
                }
                for (c in rCols) {
                    val cl = c.lowercase()
                    val score = when {
                        isFkMatch(c) -> 100
                        leftCol.endsWith("_id") && cl == "id" && matchesStem(rStem, leftStem) -> 90
                        leftCol == "id" && cl.endsWith("_id") && leftTableStem != null && matchesStem(leftTableStem, cl.removeSuffix("_id")) -> 90
                        cl == leftCol -> 70
                        cl == "id" -> 50
                        cl.endsWith("_id") -> 30
                        else -> 10
                    }
                    val label = "${r.qual}.$c"
                    val ins = "${qualIdent(r.qual)}.${Sql.ident(c)}"
                    scored += score to Item(label, ins, Kind.Column, at)
                }
            }
            return scored.sortedByDescending { it.first }.map { it.second }.distinctBy { it.label }
        }

        // Alias corto sugerido (b, c, d…) si la consulta ya usa alias de una letra y la última tabla no tiene alias.
        fun suggestedAlias(): List<Item> {
            val lastRef = refs.lastOrNull() ?: return emptyList()
            if (lastRef.alias != null) return emptyList()
            val used = refs.mapNotNull { it.alias?.lowercase() }.toSet()
            val usesShort = used.any { it.length == 1 } || clause == "join"
            if (!usesShort) return emptyList()
            val next = ('a'..'z').firstOrNull { it.toString() !in used }?.toString() ?: return emptyList()
            return listOf(Item(next, next, Kind.Keyword, at))
        }

        val items: List<Item> = when (clause) {
            "select" -> when {
                last == null || last.text == "," || last.low == "distinct" -> {
                    val stars = when {
                        last == null && refs.size > 1 -> refs.map { Item("${it.qual}.*", "${qualIdent(it.qual)}.*", Kind.Snippet, at) } + Item("*", "*", Kind.Keyword, at)
                        last == null -> listOf(Item("*", "*", Kind.Keyword, at))
                        refs.size > 1 -> refs.map { Item("${it.qual}.*", "${qualIdent(it.qual)}.*", Kind.Snippet, at) }
                        else -> emptyList()
                    }
                    stars + columnItems() +
                        listOf(Item("count(*)", "count(*)", Kind.Snippet, at)) +
                        (if (last == null) listOf(kw("DISTINCT", at)) else emptyList())
                }
                last.low == "as" -> emptyList()
                else -> buildList {
                    add(Item(",", ", ", Kind.Operator, at, noSpace = true))
                    if ("from" !in hasAfter) add(kw("FROM", at))
                }
            }
            "from", "join", "update", "into" -> when {
                last == null || (clause == "from" && last.text == ",") -> tableItems()
                last.low == "as" -> emptyList()
                clause == "from" -> buildList {
                    if ("where" !in hasAfter) add(kw("WHERE", at))
                    add(kw("JOIN", at)); add(kw("LEFT JOIN", at))
                    if ("order" !in hasAfter) add(kw("ORDER BY", at))
                    if ("group" !in hasAfter) add(kw("GROUP BY", at))
                    if ("limit" !in hasAfter) add(kw("LIMIT", at))
                }
                clause == "join" -> joinConditions(refs, schema, at, includeOn = true) + suggestedAlias() + kw("ON", at)
                clause == "update" -> listOf(kw("SET", at))
                else -> {
                    val ref = refs.lastOrNull()
                    val c = ref?.let { tableCols(it.table) }.orEmpty().filter { it != "id" }
                    val withCols = if (c.isNotEmpty()) {
                        val txt = "(${c.joinToString(", ") { Sql.ident(it) }}) VALUES ()"
                        listOf(Item("(${c.joinToString(", ")}) VALUES (…)", txt, Kind.Snippet, at, back = 1))
                    } else emptyList()
                    withCols + Item("VALUES ()", "VALUES ()", Kind.Keyword, at, back = 1)
                }
            }
            "where", "on", "having" -> when {
                last == null || last.low in setOf("not", "(") -> {
                    val joinHints = if (clause == "on" && last == null) joinConditions(refs, schema, at, includeOn = false) else emptyList()
                    joinHints + columnItems() + (if (last == null && clause != "on") listOf(kw("NOT", at)) else emptyList())
                }
                last.low == "is" -> listOf(kw("NULL", at), kw("NOT NULL", at))
                last.low == "not" && since.getOrNull(since.size - 2)?.low == "is" -> listOf(kw("NULL", at))
                last.low == "in" -> listOf(Item("( … )", "()", Kind.Snippet, at, back = 1))
                last.low == "between" -> emptyList()
                clause == "on" && since.size >= 2 && ((last.t == T.Sym && (last.text in OPS || last.text == "!=")) || last.low in setOf("like", "ilike")) ->
                    onRightColumns()
                findValueTarget(since, refs, cols) != null -> {
                    val t = findValueTarget(since, refs, cols)!!
                    return buildValueItems(t, values, inString = false, at = at) to t
                }
                isValue(last) -> when (clause) {
                    "on" -> buildList {
                        add(kw("AND", at))
                        if ("where" !in hasAfter) add(kw("WHERE", at))
                        add(kw("JOIN", at)); add(kw("LEFT JOIN", at))
                    }
                    else -> buildList {
                        add(kw("AND", at)); add(kw("OR", at))
                        if ("order" !in hasAfter) add(kw("ORDER BY", at))
                        if ("group" !in hasAfter) add(kw("GROUP BY", at))
                        if ("limit" !in hasAfter) add(kw("LIMIT", at))
                    }
                }
                last.ident && since.size == 1 -> OPS.take(2).map { Item(it, it, Kind.Operator, at) } +
                    listOf(kw("LIKE", at), kw("ILIKE", at), Item("IN ( … )", "IN ()", Kind.Keyword, at, back = 1),
                        kw("IS NULL", at), kw("IS NOT NULL", at)) + OPS.drop(2).map { Item(it, it, Kind.Operator, at) } + kw("BETWEEN", at)
                last.ident && clause == "on" -> buildList {
                    add(kw("AND", at))
                    if ("where" !in hasAfter) add(kw("WHERE", at))
                    add(kw("JOIN", at)); add(kw("LEFT JOIN", at))
                }
                else -> emptyList()
            }
            "order by", "group by" -> when {
                last == null || last.text == "," -> columnItems()
                clause == "order by" && last.low in setOf("asc", "desc") -> buildList {
                    add(Item(",", ", ", Kind.Operator, at, noSpace = true))
                    if ("limit" !in hasAfter) add(kw("LIMIT", at))
                }
                clause == "order by" -> buildList {
                    add(kw("DESC", at)); add(kw("ASC", at))
                    add(Item(",", ", ", Kind.Operator, at, noSpace = true))
                    if ("limit" !in hasAfter) add(kw("LIMIT", at))
                }
                else -> buildList {
                    add(Item(",", ", ", Kind.Operator, at, noSpace = true))
                    if ("having" !in hasAfter) add(kw("HAVING", at))
                    if ("order" !in hasAfter) add(kw("ORDER BY", at))
                    if ("limit" !in hasAfter) add(kw("LIMIT", at))
                }
            }
            "limit" -> if (last == null) listOf("10", "100", "1000").map { Item(it, it, Kind.Value, at) } else listOf(kw("OFFSET", at))
            "set" -> when {
                last == null || last.text == "," -> {
                    val ref = refs.firstOrNull()
                    (ref?.let { tableCols(it.table) } ?: emptyList()).map { Item(it, Sql.ident(it), Kind.Column, at) }
                }
                last.ident -> listOf(Item("=", "=", Kind.Operator, at))
                findValueTarget(since, refs, cols) != null -> {
                    val t = findValueTarget(since, refs, cols)!!
                    return buildValueItems(t, values, inString = false, at = at) to t
                }
                isValue(last) -> listOf(Item(",", ", ", Kind.Operator, at, noSpace = true), kw("WHERE", at))
                else -> emptyList()
            }
            "returning" -> if (last == null) listOf(Item("*", "*", Kind.Keyword, at)) + columnItems() else emptyList()
            else -> if (prior.size == 1 && prior[0].low == "delete") listOf(kw("FROM", at)) else emptyList()
        }
        return items to null
    }

    private fun sameTable(a: String, b: String) = a.equals(b, true) || bare(a).equals(bare(b), true)
    private fun stem(t: String) = bare(t).lowercase().removeSuffix("es").removeSuffix("s")
    private fun matchesStem(tableStem: String, colBase: String): Boolean =
        colBase.isNotEmpty() && (tableStem == colBase || tableStem.endsWith("_$colBase") || tableStem.startsWith(colBase))

    /** JOIN conditions inferred from foreign keys (or naming conventions like order_id -> orders.id). */
    private fun joinConditions(refs: List<Ref>, schema: Schema, at: Int, includeOn: Boolean = true): List<Item> {
        if (refs.size < 2) return emptyList()
        val new = refs.last()
        val left = refs.dropLast(1)
        val out = ArrayList<Item>()
        fun q(r: Ref, col: String) = "${qualIdent(r.qual)}.${Sql.ident(col)}"
        fun add(a: String, b: String) {
            val s = if (includeOn) "ON $a = $b" else "$a = $b"
            out += Item(s, s, Kind.Snippet, at)
        }
        for (l in left) {
            schema.fks.forEach { fk ->
                if (sameTable(fk.table, new.table) && sameTable(fk.refTable, l.table)) add(q(new, fk.column), q(l, fk.refColumn))
                if (sameTable(fk.table, l.table) && sameTable(fk.refTable, new.table)) add(q(new, fk.refColumn), q(l, fk.column))
            }
        }
        if (out.isEmpty()) {
            fun cols(t: String) = resolveTableCols(schema.columns, t)
            for (l in left) {
                cols(new.table).filter { it.lowercase().endsWith("_id") && matchesStem(stem(l.table), it.lowercase().removeSuffix("_id")) }
                    .forEach { if ("id" in cols(l.table)) add(q(new, it), q(l, "id")) }
                cols(l.table).filter { it.lowercase().endsWith("_id") && matchesStem(stem(new.table), it.lowercase().removeSuffix("_id")) }
                    .forEach { if ("id" in cols(new.table)) add(q(l, it), q(new, "id")) }
            }
        }
        return out.distinctBy { it.label }
    }

    /**
     * Aplica una sugerencia: si [Item.end] >= 0 reemplaza ese rango exacto (modo selección/doble toque);
     * si no, reemplaza lo escrito hasta el cursor y agrega espacio o ; al final si hace falta.
     */
    fun apply(text: String, cursor: Int, item: Item, r: Result): Pair<String, Int> {
        if (item.end >= 0) {
            val start = item.start.coerceIn(0, text.length)
            val end = item.end.coerceIn(start, text.length)
            val newText = text.substring(0, start) + item.insert + text.substring(end)
            return newText to (start + item.insert.length - item.back)
        }
        val start = item.start.coerceIn(0, cursor)
        val before = text.substring(0, start)
        var after = text.substring(cursor)
        if (item.kind != Kind.Value) after = after.dropWhile { it.isLetterOrDigit() || it == '_' }
        else if (text.getOrNull(start) == '\'' && after.startsWith("'")) after = after.drop(1)
        val prev = before.lastOrNull()
        val lead = if (!item.noSpace && prev != null && !prev.isWhitespace() && prev != '(') " " else ""
        val ins = lead + item.insert
        val semi = !r.closed && r.started && after.isBlank()
        val newText = before + ins + (if (semi) ";" else "") + (if (semi) after.trimStart() else after)
        return newText to (before.length + ins.length - item.back)
    }
}
