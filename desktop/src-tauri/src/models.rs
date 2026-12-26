use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConnectionProfile {
    pub id: String,
    pub name: String,
    pub host: String,
    pub port: u16,
    pub database: String,
    pub user: String,
    pub password: String,
    pub ssl: bool,
    #[serde(default)]
    pub ssl_mode: String,
    #[serde(default)]
    pub ssl_root_cert: String,
    pub last_used: i64,
    pub group: String,
}

impl ConnectionProfile {
    pub fn effective_ssl_mode(&self) -> &str {
        match self.ssl_mode.trim().to_ascii_lowercase().as_str() {
            "verify-full" | "verify_full" => "verify-full",
            "require" => "require",
            "disable" => "disable",
            _ => {
                if self.ssl {
                    "require"
                } else {
                    "disable"
                }
            }
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PartitionInfo {
    pub schema: String,
    pub name: String,
    pub est_rows: i64,
    pub size_bytes: i64,
    pub bound: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TableInfo {
    pub schema: String,
    pub name: String,
    pub kind: String,
    pub est_rows: i64,
    pub size_bytes: i64,
    pub comment: Option<String>,
    #[serde(default)]
    pub partitions: Vec<PartitionInfo>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RefIn {
    pub constraint: String,
    pub schema: String,
    pub table: String,
    pub column: String,
    pub r#type: String,
    pub ref_column: String,
    pub count: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RelationPreviewRow {
    pub label: String,
    pub pk_column: Option<String>,
    pub pk_type: Option<String>,
    pub pk_value: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RelationNode {
    pub id: String,
    pub parent_id: Option<String>,
    pub depth: u8,
    pub direction: String,
    pub schema: String,
    pub table: String,
    pub column: String,
    pub column_type: String,
    pub via_schema: Option<String>,
    pub via_table: Option<String>,
    pub via_column: Option<String>,
    pub from_column: String,
    pub constraint: String,
    pub path_label: String,
    pub est_rows: i64,
    pub count: Option<i64>,
    pub filter_op: String,
    pub filter_value: Option<String>,
    pub previews: Vec<RelationPreviewRow>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RelationExploreResponse {
    pub origin_schema: String,
    pub origin_table: String,
    pub origin_column: Option<String>,
    pub origin_value: Option<String>,
    pub origin_summary: Option<String>,
    pub nodes: Vec<RelationNode>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FkRef {
    pub constraint: String,
    pub schema: String,
    pub table: String,
    pub column: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ColumnInfo {
    pub name: String,
    pub r#type: String,
    pub base_type: String,
    pub not_null: bool,
    pub default: Option<String>,
    pub position: i32,
    pub identity: bool,
    pub generated: bool,
    pub comment: Option<String>,
    pub is_pk: bool,
    pub fk: Option<FkRef>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IndexInfo {
    pub name: String,
    pub definition: String,
    pub unique: bool,
    pub primary: bool,
    pub size_bytes: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConstraintInfo {
    pub name: String,
    pub r#type: String,
    pub type_label: String,
    pub definition: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TableDetail {
    pub table: TableInfo,
    pub columns: Vec<ColumnInfo>,
    pub indexes: Vec<IndexInfo>,
    pub constraints: Vec<ConstraintInfo>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ResultColumn {
    pub name: String,
    pub r#type: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct QueryResult {
    pub columns: Vec<ResultColumn>,
    pub rows: Vec<Vec<Option<String>>>,
    pub truncated: bool,
    pub update_count: i64,
    pub statements: usize,
    pub millis: u64,
    pub notices: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BrowseResponse {
    pub result: QueryResult,
    pub total_count: Option<i64>,
    pub preview_sql: String,
    pub has_ctid: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ExplainedError {
    pub title: String,
    pub explanation: String,
    pub fix: Option<String>,
    pub code: Option<String>,
    pub position: Option<usize>,
    pub facts: Vec<(String, String)>,
    pub suggestion: Option<String>,
    pub original: String,
    pub connection_lost: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RowFilter {
    pub column: String,
    pub r#type: String,
    pub op: String,
    pub value: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RowSort {
    pub column: String,
    pub asc: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RowCellChange {
    pub column: String,
    pub r#type: String,
    pub value: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RowKey {
    pub cols: Vec<RowCellChange>,
    pub ctid: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BatchRowUpdate {
    pub key: RowKey,
    pub changes: Vec<RowCellChange>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FkOption {
    pub value: String,
    pub label: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HistoryItem {
    pub id: String,
    pub sql: String,
    pub database: String,
    pub millis: u64,
    pub timestamp: i64,
    pub ok: bool,
    pub rows: Option<usize>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SavedQuery {
    pub id: String,
    pub name: String,
    pub sql: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConnectResponse {
    pub session_id: String,
    pub server_version: String,
    pub current_db: String,
    pub databases: Vec<String>,
    pub schemas: Vec<String>,
    pub tables: Vec<TableInfo>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SchemaFk {
    pub table: String,
    pub column: String,
    pub ref_table: String,
    pub ref_column: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompletionsResponse {
    pub tables: std::collections::BTreeMap<String, Vec<String>>,
    pub foreign_keys: Vec<SchemaFk>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SavedSqlTab {
    pub id: String,
    pub title: String,
    pub sql: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SavedSqlTabs {
    pub active: usize,
    pub tabs: Vec<SavedSqlTab>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SavedTableTab {
    pub id: String,
    pub title: String,
    pub table: TableInfo,
    #[serde(default)]
    pub filters: Vec<RowFilter>,
    pub sort: Option<RowSort>,
    #[serde(default)]
    pub page: usize,
    #[serde(default)]
    pub subtab: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SavedTableTabs {
    pub active: usize,
    pub tabs: Vec<SavedTableTab>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ConnectionsLayout {
    #[serde(default)]
    pub group_order: Vec<String>,
    #[serde(default)]
    pub collapsed_groups: Vec<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SavedOpenSessionItem {
    pub profile_id: String,
    pub database: String,
    #[serde(default)]
    pub is_active: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SavedWorkspace {
    #[serde(default)]
    pub sessions: Vec<SavedOpenSessionItem>,
    pub active_section: Option<String>,
    pub active_tab_index: Option<usize>,
}
