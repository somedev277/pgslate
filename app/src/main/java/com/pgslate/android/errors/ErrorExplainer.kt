package com.pgslate.android.errors

import org.postgresql.util.PSQLException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.sql.SQLException

/**
 * Un error explicado en español: qué pasó, dónde y cómo arreglarlo.
 * [position] es el índice (desde 0) dentro del SQL donde Postgres detectó el problema.
 */
data class Explained(
    val title: String,
    val explanation: String,
    val fix: String?,
    val code: String?,
    val position: Int? = null,
    val facts: List<Pair<String, String>> = emptyList(),
    val suggestion: String? = null,
    val original: String,
    val connectionLost: Boolean = false,
)

/** Datos del catálogo para sugerir nombres parecidos ("¿Quisiste decir…?"). */
interface NameHints {
    fun tables(): Collection<String>
    fun columns(): Collection<String>
}

object ErrorExplainer {

    fun explain(t: Throwable, sql: String? = null, hints: NameHints? = null): Explained {
        val root = rootOf(t)
        if (t is PSQLException || root is PSQLException) {
            val p = (t as? PSQLException) ?: (root as PSQLException)
            val sem = p.serverErrorMessage
            if (sem != null) return fromServer(p, sql, hints)
            return fromClient(p, root)
        }
        if (t is SQLException) return fromClient(t, root)
        return network(root) ?: Explained(
            title = "Algo salió mal",
            explanation = root.message ?: root.javaClass.simpleName,
            fix = null, code = null, original = root.toString(),
        )
    }

    private fun rootOf(t: Throwable): Throwable {
        var c = t
        while (c.cause != null && c.cause !== c) {
            if (c.cause is UnknownHostException || c.cause is ConnectException || c.cause is SocketTimeoutException || c.cause is NoRouteToHostException) return c.cause!!
            c = c.cause!!
        }
        return if (t is PSQLException) t else c
    }

    private fun network(e: Throwable): Explained? = when (e) {
        is UnknownHostException -> Explained(
            "No se encontró el servidor",
            "El nombre del servidor no existe o no se pudo resolver: «${e.message?.substringBefore(':')}».",
            "Revisa que el host esté bien escrito y que tengas internet. Si es una IP de tu red local, confirma que estás en la misma red.",
            null, original = e.toString(), connectionLost = true,
        )
        is ConnectException -> Explained(
            "El servidor rechazó la conexión",
            "Se llegó a la máquina pero nadie está escuchando en ese puerto, o un firewall lo bloquea.",
            "Revisa el puerto (normalmente 5432), que Postgres esté encendido y que acepte conexiones externas (listen_addresses = '*' en postgresql.conf y una regla en pg_hba.conf).",
            null, original = e.toString(), connectionLost = true,
        )
        is NoRouteToHostException -> Explained(
            "No hay ruta al servidor",
            "Tu teléfono no tiene camino de red hacia esa dirección.",
            "Si el servidor está en tu red local, conéctate a ese Wi‑Fi. Si es remoto, revisa tu conexión.",
            null, original = e.toString(), connectionLost = true,
        )
        is SocketTimeoutException -> Explained(
            "El servidor no respondió a tiempo",
            "Pasaron más de 10 segundos sin respuesta.",
            "Puede ser una red lenta, un firewall que descarta los paquetes o una IP equivocada.",
            null, original = e.toString(), connectionLost = true,
        )
        else -> null
    }

    private fun fromClient(e: SQLException, root: Throwable): Explained {
        network(root)?.let { return it }
        val msg = e.message ?: ""
        val state = e.sqlState
        return when {
            msg.contains("does not support SSL", true) -> Explained(
                "El servidor no tiene SSL",
                "Pediste una conexión cifrada pero este servidor no la ofrece.",
                "Desactiva «Usar SSL» en la conexión, o habilita ssl = on en el servidor.",
                state, original = msg,
            )
            msg.contains("SCRAM", true) || msg.contains("authentication method", true) -> Explained(
                "Método de autenticación no compatible",
                "El servidor pide un método de contraseña que este cliente no pudo usar.",
                "Usa scram-sha-256 o md5 en pg_hba.conf para este usuario.",
                state, original = msg,
            )
            state?.startsWith("08") == true || msg.contains("I/O error", true) || msg.contains("This connection has been closed", true) -> Explained(
                "Se perdió la conexión",
                "La conexión con el servidor se cortó (red, servidor reiniciado o tiempo de espera).",
                "Vuelve a intentarlo: la app abre una conexión nueva automáticamente.",
                state, original = msg, connectionLost = true,
            )
            msg.contains("canceled", true) || state == "57014" -> Explained(
                "Consulta cancelada", "Detuviste la consulta antes de que terminara.", null, state, original = msg,
            )
            else -> Explained(
                "Error del controlador",
                "El cliente de Postgres falló antes de llegar al servidor.",
                null, state,
                original = generateSequence<Throwable>(e) { it.cause.takeIf { c -> c !== it } }.joinToString("\n") { "${it.javaClass.name}: ${it.message}" },
            )
        }
    }

    private val nearRx = Regex("at or near \"(.*)\"|cerca de «(.*)»")
    private val quotedRx = Regex("\"([^\"]+)\"|«([^»]+)»")
    private val keyRx = Regex("""\((.+?)\)=\((.*)\)""")

    private fun fromServer(e: PSQLException, sql: String?, hints: NameHints?): Explained {
        val m = e.serverErrorMessage!!
        val code = m.sqlState ?: e.sqlState ?: ""
        val msg = m.message ?: e.message ?: ""
        val detail = m.detail
        val hint = m.hint
        val pos = m.position.takeIf { it > 0 }?.minus(1)
        val quoted = quotedRx.findAll(msg).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
        val first = quoted.firstOrNull()
        val facts = buildList {
            m.schema?.let { add("Esquema" to it) }
            m.table?.let { add("Tabla" to it) }
            m.column?.let { add("Columna" to it) }
            m.constraint?.let { add("Restricción" to it) }
            m.datatype?.let { add("Tipo" to it) }
            keyRx.find(detail ?: "")?.let { k -> add("Valor" to "${k.groupValues[1]} = ${k.groupValues[2]}") }
        }
        val near = nearRx.find(msg)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
            ?: pos?.let { p -> sql?.drop(p)?.takeWhile { !it.isWhitespace() }?.take(24) }?.ifEmpty { null }

        fun x(title: String, explanation: String, fix: String?, suggestion: String? = null) = Explained(
            title, explanation, fix ?: hint?.let { "Pista del servidor: $it" }, code, pos, facts, suggestion,
            original = listOfNotNull(msg, detail?.let { "Detalle: $it" }, hint?.let { "Pista: $it" }).joinToString("\n"),
        )

        return when (code) {
            "42601" -> x(
                if (near.isNullOrEmpty() || msg.contains("end of input")) "La consulta está incompleta" else "Error de sintaxis cerca de «$near»",
                if (near.isNullOrEmpty() || msg.contains("end of input")) "La consulta terminó antes de tiempo: falta algo al final."
                else "Postgres no esperaba «$near» en ese lugar. El marcador señala dónde se detuvo.",
                syntaxFix(near, sql),
            )
            "42P01" -> {
                val name = first ?: m.table ?: "?"
                val isAliasRef = msg.contains("FROM-clause", ignoreCase = true) ||
                    msg.contains("cláusula FROM", ignoreCase = true) ||
                    (m.hint?.contains("alias", ignoreCase = true) == true)
                if (isAliasRef) {
                    val alias = m.hint?.let { Regex("[\"«]([^\"»]+)[\"»]").find(it)?.groupValues?.get(1) }
                    x(
                        "Usa el alias en lugar de «$name»",
                        if (alias != null) "En esta consulta renombraste «$name» como «$alias». Postgres pide usar el alias."
                        else "Renombraste «$name» con un alias en el FROM. Postgres pide usar ese alias en el resto de la consulta.",
                        if (alias != null) "Cambia «$name» por «$alias» (por ejemplo, $alias.*)."
                        else "Cambia el nombre de la tabla por el alias que pusiste en FROM o JOIN.",
                    )
                } else {
                    val sug = similar(name.substringAfterLast('.'), hints?.tables())
                    x("La tabla «$name» no existe",
                        "No hay ninguna tabla o vista con ese nombre en los esquemas que se están buscando.",
                        caseFix(name.substringAfterLast('.'), sug)
                            ?: "Revisa el nombre y el esquema. Si está en otro esquema, escríbelo así: esquema.tabla.",
                        sug?.let { "¿Quisiste decir «$it»?" })
                }
            }
            "42703" -> {
                val name = first?.substringAfterLast('.') ?: m.column ?: "?"
                val sug = similar(name, hints?.columns())
                val doubleQuoted = sql?.contains("\"$name\"") == true
                x("La columna «$name» no existe",
                    "La tabla que usas no tiene una columna con ese nombre.",
                    if (doubleQuoted && sug == null)
                        "Si querías escribir un texto, usa comillas simples: '$name'. Las comillas dobles son solo para nombres de columnas y tablas."
                    else caseFix(name, sug) ?: "Revisa cómo se llama la columna en la pestaña Estructura.",
                    sug?.let { "¿Quisiste decir «$it»?" })
            }
            "42883" -> {
                val sig = msg.substringAfter("does not exist: ", msg.substringAfter("no existe: ", ""))
                val op = Regex("^(.+) ([^\\w\\s]+) (.+)$").find(sig)
                if (msg.startsWith("operator") && op != null) x(
                    "No se puede comparar ${ErrorExplainer.spanishType(op.groupValues[1])} con ${ErrorExplainer.spanishType(op.groupValues[3])}",
                    "El operador «${op.groupValues[2]}» no funciona entre esos dos tipos de datos.",
                    "Escribe el valor en el tipo de la columna: por ejemplo '2026-01-31' para una fecha, o conviértelo con ::tipo.",
                ) else x(
                    "La función no existe para esos tipos",
                    "No hay una función «${sig.ifEmpty { first ?: "?" }}» que acepte esos tipos de datos.",
                    "Revisa el nombre de la función y convierte los argumentos al tipo correcto con ::tipo.",
                )
            }
            "42804" -> x(
                "Los tipos de datos no coinciden",
                "Un valor es de un tipo distinto al que espera la columna o la expresión.",
                "Convierte el valor con CAST(valor AS tipo) o valor::tipo.",
            )
            "22P02" -> x(
                "Valor con formato incorrecto",
                "El valor ${quoted.lastOrNull()?.let { "«$it»" } ?: ""} no se puede convertir a ${typeFromMsg(msg) ?: "el tipo de la columna"}.",
                "Escribe un valor válido para ese tipo (por ejemplo, solo dígitos para un número entero, true o false para sí/no).",
            )
            "23505" -> x(
                "Ese valor ya existe",
                keyRx.find(detail ?: "")?.let { "Ya hay una fila con ${it.groupValues[1]} = ${it.groupValues[2]}, y esa columna no acepta repetidos." }
                    ?: "Se repetiría un valor en una columna que debe ser única.",
                "Usa otro valor, o edita la fila que ya existe en lugar de insertar una nueva.",
            )
            "23503" -> {
                val k = keyRx.find(detail ?: "")
                val referenced = detail?.contains("is still referenced") == true || detail?.contains("todavía es referida") == true
                val other = quotedRx.findAll(detail ?: "").map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.lastOrNull()
                if (referenced) x(
                    "Otras filas dependen de esta",
                    "No se puede borrar o cambiar porque la tabla «${other ?: "?"}» tiene filas que apuntan a ${k?.let { "${it.groupValues[1]} = ${it.groupValues[2]}" } ?: "este registro"}.",
                    "Borra o cambia primero esas filas, o define la llave foránea con ON DELETE CASCADE si quieres que se borren juntas.",
                ) else x(
                    "El registro relacionado no existe",
                    "Pusiste ${k?.let { "${it.groupValues[1]} = ${it.groupValues[2]}" } ?: "un valor"}, pero en la tabla «${other ?: "referenciada"}» no hay ninguna fila con ese valor.",
                    "Crea primero el registro en «${other ?: "la otra tabla"}» o usa un valor que sí exista.",
                )
            }
            "23502" -> x(
                "Falta un valor obligatorio",
                "La columna «${m.column ?: first ?: "?"}» no acepta valores vacíos (NULL).",
                "Escribe un valor para esa columna, o dale un valor por defecto en Estructura.",
            )
            "23514" -> x(
                "El valor no pasa una validación",
                "La restricción «${m.constraint ?: "?"}» rechazó la fila.",
                "Revisa la regla de la restricción en la pestaña Estructura y ajusta el valor.",
            )
            "23P01" -> x("Choque con otra fila", "Una restricción de exclusión impide que esta fila conviva con otra.", null)
            "22001" -> x(
                "El texto es demasiado largo",
                "El valor no cabe: la columna tiene un límite de ${Regex("\\((\\d+)\\)").find(msg)?.groupValues?.get(1) ?: "caracteres"}.",
                "Acorta el texto o cambia la columna a un tipo más grande (por ejemplo text).",
            )
            "22003" -> x(
                "Número fuera de rango",
                "El número es demasiado grande (o pequeño) para el tipo de la columna.",
                "Usa un tipo más amplio, como bigint o numeric.",
            )
            "22007", "22008" -> x(
                "Fecha u hora inválida",
                "No se pudo interpretar ${quoted.lastOrNull()?.let { "«$it»" } ?: "el valor"} como fecha u hora.",
                "Usa el formato aaaa-mm-dd (por ejemplo 2026-12-03) y hh:mm:ss para la hora.",
            )
            "22012" -> x("División entre cero", "Una expresión intentó dividir entre cero.", "Usa NULLIF(divisor, 0) para evitarlo.")
            "22004", "22005" -> x("Valor no permitido", msg, null)
            "21000" -> x(
                "La subconsulta devolvió más de una fila",
                "Se usó una subconsulta donde solo cabe un valor, pero regresó varias filas.",
                "Agrega LIMIT 1, filtra más, o usa IN (…) en lugar de =.",
            )
            "42702" -> x(
                "Nombre de columna ambiguo",
                "«${first ?: "?"}» existe en más de una de las tablas de la consulta.",
                "Escribe el nombre con su tabla: tabla.${first ?: "columna"}.",
            )
            "42803" -> x(
                "Falta agrupar una columna",
                "${first?.let { "«$it»" } ?: "Una columna"} aparece en el SELECT pero no está en el GROUP BY ni dentro de una función como count() o sum().",
                "Agrégala al GROUP BY o envuélvela en una función de agregado.",
            )
            "42P07" -> x("Esa tabla ya existe", "Ya hay una tabla o índice llamado «${first ?: "?"}».", "Elige otro nombre o usa IF NOT EXISTS.")
            "42701" -> x("Esa columna ya existe", "La tabla ya tiene una columna «${first ?: "?"}».", "Usa otro nombre.")
            "42710" -> x("Ese objeto ya existe", msg, "Elige otro nombre.")
            "42P06" -> x("Ese esquema ya existe", msg, null)
            "3F000" -> x("El esquema no existe", "No hay un esquema llamado «${first ?: "?"}».", "Revisa el nombre o créalo con CREATE SCHEMA.")
            "42501" -> x(
                "No tienes permiso",
                "El usuario de esta conexión no tiene permiso para hacer eso${first?.let { " sobre «$it»" } ?: ""}.",
                "Pide al dueño de la base un GRANT, o conéctate con un usuario que tenga permisos.",
            )
            "2BP01" -> x(
                "Hay objetos que dependen de esto",
                "No se puede borrar porque otros objetos (vistas, llaves foráneas) lo usan." + (detail?.let { "\n$it" } ?: ""),
                "Borra primero lo que depende, o agrega CASCADE para borrarlo todo junto (con cuidado).",
            )
            "42830" -> x(
                "La llave foránea no tiene a qué apuntar",
                "La columna referenciada debe ser llave primaria o tener una restricción única.",
                "Agrega una restricción UNIQUE o PRIMARY KEY a la columna de la otra tabla.",
            )
            "42846" -> x("No se puede convertir el tipo", msg, "Usa una conversión explícita con USING en el cambio de tipo, por ejemplo USING columna::nuevo_tipo.")
            "42P16", "42611" -> x("Definición inválida", msg, null)
            "25P02" -> x(
                "La transacción está abortada",
                "Una instrucción anterior falló dentro de la transacción y Postgres ignora todo hasta que termine.",
                "Ejecuta ROLLBACK y vuelve a empezar.",
            )
            "25006" -> x("La base está en modo solo lectura", "Esta conexión no permite escribir (réplica o transacción de solo lectura).", null)
            "40P01" -> x("Bloqueo mutuo (deadlock)", "Dos operaciones se esperaban entre sí y Postgres canceló esta.", "Vuelve a intentarlo.")
            "55P03" -> x("La tabla está bloqueada", "Otra sesión tiene bloqueada la tabla o la fila.", "Espera un momento y vuelve a intentarlo.")
            "57014" -> x("Consulta cancelada", "La consulta se detuvo antes de terminar.", null)
            "28P01" -> x("Contraseña incorrecta", "El servidor rechazó la contraseña del usuario «${first ?: "?"}».", "Revisa usuario y contraseña en la conexión.")
            "28000" -> x(
                "Acceso no autorizado",
                "El servidor no permite que este usuario entre desde tu dirección.",
                "Agrega una regla en pg_hba.conf para tu IP, usuario y base, y recarga Postgres.",
            )
            "3D000" -> x("La base de datos no existe", "No hay una base llamada «${first ?: "?"}» en este servidor.", "Revisa el nombre de la base en la conexión.")
            "53300" -> x("Demasiadas conexiones", "El servidor llegó a su límite de conexiones.", "Cierra conexiones que no uses o sube max_connections.")
            "57P01", "57P02", "57P03" -> x("El servidor se está apagando o reiniciando", msg, "Espera un momento y vuelve a conectarte.")
            "0A000" -> x("Función no soportada", msg, null)
            "54000" -> x("Se rebasó un límite del servidor", msg, null)
            "P0001" -> x("Error lanzado por una función", msg, null)
            else -> byClass(code, msg, ::x)
        }
    }

    private fun byClass(code: String, msg: String, x: (String, String, String?, String?) -> Explained): Explained = when (code.take(2)) {
        "22" -> x("Dato inválido", msg, "Revisa que el valor tenga el formato del tipo de la columna.", null)
        "23" -> x("Se violó una restricción", msg, null, null)
        "42" -> x("Error en la consulta", msg, "Revisa nombres, tipos y sintaxis.", null)
        "08" -> x("Problema de conexión", msg, null, null)
        "53" -> x("Al servidor le faltan recursos", msg, null, null)
        else -> x("Error de Postgres", msg, null, null)
    }

    private fun typeFromMsg(msg: String): String? =
        Regex("type (\\w[\\w ]*?):|tipo (\\w[\\w ]*?):").find(msg)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.let { spanishType(it) }

    fun spanishType(t: String): String = when (t.lowercase()) {
        "timestamp with time zone", "timestamptz" -> "fecha y hora"
        "timestamp without time zone", "timestamp" -> "fecha y hora"
        "text", "character varying", "varchar" -> "texto"
        "integer", "int4" -> "número entero"
        "bigint", "int8" -> "número entero grande"
        "smallint", "int2" -> "número entero pequeño"
        "numeric" -> "número decimal"
        "boolean", "bool" -> "sí/no (boolean)"
        "date" -> "fecha"
        "uuid" -> "uuid"
        "json", "jsonb" -> "JSON"
        else -> t
    }

    private fun syntaxFix(near: String?, sql: String?): String {
        val n = near?.lowercase()
        return when {
            n == null || n.isEmpty() -> "Revisa que no falte cerrar un paréntesis o una comilla, ni la última parte de la instrucción."
            n == "from" -> "Puede sobrar una coma justo antes de FROM, o faltar la lista de columnas después de SELECT."
            n == "where" -> "Revisa lo que va antes del WHERE: quizá falta el nombre de la tabla o sobra una coma."
            n == ")" -> "Puede sobrar una coma antes de «)» o faltar un valor."
            n == "," -> "Puede haber dos comas seguidas o faltar algo entre ellas."
            n in Sqlish.reserved -> "«$near» es una palabra reservada. Si es el nombre de una columna o tabla, escríbelo entre comillas dobles: \"$near\"."
            sql?.count { it == '\'' }?.rem(2) == 1 -> "Hay una comilla simple sin cerrar."
            else -> "Revisa comas, comillas y paréntesis justo antes del marcador."
        }
    }

    /** Postgres pasa a minúsculas los nombres sin comillas: "Clientes" solo se encuentra entre comillas dobles. */
    private fun caseFix(name: String, suggestion: String?): String? =
        if (suggestion != null && suggestion.lowercase() == name.lowercase() && suggestion != name)
            "El nombre real lleva mayúsculas. Escríbelo entre comillas dobles: \"$suggestion\"."
        else null

    /** El nombre más parecido (distancia de edición), si es razonablemente cercano. */
    fun similar(name: String, pool: Collection<String>?): String? {
        if (pool.isNullOrEmpty()) return null
        val target = name.lowercase()
        pool.firstOrNull { it.lowercase() == target && it != name }?.let { return it }
        val best = pool.minByOrNull { lev(it.lowercase(), target) } ?: return null
        val d = lev(best.lowercase(), target)
        return best.takeIf { d <= maxOf(2, target.length / 3) && it != name }
    }

    private fun lev(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]; dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }
}

private object Sqlish {
    val reserved = com.pgslate.android.db.Sql.reserved
}
