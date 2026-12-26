package com.pgslate.android.util

import java.text.Normalizer

/**
 * Búsqueda difusa para listas cortas (tablas, columnas): ignora mayúsculas, tildes, guiones y guiones bajos,
 * encuentra por inicio de palabra, por letras en orden ("pdet" → pedido_detalle) y tolera errores de dedo
 * ("prodcutos" → productos). Devuelve un puntaje para ordenar y las posiciones que coinciden para resaltarlas.
 */
object Fuzzy {
    class Match(val score: Int, val indices: Set<Int>)

    /** Una letra normalizada por cada letra original (así las posiciones siguen alineadas para resaltar). */
    fun norm(s: String): String = buildString(s.length) {
        for (ch in s) {
            val base = Normalizer.normalize(ch.toString(), Normalizer.Form.NFD).firstOrNull() ?: ch
            append(
                when (val l = base.lowercaseChar()) {
                    '_', '-', '.' -> ' '
                    else -> l
                },
            )
        }
    }

    fun match(query: String, target: String): Match? {
        val q = norm(query).trim().replace(Regex(" +"), " ")
        if (q.isEmpty()) return Match(0, emptySet())
        val t = norm(target)
        val compactQ = q.replace(" ", "")

        // 1. Exacto, prefijo o contenido (con o sin espacios: "pedido detalle" encuentra pedido_detalle).
        if (t == q) return Match(1000, t.indices.toSet())
        val at = t.indexOf(q)
        if (at >= 0) {
            val wordStart = at == 0 || t[at - 1] == ' '
            return Match((if (at == 0) 900 else if (wordStart) 800 else 700) - at - (t.length - q.length), (at until at + q.length).toSet())
        }

        // 2. Letras en orden, premiando inicios de palabra: "pdet", "ped det".
        subsequence(compactQ, t)?.let { idx ->
            val gaps = idx.zipWithNext { a, b -> b - a - 1 }.sum()
            val starts = idx.count { it == 0 || t[it - 1] == ' ' }
            return Match(550 + starts * 20 - gaps * 4 - idx.first(), idx.toSet())
        }

        // 3. Con errores de dedo: compara contra cada tramo del nombre de largo parecido.
        val maxErr = when { compactQ.length <= 3 -> 0; compactQ.length <= 6 -> 1; else -> 2 }
        if (maxErr == 0) return null
        val tc = t.replace(" ", "")
        var best = Int.MAX_VALUE
        var bestAt = 0
        var bestLen = 0
        for (len in (compactQ.length - 1)..(compactQ.length + 1)) {
            if (len <= 0 || len > tc.length) continue
            for (i in 0..tc.length - len) {
                val d = damerau(compactQ, tc.substring(i, i + len))
                if (d < best) { best = d; bestAt = i; bestLen = len }
            }
        }
        if (best > maxErr) return null
        // Posiciones aproximadas en el original (saltando espacios) para resaltar.
        val map = t.indices.filter { t[it] != ' ' }
        val idx = (bestAt until bestAt + bestLen).mapNotNull { map.getOrNull(it) }.toSet()
        return Match(350 - best * 80 - bestAt, idx)
    }

    private fun subsequence(q: String, t: String): List<Int>? {
        val out = ArrayList<Int>(q.length)
        var j = 0
        for (ch in q) {
            while (j < t.length && t[j] != ch) j++
            if (j == t.length) return null
            out += j; j++
        }
        return out
    }

    /** Distancia con transposiciones ("prodcutos" está a 1 de "productos"). */
    fun damerau(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
