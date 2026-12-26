package com.pgslate.android.db

enum class RelKind(val code: Char, val label: String) {
    Table('r', "Tabla"), Partitioned('p', "Tabla particionada"), View('v', "Vista"),
    MatView('m', "Vista materializada"), Foreign('f', "Tabla externa");

    val editable get() = this == Table || this == Partitioned

    companion object { fun of(c: Char) = entries.firstOrNull { it.code == c } ?: Table }
}

data class PartitionInfo(
    val schema: String,
    val name: String,
    val estRows: Long,
    val sizeBytes: Long,
    val bound: String?,
)

data class TableInfo(
    val schema: String,
    val name: String,
    val kind: RelKind,
    val estRows: Long,
    val sizeBytes: Long,
    val comment: String?,
    val partitions: List<PartitionInfo> = emptyList(),
)

data class FkRef(val constraint: String, val schema: String, val table: String, val column: String)

/** Otra tabla que apunta a esta: [column] de schema.table referencia a nuestra [refColumn]. */
data class RefIn(
    val constraint: String, val schema: String, val table: String, val column: String,
    val type: String, val refColumn: String, val count: Long? = null,
)

data class RelationPreviewRow(
    val label: String,
    val pkColumn: String? = null,
    val pkType: String? = null,
    val pkValue: String? = null,
)

data class RelationNode(
    val id: String,
    val parentId: String? = null,
    val depth: Int,
    val direction: String, // "incoming" | "outgoing_via" | "outgoing"
    val schema: String,
    val table: String,
    val column: String,
    val columnType: String,
    val viaSchema: String? = null,
    val viaTable: String? = null,
    val viaColumn: String? = null,
    val fromColumn: String,
    val constraint: String,
    val pathLabel: String,
    val estRows: Long = 0,
    val count: Long? = null,
    val filterOp: FilterOp = FilterOp.Eq,
    val filterValue: String? = null,
    val previews: List<RelationPreviewRow> = emptyList(),
)

data class RelationExploreResponse(
    val originSchema: String,
    val originTable: String,
    val originColumn: String? = null,
    val originValue: String? = null,
    val originSummary: String? = null,
    val nodes: List<RelationNode> = emptyList(),
)

data class ColumnInfo(
    val name: String,
    val type: String,
    val baseType: String,
    val notNull: Boolean,
    val default: String?,
    val position: Int,
    val identity: Boolean,
    val generated: Boolean,
    val comment: String?,
    val isPk: Boolean,
    val fk: FkRef?,
)

data class IndexInfo(val name: String, val definition: String, val unique: Boolean, val primary: Boolean, val sizeBytes: Long)

data class ConstraintInfo(val name: String, val type: Char, val definition: String) {
    val typeLabel get() = when (type) {
        'p' -> "Llave primaria"; 'f' -> "Llave foránea"; 'u' -> "Única"; 'c' -> "Validación"
        'x' -> "Exclusión"; else -> "Restricción"
    }
}

data class TableDetail(
    val table: TableInfo,
    val columns: List<ColumnInfo>,
    val indexes: List<IndexInfo>,
    val constraints: List<ConstraintInfo>,
) {
    val pkColumns get() = columns.filter { it.isPk }
}

data class ResultColumn(val name: String, val type: String)

data class QueryResult(
    val columns: List<ResultColumn>,
    val rows: List<Array<String?>>,
    val truncated: Boolean,
    val updateCount: Int,
    val statements: Int,
    val millis: Long,
    val notices: List<String> = emptyList(),
) {
    val hasRows get() = columns.isNotEmpty()
}

/** Una llave foránea simple, para armar JOIN … ON en el editor. */
data class SchemaFk(val table: String, val column: String, val refTable: String, val refColumn: String)
