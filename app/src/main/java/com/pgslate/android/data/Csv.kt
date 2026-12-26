package com.pgslate.android.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.pgslate.android.db.QueryResult
import java.io.File

/** Exporta un resultado a CSV (RFC 4180, UTF-8 con BOM para que Excel respete los acentos) y abre "Compartir". */
object Csv {
    private fun cell(v: String?): String = when {
        v == null -> ""
        v.any { it == ',' || it == '"' || it == '\n' || it == '\r' } -> "\"" + v.replace("\"", "\"\"") + "\""
        else -> v
    }

    fun share(context: Context, r: QueryResult, name: String, skipFirst: Boolean = false) {
        val cols = if (skipFirst) r.columns.drop(1) else r.columns
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        val safe = name.replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').ifEmpty { "resultado" }
        val f = File(dir, "$safe.csv")
        f.bufferedWriter().use { w ->
            w.write("\uFEFF")
            w.write(cols.joinToString(",") { cell(it.name) }); w.write("\r\n")
            r.rows.forEach { row ->
                val vals = if (skipFirst) row.drop(1) else row.toList()
                w.write(vals.joinToString(",") { cell(it) }); w.write("\r\n")
            }
        }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, f.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Compartir ${f.name}").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
