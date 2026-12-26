package com.pgslate.android.ui.components

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.pgslate.android.ui.theme.NvColors

val SQL_KEYWORDS = listOf(
    "select", "from", "where", "and", "or", "not", "insert", "into", "values", "update", "set", "delete",
    "create", "table", "alter", "drop", "add", "column", "index", "unique", "primary", "key", "foreign",
    "references", "on", "join", "left", "right", "inner", "outer", "full", "cross", "group", "by", "order",
    "having", "limit", "offset", "as", "distinct", "union", "all", "case", "when", "then", "else", "end",
    "null", "is", "in", "like", "ilike", "between", "exists", "default", "constraint", "check", "cascade",
    "returning", "with", "begin", "commit", "rollback", "truncate", "view", "schema", "asc", "desc", "true",
    "false", "if", "using", "rename", "to", "type", "grant", "revoke", "explain", "analyze", "vacuum",
    "count", "sum", "avg", "min", "max", "coalesce", "now", "current_date", "extract", "interval", "cast",
    "generated", "always", "identity", "serial", "bigserial", "integer", "bigint", "text", "varchar",
    "boolean", "numeric", "date", "timestamp", "timestamptz", "uuid", "jsonb", "lateral", "nulls", "first", "last",
)
private val kwSet = SQL_KEYWORDS.toHashSet()

/** Resaltado ligero de SQL: palabras clave, textos, números y comentarios. */
fun highlightSql(sql: String, c: NvColors): AnnotatedString = buildAnnotatedString {
    append(sql)
    val kw = SpanStyle(color = c.accentText, fontWeight = FontWeight.W600)
    val str = SpanStyle(color = c.warn)
    val num = SpanStyle(color = c.transfer)
    val com = SpanStyle(color = c.text3)
    val ident = SpanStyle(color = c.info)
    addStyle(SpanStyle(color = c.text), 0, sql.length)
    var i = 0
    val n = sql.length
    while (i < n) {
        val ch = sql[i]
        when {
            ch == '-' && i + 1 < n && sql[i + 1] == '-' -> {
                val e = sql.indexOf('\n', i).let { if (it < 0) n else it }
                addStyle(com, i, e); i = e
            }
            ch == '/' && i + 1 < n && sql[i + 1] == '*' -> {
                val e = sql.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                addStyle(com, i, e); i = e
            }
            ch == '\'' -> {
                var j = i + 1
                while (j < n) { if (sql[j] == '\'') { if (j + 1 < n && sql[j + 1] == '\'') j += 2 else break } else j++ }
                val e = minOf(n, j + 1); addStyle(str, i, e); i = e
            }
            ch == '"' -> {
                val e = sql.indexOf('"', i + 1).let { if (it < 0) n else it + 1 }
                addStyle(ident, i, e); i = e
            }
            ch.isDigit() && (i == 0 || !sql[i - 1].isLetterOrDigit() && sql[i - 1] != '_') -> {
                var j = i
                while (j < n && (sql[j].isDigit() || sql[j] == '.')) j++
                addStyle(num, i, j); i = j
            }
            ch.isLetter() || ch == '_' -> {
                var j = i
                while (j < n && (sql[j].isLetterOrDigit() || sql[j] == '_')) j++
                if (sql.substring(i, j).lowercase() in kwSet) addStyle(kw, i, j)
                i = j
            }
            else -> i++
        }
    }
}

class SqlHighlighter(private val c: NvColors) : VisualTransformation {
    override fun filter(text: AnnotatedString) = TransformedText(highlightSql(text.text, c), OffsetMapping.Identity)
}
