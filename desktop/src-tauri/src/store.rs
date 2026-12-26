use directories::ProjectDirs;
use std::collections::HashMap;
use std::fs;
use std::path::PathBuf;

use crate::models::{
    ConnectionProfile, ConnectionsLayout, HistoryItem, SavedQuery, SavedSqlTabs, SavedTableTabs,
    SavedWorkspace,
};

const SERVICE_NAME: &str = "com.pgslate.desktop";

fn data_dir() -> Result<PathBuf, String> {
    let dir = ProjectDirs::from("com", "pgslate", "PgSlate")
        .map(|p| p.config_dir().to_path_buf())
        .unwrap_or_else(|| PathBuf::from("."));
    fs::create_dir_all(&dir).map_err(|e| format!("Failed to create data directory: {e}"))?;
    Ok(dir)
}

#[cfg(windows)]
fn save_secret(id: &str, password: &str) {
    if let Ok(entry) = keyring::Entry::new(SERVICE_NAME, id) {
        if password.is_empty() {
            let _ = entry.delete_credential();
        } else {
            let _ = entry.set_password(password);
        }
    }
}

#[cfg(windows)]
fn load_secret(id: &str) -> Option<String> {
    keyring::Entry::new(SERVICE_NAME, id)
        .ok()
        .and_then(|e| e.get_password().ok())
}

#[cfg(windows)]
fn delete_secret(id: &str) {
    if let Ok(entry) = keyring::Entry::new(SERVICE_NAME, id) {
        let _ = entry.delete_credential();
    }
}

#[cfg(not(windows))]
fn save_secret(_id: &str, _password: &str) {}

#[cfg(not(windows))]
fn load_secret(_id: &str) -> Option<String> {
    None
}

#[cfg(not(windows))]
fn delete_secret(_id: &str) {}

pub fn load_connections() -> Result<Vec<ConnectionProfile>, String> {
    let path = data_dir()?.join("connections.json");
    if !path.exists() {
        return Ok(Vec::new());
    }
    let raw = fs::read_to_string(&path).map_err(|e| format!("Error leyendo conexiones: {e}"))?;
    let mut list: Vec<ConnectionProfile> = serde_json::from_str(&raw).unwrap_or_default();
    for item in &mut list {
        if item.password.is_empty() {
            if let Some(secret) = load_secret(&item.id) {
                item.password = secret;
            }
        }
    }
    Ok(list)
}

pub fn save_connection(profile: ConnectionProfile) -> Result<Vec<ConnectionProfile>, String> {
    let mut list = load_connections()?;
    if let Some(existing) = list.iter_mut().find(|p| p.id == profile.id) {
        *existing = profile.clone();
    } else {
        list.insert(0, profile.clone());
    }
    save_secret(&profile.id, &profile.password);
    write_connections(&list)?;
    Ok(list)
}

pub fn save_connections_batch(profiles: Vec<ConnectionProfile>) -> Result<Vec<ConnectionProfile>, String> {
    let mut list = load_connections()?;
    for profile in profiles {
        if let Some(existing) = list.iter_mut().find(|p| p.id == profile.id) {
            *existing = profile.clone();
        } else {
            list.insert(0, profile.clone());
        }
        save_secret(&profile.id, &profile.password);
    }
    write_connections(&list)?;
    Ok(list)
}

pub fn reorder_connections(ids: Vec<String>) -> Result<Vec<ConnectionProfile>, String> {
    let mut list = load_connections()?;
    let mut ordered = Vec::with_capacity(list.len());
    for id in ids {
        if let Some(pos) = list.iter().position(|p| p.id == id) {
            ordered.push(list.remove(pos));
        }
    }
    ordered.extend(list);
    write_connections(&ordered)?;
    Ok(ordered)
}

pub fn load_connections_layout() -> Result<ConnectionsLayout, String> {
    let path = data_dir()?.join("connections_layout.json");
    if !path.exists() {
        return Ok(ConnectionsLayout::default());
    }
    let raw = fs::read_to_string(&path).map_err(|e| format!("Error leyendo diseño de grupos: {e}"))?;
    Ok(serde_json::from_str(&raw).unwrap_or_default())
}

pub fn save_connections_layout(layout: &ConnectionsLayout) -> Result<(), String> {
    let path = data_dir()?.join("connections_layout.json");
    let json = serde_json::to_string_pretty(layout).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())
}

pub fn delete_connection(id: &str) -> Result<Vec<ConnectionProfile>, String> {
    let mut list = load_connections()?;
    list.retain(|p| p.id != id);
    delete_secret(id);
    write_connections(&list)?;
    Ok(list)
}

fn write_connections(list: &[ConnectionProfile]) -> Result<(), String> {
    let path = data_dir()?.join("connections.json");
    let to_disk: Vec<ConnectionProfile> = list
        .iter()
        .map(|p| {
            let mut copy = p.clone();
            #[cfg(windows)]
            {
                // On Windows, passwords are stored in Windows Credential Manager.
                copy.password = String::new();
            }
            copy
        })
        .collect();
    let json = serde_json::to_string_pretty(&to_disk)
        .map_err(|e| format!("Error serializando conexiones: {e}"))?;
    fs::write(&path, json).map_err(|e| format!("Error guardando conexiones: {e}"))
}

pub fn load_history() -> Result<Vec<HistoryItem>, String> {
    let path = data_dir()?.join("history.json");
    if !path.exists() {
        return Ok(Vec::new());
    }
    let raw = fs::read_to_string(&path).map_err(|e| format!("Error leyendo historial: {e}"))?;
    Ok(serde_json::from_str(&raw).unwrap_or_default())
}

pub fn append_history(item: HistoryItem) -> Result<(), String> {
    let mut list = load_history().unwrap_or_default();
    list.insert(0, item);
    if list.len() > 200 {
        list.truncate(200);
    }
    let path = data_dir()?.join("history.json");
    let json = serde_json::to_string_pretty(&list).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())
}

pub fn clear_history() -> Result<(), String> {
    let path = data_dir()?.join("history.json");
    if path.exists() {
        fs::remove_file(path).map_err(|e| e.to_string())?;
    }
    Ok(())
}

pub fn load_saved_queries() -> Result<Vec<SavedQuery>, String> {
    let path = data_dir()?.join("saved_queries.json");
    if !path.exists() {
        return Ok(Vec::new());
    }
    let raw = fs::read_to_string(&path).map_err(|e| format!("Error leyendo consultas: {e}"))?;
    Ok(serde_json::from_str(&raw).unwrap_or_default())
}

pub fn save_query(query: SavedQuery) -> Result<Vec<SavedQuery>, String> {
    let mut list = load_saved_queries()?;
    if let Some(existing) = list.iter_mut().find(|q| q.id == query.id) {
        *existing = query;
    } else {
        list.insert(0, query);
    }
    let path = data_dir()?.join("saved_queries.json");
    let json = serde_json::to_string_pretty(&list).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())?;
    Ok(list)
}

pub fn delete_saved_query(id: &str) -> Result<Vec<SavedQuery>, String> {
    let mut list = load_saved_queries()?;
    list.retain(|q| q.id != id);
    let path = data_dir()?.join("saved_queries.json");
    let json = serde_json::to_string_pretty(&list).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())?;
    Ok(list)
}

pub fn load_sql_tabs() -> Result<HashMap<String, SavedSqlTabs>, String> {
    let path = data_dir()?.join("sql_tabs.json");
    if !path.exists() {
        return Ok(HashMap::new());
    }
    let raw = fs::read_to_string(&path).map_err(|e| format!("Error leyendo pestañas SQL: {e}"))?;
    Ok(serde_json::from_str(&raw).unwrap_or_default())
}

pub fn save_sql_tabs(all: &HashMap<String, SavedSqlTabs>) -> Result<(), String> {
    let path = data_dir()?.join("sql_tabs.json");
    let json = serde_json::to_string_pretty(all).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())
}

pub fn load_table_tabs() -> Result<HashMap<String, SavedTableTabs>, String> {
    let path = data_dir()?.join("table_tabs.json");
    if !path.exists() {
        return Ok(HashMap::new());
    }
    let raw = fs::read_to_string(&path).map_err(|e| format!("Error leyendo pestañas de tablas: {e}"))?;
    Ok(serde_json::from_str(&raw).unwrap_or_default())
}

pub fn save_table_tabs(all: &HashMap<String, SavedTableTabs>) -> Result<(), String> {
    let path = data_dir()?.join("table_tabs.json");
    let json = serde_json::to_string_pretty(all).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())
}

pub fn load_workspace() -> Result<SavedWorkspace, String> {
    let path = data_dir()?.join("workspace_state.json");
    if !path.exists() {
        return Ok(SavedWorkspace::default());
    }
    let raw = fs::read_to_string(&path).map_err(|e| format!("Error leyendo estado de sesiones: {e}"))?;
    Ok(serde_json::from_str(&raw).unwrap_or_default())
}

pub fn save_workspace(ws: &SavedWorkspace) -> Result<(), String> {
    let path = data_dir()?.join("workspace_state.json");
    let json = serde_json::to_string_pretty(ws).map_err(|e| e.to_string())?;
    fs::write(path, json).map_err(|e| e.to_string())
}

pub fn export_csv(path: &str, columns: &[String], rows: &[Vec<Option<String>>]) -> Result<(), String> {
    let mut out = String::from("\u{FEFF}"); // UTF-8 BOM para Excel en Windows
    out.push_str(&csv_line(columns.iter().map(|s| s.as_str())));
    for row in rows {
        out.push_str(&csv_line(row.iter().map(|c| c.as_deref().unwrap_or(""))));
    }
    fs::write(path, out).map_err(|e| format!("No se pudo guardar el archivo CSV: {e}"))
}

pub fn write_text_file(path: &str, content: &str) -> Result<(), String> {
    fs::write(path, content).map_err(|e| format!("No se pudo guardar el archivo: {e}"))
}

pub fn read_text_file(path: &str) -> Result<String, String> {
    let meta = fs::metadata(path).map_err(|e| format!("No se pudo abrir el archivo: {e}"))?;
    if meta.len() > 5 * 1024 * 1024 {
        return Err("El archivo es demasiado grande (máximo 5 MB).".to_string());
    }
    fs::read_to_string(path).map_err(|e| format!("No se pudo leer el archivo: {e}"))
}

fn csv_line<'a>(fields: impl Iterator<Item = &'a str>) -> String {
    let parts: Vec<String> = fields
        .map(|f| {
            if f.contains(',') || f.contains('"') || f.contains('\n') || f.contains('\r') {
                format!("\"{}\"", f.replace('"', "\"\""))
            } else {
                f.to_string()
            }
        })
        .collect();
    format!("{}\r\n", parts.join(","))
}
