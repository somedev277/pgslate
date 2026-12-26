package com.pgslate.android.db

import com.pgslate.android.data.ConnectionProfile
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.postgresql.PGConnection
import java.sql.Connection
import java.sql.DriverManager
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.util.Properties
import java.util.concurrent.Executors

/**
 * Una conexión abierta a Postgres. Todo el JDBC corre en un solo hilo propio para no bloquear
 * la interfaz; [cancel] se llama desde otro hilo y le pide al servidor que detenga la consulta.
 */
class PgSession(val profile: ConnectionProfile) {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "pg-${profile.database}").apply { isDaemon = true } }
    private val dispatcher = executor.asCoroutineDispatcher()
    private var conn: Connection? = null
    @Volatile private var running: Statement? = null

    var serverVersion: String = ""
        private set

    /** La base a la que quedó conectada (útil cuando el perfil no fija una). */
    @Volatile var currentDb: String = ""
        private set

    companion object {
        init { Class.forName("org.postgresql.Driver") }
        const val PAGE = 100
        const val MAX_ROWS = 2000
    }

    private fun open(): Connection {
        val p = profile
        val props = Properties().apply {
            setProperty("user", p.user)
            setProperty("password", p.password)
            setProperty("connectTimeout", "10")
            setProperty("loginTimeout", "12")
            setProperty("tcpKeepAlive", "true")
            setProperty("ApplicationName", "PgSlate")
            when (p.effectiveSslMode) {
                "verify-full" -> {
                    setProperty("sslmode", "verify-full")
                }
                "require" -> {
                    setProperty("sslmode", "require")
                    setProperty("sslfactory", "org.postgresql.ssl.NonValidatingFactory")
                }
                else -> {
                    setProperty("sslmode", "disable")
                }
            }
            // Sin caché de sentencias preparadas del lado del servidor: evita errores tras cambios de estructura.
            setProperty("prepareThreshold", "0")
            // Sin GSS/Kerberos: Android no tiene org.ietf.jgss.
            setProperty("gssEncMode", "disable")
        }
        fun url(db: String) = "jdbc:postgresql://${p.host.trim()}:${p.port}/$db"
        val wanted = p.database.trim()
        // Sin base indicada se entra a «postgres» (la de mantenimiento, como PostgreSQL); si ese servidor no la tiene, a template1.
        val c = if (wanted.isNotEmpty()) DriverManager.getConnection(url(wanted), props) else try {
            DriverManager.getConnection(url("postgres"), props)
        } catch (e: java.sql.SQLException) {
            if (e.sqlState != "3D000") throw e
            DriverManager.getConnection(url("template1"), props)
        }
        c.autoCommit = true
        serverVersion = runCatching { c.metaData.databaseProductVersion }.getOrDefault("")
        currentDb = runCatching { c.catalog }.getOrNull()?.takeIf { it.isNotBlank() } ?: wanted
        return c
    }

    private fun ensure(): Connection {
        val c = conn
        if (c != null && !c.isClosed) return c
        return open().also { conn = it }
    }

    suspend fun connect() = withContext(dispatcher) { ensure(); Unit }

    suspend fun <T> use(block: (Connection) -> T): T = withContext(dispatcher) {
        val c = ensure()
        try {
            block(c)
        } catch (e: SQLException) {
            // Si se cayó la conexión, la siguiente operación abre una nueva. No se reintenta aquí:
            // repetir un UPDATE que quizá sí llegó al servidor sería peor que avisar.
            if (e.sqlState?.startsWith("08") == true) {
                runCatching { c.close() }
                conn = null
            }
            throw e
        }
    }

    /** Detiene la consulta en curso. Se puede llamar desde cualquier hilo. */
    fun cancel() {
        val st = running ?: return
        Thread { runCatching { st.cancel() } }.start()
    }

    fun close() {
        cancel()
        executor.execute { runCatching { conn?.close() }; conn = null }
        executor.shutdown()
    }

    private fun <S : Statement, T> tracked(st: S, block: (S) -> T): T {
        running = st
        try { return block(st) } finally { running = null; runCatching { st.close() } }
    }

    // ---------- Consultas libres ----------

    /** Ejecuta SQL escrito por el usuario (puede llevar varias sentencias). */
    suspend fun execute(sql: String): QueryResult = use { c ->
        val t0 = System.nanoTime()
        tracked(c.createStatement()) { st ->
            st.fetchSize = 500
            var isRs = st.execute(sql)
            var last: QueryResult? = null
            var updates = 0
            var statements = 0
            while (true) {
                if (isRs) {
                    statements++
                    st.resultSet.use { rs -> last = readResult(rs, MAX_ROWS, 0, 0) }
                } else {
                    val n = st.updateCount
                    if (n == -1) break
                    statements++
                    if (n > 0) updates += n
                }
                isRs = st.moreResults
            }
            val notices = generateSequence(st.warnings) { it.nextWarning }.mapNotNull { it.message }.toList()
            val ms = (System.nanoTime() - t0) / 1_000_000
            (last ?: QueryResult(emptyList(), emptyList(), false, updates, statements, ms))
                .copy(updateCount = updates, statements = statements, millis = ms, notices = notices)
        }
    }

    /** Ejecuta varias sentencias DDL/DML en una sola transacción: o todas o ninguna. */
    suspend fun transaction(statements: List<String>): Long = use { c ->
        val t0 = System.nanoTime()
        c.autoCommit = false
        try {
            tracked(c.createStatement()) { st -> statements.forEach { st.execute(it) } }
            c.commit()
        } catch (e: Exception) {
            runCatching { c.rollback() }
            throw e
        } finally {
            runCatching { c.autoCommit = true }
        }
        (System.nanoTime() - t0) / 1_000_000
    }

    suspend fun prepared(sql: String, params: List<String?>, maxRows: Int = MAX_ROWS): QueryResult = use { c ->
        val t0 = System.nanoTime()
        tracked(c.prepareStatement(sql)) { ps ->
            bind(ps, params)
            if (ps.execute()) {
                ps.resultSet.use { rs -> readResult(rs, maxRows, 1, (System.nanoTime() - t0) / 1_000_000) }
            } else QueryResult(emptyList(), emptyList(), false, ps.updateCount, 1, (System.nanoTime() - t0) / 1_000_000)
        }
    }

    private fun bind(ps: PreparedStatement, params: List<String?>) {
        params.forEachIndexed { i, v -> if (v == null) ps.setNull(i + 1, java.sql.Types.VARCHAR) else ps.setString(i + 1, v) }
    }

    private fun readResult(rs: ResultSet, maxRows: Int, statements: Int, ms: Long): QueryResult {
        val md = rs.metaData
        val n = md.columnCount
        val cols = (1..n).map { ResultColumn(md.getColumnLabel(it), md.getColumnTypeName(it) ?: "") }
        val rows = ArrayList<Array<String?>>()
        var truncated = false
        while (rs.next()) {
            if (rows.size >= maxRows) { truncated = true; break }
            rows += Array(n) { rs.getString(it + 1) }
        }
        return QueryResult(cols, rows, truncated, -1, statements, ms)
    }

    private fun <T> list(c: Connection, sql: String, vararg params: String?, map: (ResultSet) -> T): List<T> =
        c.prepareStatement(sql).use { ps ->
            bind(ps, params.toList())
            ps.executeQuery().use { rs -> buildList { while (rs.next()) add(map(rs)) } }
        }

    // ---------- Catálogo ----------

    /** Bases a las que este usuario puede entrar. */
    suspend fun databases(): List<String> = use { c ->
        list(c, """
            SELECT datname FROM pg_database
            WHERE datallowconn AND NOT datistemplate AND has_database_privilege(datname, 'CONNECT')
            ORDER BY datname
        """.trimIndent()) { it.getString(1) }
    }

    suspend fun schemas(): List<String> = use { c ->
        list(c, """
            SELECT nspname FROM pg_namespace
            WHERE nspname !~ '^pg_' AND nspname <> 'information_schema'
            ORDER BY nspname <> 'public', nspname
        """.trimIndent()) { it.getString(1) }
    }

    /**
     * Carga todas las tablas y sus particiones en una sola consulta ligera de catálogo (pg_class),
     * sin llamadas a disco (pg_total_relation_size) ni vistas pesadas (pg_stat_all_tables).
     */
    private fun queryTablesFast(c: Connection, schema: String?): List<TableInfo> {
        val whereSchema = if (schema != null) {
            "(n.nspname = ? OR pn.nspname = ?)"
        } else {
            "n.nspname !~ '^pg_' AND n.nspname <> 'information_schema'"
        }
        val sql = """
            SELECT n.nspname, c.relname, c.relkind,
                   GREATEST(c.reltuples, 0)::bigint,
                   CASE WHEN c.relkind IN ('r','m','p') THEN GREATEST(c.relpages, 0)::bigint * 8192 ELSE 0 END,
                   obj_description(c.oid, 'pg_class'),
                   c.relispartition,
                   pn.nspname, pc.relname,
                   CASE WHEN c.relispartition THEN pg_get_expr(c.relpartbound, c.oid) END
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            LEFT JOIN pg_inherits inh ON inh.inhrelid = c.oid AND c.relispartition
            LEFT JOIN pg_class pc ON pc.oid = inh.inhparent
            LEFT JOIN pg_namespace pn ON pn.oid = pc.relnamespace
            WHERE $whereSchema
              AND c.relkind IN ('r','v','m','p','f')
            ORDER BY n.nspname <> 'public', n.nspname, c.relname
        """.trimIndent()

        val parents = ArrayList<TableInfo>()
        val partsByParent = HashMap<Pair<String, String>, MutableList<PartitionInfo>>()

        val mapper: (ResultSet) -> Unit = { rs ->
            val sch = rs.getString(1)
            val name = rs.getString(2)
            val kind = RelKind.of(rs.getString(3)[0])
            val rows = rs.getLong(4)
            val size = rs.getLong(5)
            val comment = rs.getString(6)
            val isPart = rs.getBoolean(7)
            if (isPart) {
                val pSch = rs.getString(8)
                val pName = rs.getString(9)
                if (pSch != null && pName != null) {
                    partsByParent.getOrPut(pSch to pName) { ArrayList() }
                        .add(PartitionInfo(sch, name, rows, size, rs.getString(10)))
                }
            } else if (schema == null || sch == schema) {
                parents.add(TableInfo(sch, name, kind, rows, size, comment))
            }
        }

        if (schema != null) list(c, sql, schema, schema, map = mapper)
        else list(c, sql, map = mapper)

        return parents.map { t ->
            val parts = partsByParent[t.schema to t.name].orEmpty()
            if (parts.isEmpty()) t
            else {
                val totalRows = if (t.kind == RelKind.Partitioned && t.estRows == 0L) parts.sumOf { it.estRows } else t.estRows
                val totalSize = if (t.kind == RelKind.Partitioned && t.sizeBytes == 0L) parts.sumOf { it.sizeBytes } else t.sizeBytes
                t.copy(estRows = totalRows, sizeBytes = totalSize, partitions = parts)
            }
        }
    }

    suspend fun allTables(): List<TableInfo> = use { c -> queryTablesFast(c, null) }

    suspend fun tables(schema: String): List<TableInfo> = use { c -> queryTablesFast(c, schema) }

    suspend fun detail(t: TableInfo): TableDetail = use { c ->
        val reg = "(quote_ident(?) || '.' || quote_ident(?))::regclass"
        val fks = list(c, """
            SELECT co.conname, a.attname, nf.nspname, cf.relname, af.attname
            FROM pg_constraint co
            CROSS JOIN LATERAL unnest(co.conkey, co.confkey) AS k(l, f)
            JOIN pg_attribute a ON a.attrelid = co.conrelid AND a.attnum = k.l
            JOIN pg_class cf ON cf.oid = co.confrelid
            JOIN pg_namespace nf ON nf.oid = cf.relnamespace
            JOIN pg_attribute af ON af.attrelid = co.confrelid AND af.attnum = k.f
            WHERE co.contype = 'f' AND co.conrelid = $reg
        """.trimIndent(), t.schema, t.name) { it.getString(2) to FkRef(it.getString(1), it.getString(3), it.getString(4), it.getString(5)) }
            .toMap()
        val cols = list(c, """
            SELECT a.attname, format_type(a.atttypid, a.atttypmod), t.typname, a.attnotnull,
                   pg_get_expr(d.adbin, d.adrelid), a.attnum, a.attidentity <> '', a.attgenerated <> '',
                   col_description(a.attrelid, a.attnum),
                   EXISTS (SELECT 1 FROM pg_index i WHERE i.indrelid = a.attrelid AND i.indisprimary AND a.attnum = ANY (i.indkey))
            FROM pg_attribute a
            JOIN pg_type t ON t.oid = a.atttypid
            LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum
            WHERE a.attrelid = $reg AND a.attnum > 0 AND NOT a.attisdropped
            ORDER BY a.attnum
        """.trimIndent(), t.schema, t.name) {
            val name = it.getString(1)
            ColumnInfo(name, it.getString(2), it.getString(3), it.getBoolean(4), it.getString(5), it.getInt(6),
                it.getBoolean(7), it.getBoolean(8), it.getString(9), it.getBoolean(10), fks[name])
        }
        val idx = list(c, """
            SELECT i.relname, pg_get_indexdef(ix.indexrelid), ix.indisunique, ix.indisprimary, pg_relation_size(i.oid)
            FROM pg_index ix JOIN pg_class i ON i.oid = ix.indexrelid
            WHERE ix.indrelid = $reg
            ORDER BY ix.indisprimary DESC, i.relname
        """.trimIndent(), t.schema, t.name) { IndexInfo(it.getString(1), it.getString(2), it.getBoolean(3), it.getBoolean(4), it.getLong(5)) }
        val cons = list(c, """
            SELECT conname, contype, pg_get_constraintdef(oid) FROM pg_constraint
            WHERE conrelid = $reg ORDER BY contype, conname
        """.trimIndent(), t.schema, t.name) { ConstraintInfo(it.getString(1), it.getString(2)[0], it.getString(3)) }
        TableDetail(t, cols, idx, cons)
    }

    /** Llaves foráneas de otras tablas que apuntan a [t], leídas del catálogo (sirve para cualquier base). */
    suspend fun referencedBy(t: TableInfo): List<RefIn> = use { c ->
        list(c, """
            SELECT co.conname, n.nspname, cl.relname, a.attname, format_type(a.atttypid, a.atttypmod), af.attname
            FROM pg_constraint co
            JOIN pg_class cl ON cl.oid = co.conrelid
            JOIN pg_namespace n ON n.oid = cl.relnamespace
            CROSS JOIN LATERAL unnest(co.conkey, co.confkey) AS k(l, f)
            JOIN pg_attribute a ON a.attrelid = co.conrelid AND a.attnum = k.l
            JOIN pg_attribute af ON af.attrelid = co.confrelid AND af.attnum = k.f
            WHERE co.contype = 'f' AND NOT cl.relispartition AND co.confrelid = (quote_ident(?) || '.' || quote_ident(?))::regclass
            ORDER BY cl.relname, a.attname
        """.trimIndent(), t.schema, t.name) {
            RefIn(it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getString(6))
        }
    }

    /** Explora el grafo de llaves foráneas multi-salto a partir de [schema].[table]. */
    suspend fun exploreRelations(
        schema: String,
        table: String,
        refColumn: String? = null,
        refValue: String? = null,
        maxDepth: Int = 3,
    ): RelationExploreResponse = use { c ->
        data class FkEdge(
            val constraint: String,
            val fromSchema: String,
            val fromTable: String,
            val fromCol: String,
            val fromType: String,
            val toSchema: String,
            val toTable: String,
            val toCol: String,
            val toType: String,
        )

        data class TableMeta(
            val estRows: Long,
            var pkCol: String? = null,
            var pkType: String? = null,
            val cols: MutableList<Triple<String, String, Boolean>> = mutableListOf(),
        )

        data class JoinStep(
            val fromAlias: Int,
            val fromCol: String,
            val toSchema: String,
            val toTable: String,
            val toCol: String,
        )

        data class GraphItem(
            var node: RelationNode,
            val joins: List<JoinStep>,
            val whereCol: String,
            val whereType: String,
            val pathTables: Set<Pair<String, String>>,
            val canExpandIncoming: Boolean,
            val canExpandOutgoing: Boolean,
        )

        fun shortName(s: String, t: String) = if (s == "public") t else "$s.$t"

        fun colPriority(typname: String, name: String): Int {
            val low = name.lowercase()
            val textLike = typname in setOf("varchar", "text", "bpchar", "name")
            if (textLike && (
                    "nom" in low || "name" in low || "tit" in low || "desc" in low ||
                        "cod" in low || "folio" in low || "sku" in low || "alias" in low || "clave" in low
                    )
            ) return 0
            if (textLike) return 1
            if (typname in setOf("numeric", "int2", "int4", "int8", "float4", "float8", "date", "timestamp", "timestamptz", "time")) return 2
            if (typname in setOf("bool", "uuid")) return 3
            return 4
        }

        fun pickLabelExpr(meta: TableMeta?, alias: String, excludeCol: String, fallbackCol: String): String {
            if (meta == null) return "COALESCE($alias.${Sql.ident(fallbackCol)}::text, '')"
            val picked = meta.cols.mapIndexedNotNull { idx, (name, typ, isPk) ->
                if (isPk || name == excludeCol) null else Triple(colPriority(typ, name), idx, name)
            }.sortedWith(compareBy({ it.first }, { it.second })).take(3).map { it.third }
            if (picked.isEmpty()) {
                val fb = meta.pkCol ?: fallbackCol
                return "COALESCE($alias.${Sql.ident(fb)}::text, '')"
            }
            val parts = picked.joinToString(", ") { col ->
                "NULLIF(left(btrim(COALESCE($alias.${Sql.ident(col)}::text, '')), 48), '')"
            }
            return "concat_ws(' · ', $parts)"
        }

        val edges = list(c, """
            SELECT co.conname,
                   n1.nspname, c1.relname, a1.attname, format_type(a1.atttypid, a1.atttypmod),
                   n2.nspname, c2.relname, a2.attname, format_type(a2.atttypid, a2.atttypmod)
            FROM pg_constraint co
            JOIN pg_class c1 ON c1.oid = co.conrelid
            JOIN pg_namespace n1 ON n1.oid = c1.relnamespace
            JOIN pg_class c2 ON c2.oid = co.confrelid
            JOIN pg_namespace n2 ON n2.oid = c2.relnamespace
            CROSS JOIN LATERAL unnest(co.conkey, co.confkey) AS k(l, f)
            JOIN pg_attribute a1 ON a1.attrelid = co.conrelid AND a1.attnum = k.l
            JOIN pg_attribute a2 ON a2.attrelid = co.confrelid AND a2.attnum = k.f
            WHERE co.contype = 'f'
              AND NOT c1.relispartition AND NOT c2.relispartition
              AND c1.relkind IN ('r','p') AND c2.relkind IN ('r','p')
              AND n1.nspname !~ '^pg_' AND n1.nspname <> 'information_schema'
              AND n2.nspname !~ '^pg_' AND n2.nspname <> 'information_schema'
              AND cardinality(co.conkey) = 1
            ORDER BY c1.relname, a1.attname
        """.trimIndent()) {
            FkEdge(
                it.getString(1),
                it.getString(2), it.getString(3), it.getString(4), it.getString(5),
                it.getString(6), it.getString(7), it.getString(8), it.getString(9),
            )
        }

        val incomingMap = mutableMapOf<Pair<String, String>, MutableList<FkEdge>>()
        val outgoingMap = mutableMapOf<Pair<String, String>, MutableList<FkEdge>>()
        for (e in edges) {
            incomingMap.getOrPut(e.toSchema to e.toTable) { mutableListOf() }.add(e)
            outgoingMap.getOrPut(e.fromSchema to e.fromTable) { mutableListOf() }.add(e)
        }

        val tableMeta = mutableMapOf<Pair<String, String>, TableMeta>()
        tracked(c.prepareStatement("""
            SELECT n.nspname, c.relname, GREATEST(c.reltuples::bigint, 0),
                   a.attname, format_type(a.atttypid, a.atttypmod), t.typname,
                   EXISTS(
                       SELECT 1 FROM pg_constraint pk
                       WHERE pk.conrelid = c.oid AND pk.contype = 'p'
                         AND a.attnum = ANY(pk.conkey) AND cardinality(pk.conkey) = 1
                   ) AS is_pk
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
            JOIN pg_type t ON t.oid = a.atttypid
            WHERE n.nspname !~ '^pg_' AND n.nspname <> 'information_schema'
              AND c.relkind IN ('r','p','v','m','f') AND NOT c.relispartition
              AND t.typname <> 'bytea'
            ORDER BY n.nspname, c.relname, is_pk DESC, a.attnum
        """.trimIndent())) { ps ->
            ps.executeQuery().use { rs ->
                while (rs.next()) {
                    val key = rs.getString(1) to rs.getString(2)
                    val estRows = rs.getLong(3)
                    val colName = rs.getString(4)
                    val colFmt = rs.getString(5)
                    val typname = rs.getString(6)
                    val isPk = rs.getBoolean(7)
                    val meta = tableMeta.getOrPut(key) { TableMeta(estRows) }
                    if (isPk && meta.pkCol == null) {
                        meta.pkCol = colName
                        meta.pkType = colFmt
                    }
                    meta.cols.add(Triple(colName, typname, isPk))
                }
            }
        }

        val depthLimit = maxDepth.coerceIn(1, 3)
        val maxNodes = 48
        val originKey = schema to table
        val originMeta = tableMeta[originKey]
        val effectiveOriginCol = refColumn ?: originMeta?.pkCol
        val effectiveOriginType = when {
            effectiveOriginCol != null && originMeta?.pkCol == effectiveOriginCol -> originMeta.pkType
            effectiveOriginCol != null -> incomingMap[originKey]?.firstOrNull { it.toCol == effectiveOriginCol }?.toType
            else -> null
        } ?: "text"

        val items = mutableListOf<GraphItem>()
        val queue = ArrayDeque<Int>()
        val seenEdges = mutableSetOf<String>()

        // Salto 1: tablas que referencian al origen
        incomingMap[originKey].orEmpty().forEach { e ->
            if (items.size >= maxNodes) return@forEach
            if (refColumn != null && refColumn != e.toCol) return@forEach
            val sig = "in:root->${e.fromSchema}.${e.fromTable}.${e.fromCol}:${e.constraint}"
            if (!seenEdges.add(sig)) return@forEach
            val targetKey = e.fromSchema to e.fromTable
            val id = items.size.toString()
            items.add(
                GraphItem(
                    node = RelationNode(
                        id = id,
                        parentId = null,
                        depth = 1,
                        direction = "incoming",
                        schema = e.fromSchema,
                        table = e.fromTable,
                        column = e.fromCol,
                        columnType = e.fromType,
                        viaSchema = schema,
                        viaTable = table,
                        viaColumn = e.toCol,
                        fromColumn = e.toCol,
                        constraint = e.constraint,
                        pathLabel = "${shortName(e.fromSchema, e.fromTable)}.${e.fromCol} → ${e.toCol}",
                        estRows = tableMeta[targetKey]?.estRows ?: 0L,
                    ),
                    joins = listOf(JoinStep(0, e.toCol, e.fromSchema, e.fromTable, e.fromCol)),
                    whereCol = e.toCol,
                    whereType = e.toType,
                    pathTables = setOf(originKey, targetKey),
                    canExpandIncoming = true,
                    canExpandOutgoing = true,
                ),
            )
            queue.addLast(items.size - 1)
        }

        // Salto 1: referencias salientes directas del origen
        outgoingMap[originKey].orEmpty().forEach { e ->
            if (items.size >= maxNodes) return@forEach
            val targetKey = e.toSchema to e.toTable
            if (targetKey == originKey) return@forEach
            val sig = "out:root->${e.toSchema}.${e.toTable}.${e.toCol}:${e.constraint}"
            if (!seenEdges.add(sig)) return@forEach
            val id = items.size.toString()
            val whereCol = effectiveOriginCol ?: e.fromCol
            val whereType = if (whereCol == effectiveOriginCol) effectiveOriginType else e.fromType
            items.add(
                GraphItem(
                    node = RelationNode(
                        id = id,
                        parentId = null,
                        depth = 1,
                        direction = "outgoing",
                        schema = e.toSchema,
                        table = e.toTable,
                        column = e.toCol,
                        columnType = e.toType,
                        viaSchema = schema,
                        viaTable = table,
                        viaColumn = e.fromCol,
                        fromColumn = e.fromCol,
                        constraint = e.constraint,
                        pathLabel = "${e.fromCol} → ${shortName(e.toSchema, e.toTable)}.${e.toCol}",
                        estRows = tableMeta[targetKey]?.estRows ?: 0L,
                    ),
                    joins = listOf(JoinStep(0, e.fromCol, e.toSchema, e.toTable, e.toCol)),
                    whereCol = whereCol,
                    whereType = whereType,
                    pathTables = setOf(originKey, targetKey),
                    canExpandIncoming = false,
                    canExpandOutgoing = true,
                ),
            )
            queue.addLast(items.size - 1)
        }

        // Expansión BFS multi-salto automática
        while (queue.isNotEmpty() && items.size < maxNodes) {
            val parentIdx = queue.removeFirst()
            val parent = items[parentIdx]
            if (parent.node.depth >= depthLimit) continue
            val parentKey = parent.node.schema to parent.node.table
            val parentAliasIdx = parent.joins.size

            if (parent.canExpandOutgoing) {
                outgoingMap[parentKey].orEmpty().forEach { e ->
                    if (items.size >= maxNodes) return@forEach
                    val targetKey = e.toSchema to e.toTable
                    if (targetKey in parent.pathTables || e.fromCol == parent.node.column) return@forEach
                    val sig = "out_via:${parentKey.first}.${parentKey.second}->${e.toSchema}.${e.toTable}.${e.toCol}:${e.constraint}"
                    if (!seenEdges.add(sig)) return@forEach
                    val nextDepth = parent.node.depth + 1
                    val id = items.size.toString()
                    items.add(
                        GraphItem(
                            node = RelationNode(
                                id = id,
                                parentId = parent.node.id,
                                depth = nextDepth,
                                direction = "outgoing_via",
                                schema = e.toSchema,
                                table = e.toTable,
                                column = e.toCol,
                                columnType = e.toType,
                                viaSchema = parentKey.first,
                                viaTable = parentKey.second,
                                viaColumn = e.fromCol,
                                fromColumn = e.fromCol,
                                constraint = e.constraint,
                                pathLabel = "vía ${shortName(parentKey.first, parentKey.second)}.${e.fromCol} → ${shortName(e.toSchema, e.toTable)}.${e.toCol}",
                                estRows = tableMeta[targetKey]?.estRows ?: 0L,
                            ),
                            joins = parent.joins + JoinStep(parentAliasIdx, e.fromCol, e.toSchema, e.toTable, e.toCol),
                            whereCol = parent.whereCol,
                            whereType = parent.whereType,
                            pathTables = parent.pathTables + targetKey,
                            canExpandIncoming = false,
                            canExpandOutgoing = nextDepth < depthLimit,
                        ),
                    )
                    queue.addLast(items.size - 1)
                }
            }

            if (parent.canExpandIncoming) {
                incomingMap[parentKey].orEmpty().forEach { e ->
                    if (items.size >= maxNodes) return@forEach
                    val targetKey = e.fromSchema to e.fromTable
                    if (targetKey in parent.pathTables) return@forEach
                    val sig = "in2:${parentKey.first}.${parentKey.second}->${e.fromSchema}.${e.fromTable}.${e.fromCol}:${e.constraint}"
                    if (!seenEdges.add(sig)) return@forEach
                    val nextDepth = parent.node.depth + 1
                    val id = items.size.toString()
                    items.add(
                        GraphItem(
                            node = RelationNode(
                                id = id,
                                parentId = parent.node.id,
                                depth = nextDepth,
                                direction = "incoming",
                                schema = e.fromSchema,
                                table = e.fromTable,
                                column = e.fromCol,
                                columnType = e.fromType,
                                viaSchema = parentKey.first,
                                viaTable = parentKey.second,
                                viaColumn = e.toCol,
                                fromColumn = e.toCol,
                                constraint = e.constraint,
                                pathLabel = "vía ${shortName(parentKey.first, parentKey.second)}: ${shortName(e.fromSchema, e.fromTable)}.${e.fromCol} → ${e.toCol}",
                                estRows = tableMeta[targetKey]?.estRows ?: 0L,
                            ),
                            joins = parent.joins + JoinStep(parentAliasIdx, e.toCol, e.fromSchema, e.fromTable, e.fromCol),
                            whereCol = parent.whereCol,
                            whereType = parent.whereType,
                            pathTables = parent.pathTables + targetKey,
                            canExpandIncoming = nextDepth < depthLimit,
                            canExpandOutgoing = nextDepth < depthLimit,
                        ),
                    )
                    queue.addLast(items.size - 1)
                }
            }
        }

        val trimmedValue = refValue?.trim()?.takeIf { it.isNotEmpty() }
        var originSummary: String? = null

        if (trimmedValue != null) {
            runCatching { c.createStatement().use { it.execute("SET statement_timeout = '1500'") } }
            try {
                if (effectiveOriginCol != null) {
                    val lblExpr = pickLabelExpr(originMeta, "a0", effectiveOriginCol, effectiveOriginCol)
                    val sumSql = "SELECT $lblExpr FROM ${Sql.qualified(schema, table)} a0 WHERE a0.${Sql.ident(effectiveOriginCol)} = CAST(? AS $effectiveOriginType) LIMIT 1"
                    runCatching {
                        tracked(c.prepareStatement(sumSql)) { ps ->
                            ps.queryTimeout = 2
                            bind(ps, listOf(trimmedValue))
                            ps.executeQuery().use { rs ->
                                if (rs.next()) originSummary = rs.getString(1)?.trim()?.takeIf { it.isNotEmpty() }
                            }
                        }
                    }
                }

                val countsById = mutableMapOf<String, Long>()
                for (item in items) {
                    val pid = item.node.parentId
                    if (pid != null && (countsById[pid] ?: 0L) <= 0L) {
                        item.node = item.node.copy(count = 0L)
                        countsById[item.node.id] = 0L
                        continue
                    }

                    val targetAlias = "a${item.joins.size}"
                    val targetMeta = tableMeta[item.node.schema to item.node.table]
                    val pkCol = targetMeta?.pkCol
                    val pkType = targetMeta?.pkType
                    val pkExpr = pkCol?.let { "$targetAlias.${Sql.ident(it)}::text" } ?: "NULL::text"
                    val lblExpr = pickLabelExpr(targetMeta, targetAlias, item.node.column, item.node.column)
                    val joinSql = item.joins.mapIndexed { ji, step ->
                        val nextAlias = "a${ji + 1}"
                        val prevAlias = "a${step.fromAlias}"
                        "JOIN ${Sql.qualified(step.toSchema, step.toTable)} $nextAlias ON $nextAlias.${Sql.ident(step.toCol)} = $prevAlias.${Sql.ident(step.fromCol)}"
                    }.joinToString(" ")

                    val qSql = """
                        WITH matched AS MATERIALIZED (
                            SELECT DISTINCT ON ($targetAlias.tableoid, $targetAlias.ctid)
                                $targetAlias.${Sql.ident(item.node.column)}::text AS mval,
                                $pkExpr AS pkval,
                                $lblExpr AS lbl
                            FROM ${Sql.qualified(schema, table)} a0
                            $joinSql
                            WHERE a0.${Sql.ident(item.whereCol)} = CAST(? AS ${item.whereType})
                            LIMIT 5001
                        )
                        SELECT
                            (SELECT count(*)::bigint FROM matched),
                            COALESCE((SELECT jsonb_agg(v)::text FROM (SELECT DISTINCT mval AS v FROM matched WHERE mval IS NOT NULL ORDER BY v LIMIT 100) _d), '[]'),
                            pkval,
                            lbl
                        FROM matched
                        LIMIT 6
                    """.trimIndent()

                    var count: Long? = null
                    var filterOp = FilterOp.Eq
                    var filterValue: String? = null
                    val previews = mutableListOf<RelationPreviewRow>()
                    var ok = false

                    runCatching {
                        tracked(c.prepareStatement(qSql)) { ps ->
                            ps.queryTimeout = 2
                            bind(ps, listOf(trimmedValue))
                            ps.executeQuery().use { rs ->
                                ok = true
                                var parsedVals = false
                                while (rs.next()) {
                                    if (!parsedVals) {
                                        parsedVals = true
                                        count = rs.getLong(1)
                                        val valsJson = rs.getString(2) ?: "[]"
                                        val arr = runCatching { org.json.JSONArray(valsJson) }.getOrNull()
                                        if (arr != null && arr.length() == 1) {
                                            filterOp = FilterOp.Eq
                                            filterValue = arr.optString(0)
                                        } else if (arr != null && arr.length() > 1) {
                                            filterOp = FilterOp.In
                                            filterValue = valsJson
                                        }
                                    }
                                    val pkVal = rs.getString(3)
                                    val rawLbl = rs.getString(4)?.trim().orEmpty()
                                    val lbl = when {
                                        rawLbl.isNotEmpty() -> rawLbl
                                        pkVal != null -> "#$pkVal"
                                        else -> item.node.table
                                    }
                                    previews.add(RelationPreviewRow(lbl, pkCol, pkType, pkVal))
                                }
                                if (!parsedVals) count = 0L
                            }
                        }
                    }

                    if (ok) {
                        item.node = item.node.copy(
                            count = count,
                            filterOp = filterOp,
                            filterValue = filterValue,
                            previews = previews,
                        )
                        countsById[item.node.id] = count ?: 0L
                    } else {
                        item.node = item.node.copy(count = null)
                        countsById[item.node.id] = -1L
                    }
                }
            } finally {
                runCatching { c.createStatement().use { it.execute("RESET statement_timeout") } }
            }
        }

        RelationExploreResponse(
            originSchema = schema,
            originTable = table,
            originColumn = effectiveOriginCol,
            originValue = trimmedValue,
            originSummary = originSummary,
            nodes = items.map { it.node },
        )
    }

    /** Tablas y columnas de todos los esquemas de usuario (los de public sin prefijo, los demás como esquema.tabla). */
    suspend fun allCompletions(): Map<String, List<String>> = use { c ->
        list(c, """
            SELECT CASE WHEN n.nspname = 'public' THEN c.relname ELSE n.nspname || '.' || c.relname END, a.attname
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
            WHERE n.nspname !~ '^pg_' AND n.nspname <> 'information_schema'
              AND c.relkind IN ('r','v','m','p','f') AND NOT c.relispartition
            ORDER BY n.nspname <> 'public', n.nspname, c.relname, a.attnum
        """.trimIndent()) { it.getString(1) to it.getString(2) }
            .groupBy({ it.first }, { it.second })
    }

    /** Llaves foráneas de una sola columna de todos los esquemas de usuario. */
    suspend fun allForeignKeys(): List<SchemaFk> = use { c ->
        list(c, """
            SELECT CASE WHEN n.nspname = 'public' THEN c.relname ELSE n.nspname || '.' || c.relname END,
                   a.attname,
                   CASE WHEN rn.nspname = 'public' THEN rc.relname ELSE rn.nspname || '.' || rc.relname END,
                   ra.attname
            FROM pg_constraint k
            JOIN pg_class c ON c.oid = k.conrelid
            JOIN pg_namespace n ON n.oid = c.relnamespace
            JOIN pg_class rc ON rc.oid = k.confrelid
            JOIN pg_namespace rn ON rn.oid = rc.relnamespace
            JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = k.conkey[1]
            JOIN pg_attribute ra ON ra.attrelid = k.confrelid AND ra.attnum = k.confkey[1]
            WHERE k.contype = 'f' AND n.nspname !~ '^pg_' AND n.nspname <> 'information_schema'
              AND array_length(k.conkey, 1) = 1
        """.trimIndent()) { SchemaFk(it.getString(1), it.getString(2), it.getString(3), it.getString(4)) }
    }

    /** Tablas y columnas de un esquema, para el autocompletado del editor. */
    suspend fun completions(schema: String): Map<String, List<String>> = use { c ->
        list(c, """
            SELECT c.relname, a.attname FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped
            WHERE n.nspname = ? AND c.relkind IN ('r','v','m','p','f')
            ORDER BY c.relname, a.attnum
        """.trimIndent(), schema) { it.getString(1) to it.getString(2) }
            .groupBy({ it.first }, { it.second })
    }

    /** Llaves foráneas de una sola columna del esquema: tabla, columna → tabla referida, columna referida. */
    suspend fun foreignKeys(schema: String): List<SchemaFk> = use { c ->
        list(c, """
            SELECT c.relname, a.attname, rc.relname, ra.attname
            FROM pg_constraint k
            JOIN pg_class c ON c.oid = k.conrelid
            JOIN pg_namespace n ON n.oid = c.relnamespace
            JOIN pg_class rc ON rc.oid = k.confrelid
            JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = k.conkey[1]
            JOIN pg_attribute ra ON ra.attrelid = k.confrelid AND ra.attnum = k.confkey[1]
            WHERE k.contype = 'f' AND n.nspname = ? AND array_length(k.conkey, 1) = 1
        """.trimIndent(), schema) { SchemaFk(it.getString(1), it.getString(2), it.getString(3), it.getString(4)) }
    }

    /** Valores más frecuentes de una columna (para sugerirlos al filtrar). Si tarda, devuelve vacío. */
    suspend fun topValues(t: TableInfo, column: String, limit: Int = 12): List<Pair<String, Long>> = use { c ->
        runCatching {
            tracked(c.prepareStatement(
                "SELECT ${Sql.ident(column)}::text, count(*) FROM ${Sql.qualified(t.schema, t.name)} " +
                    "WHERE ${Sql.ident(column)} IS NOT NULL GROUP BY 1 ORDER BY 2 DESC, 1 LIMIT $limit",
            )) { ps ->
                ps.queryTimeout = 3
                ps.executeQuery().use { rs -> buildList { while (rs.next()) add((rs.getString(1) ?: "") to rs.getLong(2)) } }
            }
        }.getOrDefault(emptyList())
    }

    /** Cuenta exacta con límite de tiempo; null si tarda demasiado. */
    suspend fun countOrNull(sql: String, params: List<String?>): Long? = use { c ->
        runCatching {
            tracked(c.prepareStatement(sql)) { ps ->
                ps.queryTimeout = 3
                bind(ps, params)
                ps.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else null }
            }
        }.getOrNull()
    }

    /**
     * Detecta valores repetidos típicos (estados, categorías, enums, CHECK) para sugerir desplegable editable.
     * Solo lee hasta 1,200 filas para mantenerse rápido incluso en tablas grandes.
     */
    suspend fun columnSuggestions(schema: String, table: String): Map<String, List<String>> = use { c ->
        val result = linkedMapOf<String, List<String>>()
        val reg = "(quote_ident(?) || '.' || quote_ident(?))::regclass"

        // 1) Tipos ENUM nativos
        list(c, """
            SELECT a.attname, e.enumlabel
            FROM pg_attribute a
            JOIN pg_type t ON t.oid = a.atttypid
            JOIN pg_enum e ON e.enumtypid = t.oid
            WHERE a.attrelid = $reg AND a.attnum > 0 AND NOT a.attisdropped AND t.typtype = 'e'
            ORDER BY a.attname, e.enumsortorder
        """.trimIndent(), schema, table) { it.getString(1) to it.getString(2) }
            .groupBy({ it.first }, { it.second })
            .forEach { (k, v) -> if (v.isNotEmpty()) result[k] = v }

        // 2) CHECK constraints simples con listas literales
        val checks = runCatching {
            list(c, """
                SELECT a.attname, pg_get_constraintdef(c.oid)
                FROM pg_constraint c
                JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1]
                WHERE c.conrelid = $reg AND c.contype = 'c' AND cardinality(c.conkey) = 1
            """.trimIndent(), schema, table) { it.getString(1) to it.getString(2) }
        }.getOrDefault(emptyList())
        val quoteRx = Regex("'([^']*)'")
        for ((col, def) in checks) {
            if (col in result) continue
            if (def.contains("ARRAY[") || def.uppercase().contains(" IN (")) {
                val vals = quoteRx.findAll(def).map { it.groupValues[1].trim() }
                    .filter { it.isNotEmpty() && it.length <= 48 }
                    .distinct()
                    .toList()
                if (vals.isNotEmpty() && vals.size <= 15) result[col] = vals
            }
        }

        // 3) Columnas de texto no-PK / no-FK: muestreo de hasta 1200 filas en una sola consulta
        val candidates = runCatching {
            list(c, """
                SELECT a.attname
                FROM pg_attribute a
                JOIN pg_type t ON t.oid = a.atttypid
                WHERE a.attrelid = $reg
                  AND a.attnum > 0 AND NOT a.attisdropped
                  AND a.attgenerated = ''
                  AND t.typname IN ('varchar', 'text', 'bpchar', 'citext', 'name')
                  AND NOT EXISTS (SELECT 1 FROM pg_index i WHERE i.indrelid = a.attrelid AND i.indisprimary AND a.attnum = ANY(i.indkey))
                  AND NOT EXISTS (SELECT 1 FROM pg_constraint fk WHERE fk.conrelid = a.attrelid AND fk.contype = 'f' AND a.attnum = ANY(fk.conkey))
                ORDER BY CASE WHEN a.atttypmod > 0 THEN 0 ELSE 1 END, a.attnum
                LIMIT 16
            """.trimIndent(), schema, table) { it.getString(1) }.filter { it !in result }
        }.getOrDefault(emptyList())

        if (candidates.isNotEmpty()) {
            val colsSql = candidates.joinToString(", ") { "${Sql.ident(it)}::text" }
            val sampleSql = "SELECT $colsSql FROM ${Sql.qualified(schema, table)} LIMIT 1200"
            val nCols = candidates.size
            val freqs = Array(nCols) { linkedMapOf<String, Int>() }
            val disqualified = BooleanArray(nCols)
            runCatching { c.createStatement().use { it.execute("SET statement_timeout = '900'") } }
            try {
                runCatching {
                    tracked(c.prepareStatement(sampleSql)) { ps ->
                        ps.queryTimeout = 2
                        ps.executeQuery().use { rs ->
                            while (rs.next()) {
                                for (ci in 0 until nCols) {
                                    if (disqualified[ci]) continue
                                    val v = rs.getString(ci + 1)?.trim() ?: continue
                                    if (v.isEmpty()) continue
                                    if (v.length > 48 || '\n' in v || '\r' in v || v.startsWith("{") || v.startsWith("[")) {
                                        disqualified[ci] = true
                                        continue
                                    }
                                    val m = freqs[ci]
                                    if (v !in m && m.size >= 13) {
                                        disqualified[ci] = true
                                        continue
                                    }
                                    m[v] = (m[v] ?: 0) + 1
                                }
                            }
                        }
                    }
                }
            } finally {
                runCatching { c.createStatement().use { it.execute("RESET statement_timeout") } }
            }

            candidates.forEachIndexed { ci, colName ->
                if (disqualified[ci]) return@forEachIndexed
                val m = freqs[ci]
                val distinct = m.size
                if (distinct in 1..12) {
                    val total = m.values.sum()
                    val maxFreq = m.values.maxOrNull() ?: 0
                    if (maxFreq >= 2 && total >= distinct * 2) {
                        result[colName] = m.entries
                            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                            .map { it.key }
                    }
                }
            }
        }

        result
    }

    @Suppress("unused")
    private fun pg(c: Connection) = c.unwrap(PGConnection::class.java)
}
