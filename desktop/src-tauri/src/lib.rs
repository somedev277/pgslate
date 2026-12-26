mod errors;
mod models;
mod pg;
mod sql;
mod store;

use chrono::Utc;
use tauri::State;
use uuid::Uuid;

use crate::errors::explain_message;
use crate::models::{
    BatchRowUpdate, BrowseResponse, CompletionsResponse, ConnectResponse, ConnectionProfile,
    ConnectionsLayout, ExplainedError, FkOption, HistoryItem, QueryResult, RefIn,
    RelationExploreResponse, RowCellChange, RowFilter, RowKey, RowSort, SavedQuery, SavedSqlTabs,
    SavedTableTabs, SavedWorkspace, TableDetail, TableInfo,
};
use crate::pg::PgManager;

#[tauri::command]
fn set_language(lang: String) {
    crate::errors::set_language(&lang);
}

#[tauri::command]
fn app_info() -> serde_json::Value {
    serde_json::json!({
        "name": "PgSlate",
        "version": env!("CARGO_PKG_VERSION"),
        "os": std::env::consts::OS,
        "arch": std::env::consts::ARCH,
    })
}

#[tauri::command]
fn load_connections() -> Result<Vec<ConnectionProfile>, ExplainedError> {
    store::load_connections().map_err(|m| explain_message("Error al cargar conexiones", &m))
}

#[tauri::command]
fn save_connection(profile: ConnectionProfile) -> Result<Vec<ConnectionProfile>, ExplainedError> {
    store::save_connection(profile).map_err(|m| explain_message("Error al guardar conexión", &m))
}

#[tauri::command]
fn save_connections_batch(profiles: Vec<ConnectionProfile>) -> Result<Vec<ConnectionProfile>, ExplainedError> {
    store::save_connections_batch(profiles).map_err(|m| explain_message("Error al importar conexiones", &m))
}

#[tauri::command]
fn reorder_connections(ids: Vec<String>) -> Result<Vec<ConnectionProfile>, ExplainedError> {
    store::reorder_connections(ids).map_err(|m| explain_message("Error al ordenar conexiones", &m))
}

#[tauri::command]
fn load_connections_layout() -> Result<ConnectionsLayout, ExplainedError> {
    store::load_connections_layout().map_err(|m| explain_message("Error al cargar grupos", &m))
}

#[tauri::command]
fn save_connections_layout(layout: ConnectionsLayout) -> Result<(), ExplainedError> {
    store::save_connections_layout(&layout).map_err(|m| explain_message("Error al guardar grupos", &m))
}

#[tauri::command]
fn delete_connection(id: String) -> Result<Vec<ConnectionProfile>, ExplainedError> {
    store::delete_connection(&id).map_err(|m| explain_message("Error al borrar conexión", &m))
}

#[tauri::command]
async fn test_connection(
    pg: State<'_, PgManager>,
    profile: ConnectionProfile,
) -> Result<String, ExplainedError> {
    pg.test_connection(&profile).await
}

#[tauri::command]
async fn connect_profile(
    pg: State<'_, PgManager>,
    mut profile: ConnectionProfile,
    db_override: Option<String>,
    session_id: Option<String>,
) -> Result<ConnectResponse, ExplainedError> {
    profile.last_used = Utc::now().timestamp_millis();
    let _ = store::save_connection(profile.clone());
    pg.connect(profile, db_override, session_id).await
}

#[tauri::command]
async fn switch_database(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    database: String,
) -> Result<ConnectResponse, ExplainedError> {
    pg.switch_database(session_id, database).await
}

#[tauri::command]
async fn set_active_session(
    pg: State<'_, PgManager>,
    session_id: String,
) -> Result<(), ExplainedError> {
    pg.set_active_session(session_id).await
}

#[tauri::command]
async fn disconnect(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
) -> Result<(), ExplainedError> {
    pg.disconnect(session_id).await;
    Ok(())
}

#[tauri::command]
async fn cancel_query(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
) -> Result<(), ExplainedError> {
    pg.cancel_query(session_id).await
}

#[tauri::command]
async fn refresh_catalog(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
) -> Result<ConnectResponse, ExplainedError> {
    pg.refresh_catalog(session_id).await
}

#[tauri::command]
async fn table_detail(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    table: TableInfo,
) -> Result<TableDetail, ExplainedError> {
    pg.table_detail(session_id, table).await
}

#[tauri::command]
async fn browse_rows(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
    columns: Vec<(String, String)>,
    filters: Vec<RowFilter>,
    sort: Option<RowSort>,
    limit: i64,
    offset: i64,
    include_ctid: bool,
) -> Result<BrowseResponse, ExplainedError> {
    pg.browse_rows(
        session_id,
        schema,
        table,
        columns,
        filters,
        sort,
        limit,
        offset,
        include_ctid,
    )
    .await
}

#[tauri::command]
async fn execute_sql(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    sql: String,
) -> Result<QueryResult, ExplainedError> {
    let trimmed = sql.trim().to_string();
    match pg.execute_sql(session_id, trimmed.clone()).await {
        Ok((res, db)) => {
            let _ = store::append_history(HistoryItem {
                id: Uuid::new_v4().to_string(),
                sql: trimmed,
                database: db,
                millis: res.millis,
                timestamp: Utc::now().timestamp_millis(),
                ok: true,
                rows: if res.columns.is_empty() {
                    None
                } else {
                    Some(res.rows.len())
                },
            });
            Ok(res)
        }
        Err(err) => {
            let _ = store::append_history(HistoryItem {
                id: Uuid::new_v4().to_string(),
                sql: trimmed,
                database: String::new(),
                millis: 0,
                timestamp: Utc::now().timestamp_millis(),
                ok: false,
                rows: None,
            });
            Err(err)
        }
    }
}

#[tauri::command]
async fn run_transaction(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    statements: Vec<String>,
) -> Result<u64, ExplainedError> {
    pg.run_transaction(session_id, statements).await
}

#[tauri::command]
async fn update_row(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
    changes: Vec<RowCellChange>,
    key: RowKey,
) -> Result<u64, ExplainedError> {
    pg.update_row(session_id, schema, table, changes, key).await
}

#[tauri::command]
async fn update_rows_batch(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
    updates: Vec<BatchRowUpdate>,
) -> Result<u64, ExplainedError> {
    pg.update_rows_batch(session_id, schema, table, updates).await
}

#[tauri::command]
async fn fk_options(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
    column: String,
    search: Option<String>,
) -> Result<Vec<FkOption>, ExplainedError> {
    pg.fk_options(session_id, schema, table, column, search).await
}

#[tauri::command]
async fn insert_row(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
    values: Vec<RowCellChange>,
) -> Result<u64, ExplainedError> {
    pg.insert_row(session_id, schema, table, values).await
}

#[tauri::command]
async fn delete_row(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
    key: RowKey,
) -> Result<u64, ExplainedError> {
    pg.delete_row(session_id, schema, table, key).await
}

#[tauri::command]
async fn referenced_by(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
    ref_column: Option<String>,
    ref_value: Option<String>,
) -> Result<Vec<RefIn>, ExplainedError> {
    pg.referenced_by(session_id, schema, table, ref_column, ref_value).await
}

#[tauri::command]
async fn explore_relations(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
    ref_column: Option<String>,
    ref_value: Option<String>,
    max_depth: Option<u8>,
) -> Result<RelationExploreResponse, ExplainedError> {
    pg.explore_relations(session_id, schema, table, ref_column, ref_value, max_depth)
        .await
}

#[tauri::command]
async fn completions(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
) -> Result<CompletionsResponse, ExplainedError> {
    pg.completions(session_id).await
}

#[tauri::command]
async fn column_suggestions(
    pg: State<'_, PgManager>,
    session_id: Option<String>,
    schema: String,
    table: String,
) -> Result<std::collections::HashMap<String, Vec<String>>, ExplainedError> {
    pg.column_suggestions(session_id, schema, table).await
}

#[tauri::command]
fn load_history() -> Result<Vec<HistoryItem>, ExplainedError> {
    store::load_history().map_err(|m| explain_message("Error al cargar historial", &m))
}

#[tauri::command]
fn clear_history() -> Result<(), ExplainedError> {
    store::clear_history().map_err(|m| explain_message("Error al limpiar historial", &m))
}

#[tauri::command]
fn load_saved_queries() -> Result<Vec<SavedQuery>, ExplainedError> {
    store::load_saved_queries().map_err(|m| explain_message("Error al cargar consultas", &m))
}

#[tauri::command]
fn save_query(query: SavedQuery) -> Result<Vec<SavedQuery>, ExplainedError> {
    store::save_query(query).map_err(|m| explain_message("Error al guardar consulta", &m))
}

#[tauri::command]
fn delete_saved_query(id: String) -> Result<Vec<SavedQuery>, ExplainedError> {
    store::delete_saved_query(&id).map_err(|m| explain_message("Error al borrar consulta", &m))
}

#[tauri::command]
fn load_sql_tabs() -> Result<std::collections::HashMap<String, SavedSqlTabs>, ExplainedError> {
    store::load_sql_tabs().map_err(|m| explain_message("Error al cargar pestañas SQL", &m))
}

#[tauri::command]
fn save_sql_tabs(all: std::collections::HashMap<String, SavedSqlTabs>) -> Result<(), ExplainedError> {
    store::save_sql_tabs(&all).map_err(|m| explain_message("Error al guardar pestañas SQL", &m))
}

#[tauri::command]
fn load_table_tabs() -> Result<std::collections::HashMap<String, SavedTableTabs>, ExplainedError> {
    store::load_table_tabs().map_err(|m| explain_message("Error al cargar pestañas de tablas", &m))
}

#[tauri::command]
fn save_table_tabs(all: std::collections::HashMap<String, SavedTableTabs>) -> Result<(), ExplainedError> {
    store::save_table_tabs(&all).map_err(|m| explain_message("Error al guardar pestañas de tablas", &m))
}

#[tauri::command]
fn load_workspace() -> Result<SavedWorkspace, ExplainedError> {
    store::load_workspace().map_err(|m| explain_message("Error al cargar sesiones previas", &m))
}

#[tauri::command]
fn save_workspace(workspace: SavedWorkspace) -> Result<(), ExplainedError> {
    store::save_workspace(&workspace).map_err(|m| explain_message("Error al guardar sesiones abiertas", &m))
}

#[tauri::command]
fn export_csv(
    path: String,
    columns: Vec<String>,
    rows: Vec<Vec<Option<String>>>,
) -> Result<(), ExplainedError> {
    store::export_csv(&path, &columns, &rows)
        .map_err(|m| explain_message("Error al exportar CSV", &m))
}

#[tauri::command]
fn write_text_file(path: String, content: String) -> Result<(), ExplainedError> {
    store::write_text_file(&path, &content)
        .map_err(|m| explain_message("Error al guardar archivo", &m))
}

#[tauri::command]
fn read_text_file(path: String) -> Result<String, ExplainedError> {
    store::read_text_file(&path)
        .map_err(|m| explain_message("Error al leer archivo", &m))
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .manage(PgManager::new())
        .invoke_handler(tauri::generate_handler![
            app_info,
            set_language,
            load_connections,
            save_connection,
            save_connections_batch,
            reorder_connections,
            load_connections_layout,
            save_connections_layout,
            delete_connection,
            test_connection,
            connect_profile,
            switch_database,
            set_active_session,
            disconnect,
            cancel_query,
            refresh_catalog,
            table_detail,
            browse_rows,
            execute_sql,
            run_transaction,
            update_row,
            update_rows_batch,
            fk_options,
            insert_row,
            delete_row,
            referenced_by,
            explore_relations,
            completions,
            column_suggestions,
            load_history,
            clear_history,
            load_saved_queries,
            save_query,
            delete_saved_query,
            load_sql_tabs,
            save_sql_tabs,
            load_table_tabs,
            save_table_tabs,
            load_workspace,
            save_workspace,
            export_csv,
            write_text_file,
            read_text_file,
        ])
        .run(tauri::generate_context!())
        .expect("failed to start PgSlate");
}
