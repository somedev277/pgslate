use std::collections::{BTreeMap, HashMap, HashSet, VecDeque};
use std::sync::Arc;
use std::time::{Duration, Instant};

use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::{DigitallySignedStruct, SignatureScheme};
use tokio::sync::Mutex;
use tokio_postgres::types::ToSql;
use tokio_postgres::{CancelToken, Client, Config, NoTls, SimpleQueryMessage};
use tokio_postgres_rustls::MakeRustlsConnect;
use uuid::Uuid;

use crate::errors::{explain_message, explain_pg_error};
use crate::models::{
    BatchRowUpdate, BrowseResponse, ColumnInfo, CompletionsResponse, ConnectResponse,
    ConnectionProfile, ConstraintInfo, ExplainedError, FkOption, FkRef, IndexInfo,
    PartitionInfo, QueryResult, RefIn, RelationExploreResponse, RelationNode, RelationPreviewRow,
    ResultColumn, RowCellChange, RowFilter, RowKey, RowSort, SchemaFk, TableDetail, TableInfo,
};
use crate::sql;

const MAX_ROWS: usize = 2000;

#[derive(Debug)]
struct AcceptAnyCert;

impl ServerCertVerifier for AcceptAnyCert {
    fn verify_server_cert(
        &self,
        _end_entity: &CertificateDer<'_>,
        _intermediates: &[CertificateDer<'_>],
        _server_name: &ServerName<'_>,
        _ocsp_response: &[u8],
        _now: UnixTime,
    ) -> Result<ServerCertVerified, rustls::Error> {
        Ok(ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        _message: &[u8],
        _cert: &CertificateDer<'_>,
        _dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, rustls::Error> {
        Ok(HandshakeSignatureValid::assertion())
    }

    fn verify_tls13_signature(
        &self,
        _message: &[u8],
        _cert: &CertificateDer<'_>,
        _dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, rustls::Error> {
        Ok(HandshakeSignatureValid::assertion())
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        vec![
            SignatureScheme::RSA_PKCS1_SHA256,
            SignatureScheme::RSA_PKCS1_SHA384,
            SignatureScheme::RSA_PKCS1_SHA512,
            SignatureScheme::ECDSA_NISTP256_SHA256,
            SignatureScheme::ECDSA_NISTP384_SHA384,
            SignatureScheme::ECDSA_NISTP521_SHA512,
            SignatureScheme::RSA_PSS_SHA256,
            SignatureScheme::RSA_PSS_SHA384,
            SignatureScheme::RSA_PSS_SHA512,
            SignatureScheme::ED25519,
        ]
    }
}

fn decode_base64(input: &str) -> Result<Vec<u8>, String> {
    fn val(b: u8) -> Option<u8> {
        match b {
            b'A'..=b'Z' => Some(b - b'A'),
            b'a'..=b'z' => Some(b - b'a' + 26),
            b'0'..=b'9' => Some(b - b'0' + 52),
            b'+' => Some(62),
            b'/' => Some(63),
            _ => None,
        }
    }
    let clean: Vec<u8> = input.bytes().filter(|b| !b.is_ascii_whitespace()).collect();
    if clean.len() % 4 != 0 {
        return Err("Invalid base64 length in PEM certificate.".to_string());
    }
    let mut out = Vec::with_capacity(clean.len() * 3 / 4);
    for chunk in clean.chunks(4) {
        let a = val(chunk[0]).ok_or_else(|| "Invalid base64 character in PEM certificate.".to_string())?;
        let b = val(chunk[1]).ok_or_else(|| "Invalid base64 character in PEM certificate.".to_string())?;
        out.push((a << 2) | (b >> 4));
        if chunk[2] != b'=' {
            let c = val(chunk[2]).ok_or_else(|| "Invalid base64 character in PEM certificate.".to_string())?;
            out.push((b << 4) | (c >> 2));
            if chunk[3] != b'=' {
                let d = val(chunk[3]).ok_or_else(|| "Invalid base64 character in PEM certificate.".to_string())?;
                out.push((c << 6) | d);
            }
        }
    }
    Ok(out)
}

fn load_pem_certs(path: &str) -> Result<rustls::RootCertStore, String> {
    let pem = std::fs::read_to_string(path)
        .map_err(|e| format!("Could not read CA certificate file: {e}"))?;
    let mut store = rustls::RootCertStore::empty();
    let begin = "-----BEGIN CERTIFICATE-----";
    let end = "-----END CERTIFICATE-----";
    let mut rest = pem.as_str();
    let mut count = 0usize;
    while let Some(s) = rest.find(begin) {
        let after_begin = &rest[s + begin.len()..];
        let e = after_begin
            .find(end)
            .ok_or_else(|| "Malformed PEM certificate: missing END marker.".to_string())?;
        let der = decode_base64(&after_begin[..e])?;
        store
            .add(CertificateDer::from(der))
            .map_err(|err| format!("Invalid CA certificate entry: {err}"))?;
        count += 1;
        rest = &after_begin[e + end.len()..];
    }
    if count == 0 {
        return Err("No PEM certificates found in the specified CA file.".to_string());
    }
    Ok(store)
}

fn make_tls_insecure() -> MakeRustlsConnect {
    let config = rustls::ClientConfig::builder()
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(AcceptAnyCert))
        .with_no_client_auth();
    MakeRustlsConnect::new(config)
}

fn make_tls(ssl_mode: &str, ssl_root_cert: &str) -> Result<MakeRustlsConnect, String> {
    if ssl_mode == "verify-full" {
        let cert_path = ssl_root_cert.trim();
        if cert_path.is_empty() {
            return Err(
                "verify-full mode requires a PEM CA root certificate file path.".to_string(),
            );
        }
        let roots = load_pem_certs(cert_path)?;
        let config = rustls::ClientConfig::builder()
            .with_root_certificates(roots)
            .with_no_client_auth();
        return Ok(MakeRustlsConnect::new(config));
    }
    Ok(make_tls_insecure())
}

struct ActiveSession {
    profile: ConnectionProfile,
    current_db: String,
    server_version: String,
    client: Arc<Client>,
    cancel_token: CancelToken,
    ssl_mode: String,
    ssl_root_cert: String,
    table_hints: Vec<String>,
    column_hints: Vec<String>,
}

struct PgState {
    sessions: HashMap<String, ActiveSession>,
    active_id: Option<String>,
}

pub struct PgManager {
    state: Mutex<PgState>,
}

impl PgManager {
    pub fn new() -> Self {
        Self {
            state: Mutex::new(PgState {
                sessions: HashMap::new(),
                active_id: None,
            }),
        }
    }

    fn resolve_id<'a>(
        state: &'a PgState,
        session_id: Option<&str>,
    ) -> Result<String, ExplainedError> {
        if let Some(id) = session_id.filter(|s| !s.is_empty()) {
            if state.sessions.contains_key(id) {
                return Ok(id.to_string());
            }
            return Err(explain_message(
                "Conexión cerrada",
                "La sesión seleccionada ya fue desconectada.",
            ));
        }
        state
            .active_id
            .as_ref()
            .filter(|id| state.sessions.contains_key(id.as_str()))
            .cloned()
            .ok_or_else(|| {
                explain_message("Sin conexión", "Conéctate primero a un servidor PostgreSQL.")
            })
    }

    async fn open_client(profile: &ConnectionProfile, db_name: &str) -> Result<Client, ExplainedError> {
        let mut cfg = Config::new();
        cfg.host(profile.host.trim());
        cfg.port(profile.port);
        cfg.user(profile.user.trim());
        cfg.password(&profile.password);
        cfg.dbname(db_name);
        cfg.connect_timeout(Duration::from_secs(10));
        cfg.keepalives(true);
        cfg.application_name("PgSlate Desktop");

        let mode = profile.effective_ssl_mode();
        if mode != "disable" {
            let tls = make_tls(mode, &profile.ssl_root_cert)
                .map_err(|m| explain_message("Invalid TLS configuration", &m))?;
            let (client, connection) = cfg
                .connect(tls)
                .await
                .map_err(|e| explain_pg_error(&e, None, &[], &[]))?;
            tokio::spawn(async move {
                let _ = connection.await;
            });
            Ok(client)
        } else {
            let (client, connection) = cfg
                .connect(NoTls)
                .await
                .map_err(|e| explain_pg_error(&e, None, &[], &[]))?;
            tokio::spawn(async move {
                let _ = connection.await;
            });
            Ok(client)
        }
    }

    pub async fn test_connection(&self, profile: &ConnectionProfile) -> Result<String, ExplainedError> {
        let wanted = profile.database.trim();
        let target_db = if wanted.is_empty() { "postgres" } else { wanted };
        let client = match Self::open_client(profile, target_db).await {
            Ok(c) => c,
            Err(e) if wanted.is_empty() && e.code.as_deref() == Some("3D000") => {
                Self::open_client(profile, "template1").await?
            }
            Err(e) => return Err(e),
        };
        let row = client
            .query_one("SELECT current_setting('server_version')", &[])
            .await
            .map_err(|e| explain_pg_error(&e, None, &[], &[]))?;
        Ok(row.get::<_, String>(0))
    }

    pub async fn connect(
        &self,
        profile: ConnectionProfile,
        db_override: Option<String>,
        session_id: Option<String>,
    ) -> Result<ConnectResponse, ExplainedError> {
        let wanted = db_override
            .as_deref()
            .unwrap_or(profile.database.as_str())
            .trim()
            .to_string();

        let (client, current_db) = if !wanted.is_empty() {
            let c = Self::open_client(&profile, &wanted).await?;
            (c, wanted)
        } else {
            match Self::open_client(&profile, "postgres").await {
                Ok(c) => (c, "postgres".to_string()),
                Err(e) if e.code.as_deref() == Some("3D000") => {
                    let c = Self::open_client(&profile, "template1").await?;
                    (c, "template1".to_string())
                }
                Err(e) => return Err(e),
            }
        };

        let server_version: String = client
            .query_one("SELECT current_setting('server_version')", &[])
            .await
            .map(|r| r.get(0))
            .unwrap_or_default();

        let databases = fetch_databases(&client).await?;
        let schemas = fetch_schemas(&client).await?;
        let tables = fetch_tables(&client).await?;

        let table_hints: Vec<String> = tables.iter().map(|t| t.name.clone()).collect();
        let cancel_token = client.cancel_token();
        let ssl_mode = profile.effective_ssl_mode().to_string();
        let ssl_root_cert = profile.ssl_root_cert.clone();
        let sid = session_id
            .filter(|s| !s.is_empty())
            .unwrap_or_else(|| Uuid::new_v4().to_string());

        let mut guard = self.state.lock().await;
        guard.sessions.insert(
            sid.clone(),
            ActiveSession {
                profile,
                current_db: current_db.clone(),
                server_version: server_version.clone(),
                client: Arc::new(client),
                cancel_token,
                ssl_mode,
                ssl_root_cert,
                table_hints,
                column_hints: Vec::new(),
            },
        );
        guard.active_id = Some(sid.clone());

        Ok(ConnectResponse {
            session_id: sid,
            server_version,
            current_db,
            databases,
            schemas,
            tables,
        })
    }

    pub async fn switch_database(
        &self,
        session_id: Option<String>,
        database: String,
    ) -> Result<ConnectResponse, ExplainedError> {
        let (sid, profile) = {
            let guard = self.state.lock().await;
            let sid = Self::resolve_id(&guard, session_id.as_deref())?;
            let profile = guard
                .sessions
                .get(&sid)
                .map(|s| s.profile.clone())
                .ok_or_else(|| explain_message("Sin conexión", "No hay una conexión activa."))?;
            (sid, profile)
        };
        self.connect(profile, Some(database), Some(sid)).await
    }

    pub async fn set_active_session(&self, session_id: String) -> Result<(), ExplainedError> {
        let mut guard = self.state.lock().await;
        if guard.sessions.contains_key(&session_id) {
            guard.active_id = Some(session_id);
            Ok(())
        } else {
            Err(explain_message(
                "Conexión cerrada",
                "La sesión seleccionada ya fue desconectada.",
            ))
        }
    }

    pub async fn disconnect(&self, session_id: Option<String>) {
        let mut guard = self.state.lock().await;
        match session_id.filter(|s| !s.is_empty()) {
            Some(id) => {
                guard.sessions.remove(&id);
                if guard.active_id.as_deref() == Some(id.as_str()) {
                    guard.active_id = guard.sessions.keys().next().cloned();
                }
            }
            None => {
                guard.sessions.clear();
                guard.active_id = None;
            }
        }
    }

    pub async fn cancel_query(&self, session_id: Option<String>) -> Result<(), ExplainedError> {
        let (token, ssl_mode, ssl_root_cert) = {
            let guard = self.state.lock().await;
            let Ok(sid) = Self::resolve_id(&guard, session_id.as_deref()) else {
                return Ok(());
            };
            match guard.sessions.get(&sid) {
                Some(s) => (s.cancel_token.clone(), s.ssl_mode.clone(), s.ssl_root_cert.clone()),
                None => return Ok(()),
            }
        };
        if ssl_mode != "disable" {
            if let Ok(tls) = make_tls(&ssl_mode, &ssl_root_cert) {
                let _ = token.cancel_query(tls).await;
            }
        } else {
            let _ = token.cancel_query(NoTls).await;
        }
        Ok(())
    }

    async fn session_parts(
        &self,
        session_id: Option<&str>,
    ) -> Result<(String, Arc<Client>, String, Vec<String>, Vec<String>), ExplainedError> {
        let guard = self.state.lock().await;
        let sid = Self::resolve_id(&guard, session_id)?;
        let s = guard.sessions.get(&sid).ok_or_else(|| {
            explain_message("Sin conexión", "Conéctate primero a un servidor PostgreSQL.")
        })?;
        Ok((
            sid,
            Arc::clone(&s.client),
            s.current_db.clone(),
            s.table_hints.clone(),
            s.column_hints.clone(),
        ))
    }

    pub async fn refresh_catalog(
        &self,
        session_id: Option<String>,
    ) -> Result<ConnectResponse, ExplainedError> {
        let (sid, client, current_db, server_version) = {
            let guard = self.state.lock().await;
            let sid = Self::resolve_id(&guard, session_id.as_deref())?;
            let s = guard
                .sessions
                .get(&sid)
                .ok_or_else(|| explain_message("Sin conexión", "No hay conexión activa."))?;
            (
                sid,
                Arc::clone(&s.client),
                s.current_db.clone(),
                s.server_version.clone(),
            )
        };
        let databases = fetch_databases(&client).await?;
        let schemas = fetch_schemas(&client).await?;
        let tables = fetch_tables(&client).await?;
        {
            let mut guard = self.state.lock().await;
            if let Some(s) = guard.sessions.get_mut(&sid) {
                s.table_hints = tables.iter().map(|t| t.name.clone()).collect();
            }
        }
        Ok(ConnectResponse {
            session_id: sid,
            server_version,
            current_db,
            databases,
            schemas,
            tables,
        })
    }

    pub async fn table_detail(
        &self,
        session_id: Option<String>,
        table: TableInfo,
    ) -> Result<TableDetail, ExplainedError> {
        let (sid, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let reg = "(quote_ident($1) || '.' || quote_ident($2))::regclass";

        let fk_sql = format!(
            "SELECT co.conname, a.attname, nf.nspname, cf.relname, af.attname \
             FROM pg_constraint co \
             CROSS JOIN LATERAL unnest(co.conkey, co.confkey) AS k(l, f) \
             JOIN pg_attribute a ON a.attrelid = co.conrelid AND a.attnum = k.l \
             JOIN pg_class cf ON cf.oid = co.confrelid \
             JOIN pg_namespace nf ON nf.oid = cf.relnamespace \
             JOIN pg_attribute af ON af.attrelid = co.confrelid AND af.attnum = k.f \
             WHERE co.contype = 'f' AND co.conrelid = {reg}"
        );
        let fk_rows = client
            .query(&fk_sql, &[&table.schema, &table.name])
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;

        let mut fks: HashMap<String, FkRef> = HashMap::new();
        for r in fk_rows {
            let col_name: String = r.get(1);
            fks.insert(
                col_name,
                FkRef {
                    constraint: r.get(0),
                    schema: r.get(2),
                    table: r.get(3),
                    column: r.get(4),
                },
            );
        }

        let cols_sql = format!(
            "SELECT a.attname, format_type(a.atttypid, a.atttypmod), t.typname, a.attnotnull, \
                    pg_get_expr(d.adbin, d.adrelid), a.attnum::int4, a.attidentity <> '', a.attgenerated <> '', \
                    col_description(a.attrelid, a.attnum), \
                    EXISTS (SELECT 1 FROM pg_index i WHERE i.indrelid = a.attrelid AND i.indisprimary AND a.attnum = ANY (i.indkey)) \
             FROM pg_attribute a \
             JOIN pg_type t ON t.oid = a.atttypid \
             LEFT JOIN pg_attrdef d ON d.adrelid = a.attrelid AND d.adnum = a.attnum \
             WHERE a.attrelid = {reg} AND a.attnum > 0 AND NOT a.attisdropped \
             ORDER BY a.attnum"
        );
        let col_rows = client
            .query(&cols_sql, &[&table.schema, &table.name])
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;

        let columns: Vec<ColumnInfo> = col_rows
            .into_iter()
            .map(|r| {
                let name: String = r.get(0);
                let fk = fks.get(&name).cloned();
                ColumnInfo {
                    name,
                    r#type: r.get(1),
                    base_type: r.get(2),
                    not_null: r.get(3),
                    default: r.get(4),
                    position: r.get(5),
                    identity: r.get(6),
                    generated: r.get(7),
                    comment: r.get(8),
                    is_pk: r.get(9),
                    fk,
                }
            })
            .collect();

        let idx_sql = format!(
            "SELECT i.relname, pg_get_indexdef(ix.indexrelid), ix.indisunique, ix.indisprimary, pg_relation_size(i.oid)::bigint \
             FROM pg_index ix JOIN pg_class i ON i.oid = ix.indexrelid \
             WHERE ix.indrelid = {reg} \
             ORDER BY ix.indisprimary DESC, i.relname"
        );
        let idx_rows = client
            .query(&idx_sql, &[&table.schema, &table.name])
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;
        let indexes: Vec<IndexInfo> = idx_rows
            .into_iter()
            .map(|r| IndexInfo {
                name: r.get(0),
                definition: r.get(1),
                unique: r.get(2),
                primary: r.get(3),
                size_bytes: r.get(4),
            })
            .collect();

        let con_sql = format!(
            "SELECT conname, contype::text, pg_get_constraintdef(oid) FROM pg_constraint \
             WHERE conrelid = {reg} ORDER BY contype, conname"
        );
        let con_rows = client
            .query(&con_sql, &[&table.schema, &table.name])
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;
        let constraints: Vec<ConstraintInfo> = con_rows
            .into_iter()
            .map(|r| {
                let ty: String = r.get(1);
                let label = match ty.as_str() {
                    "p" => "Llave primaria",
                    "f" => "Llave foránea",
                    "u" => "Única",
                    "c" => "Validación",
                    "x" => "Exclusión",
                    _ => "Restricción",
                };
                ConstraintInfo {
                    name: r.get(0),
                    r#type: ty,
                    type_label: label.to_string(),
                    definition: r.get(2),
                }
            })
            .collect();

        {
            let mut guard = self.state.lock().await;
            if let Some(s) = guard.sessions.get_mut(&sid) {
                s.column_hints = columns.iter().map(|c| c.name.clone()).collect();
            }
        }

        Ok(TableDetail {
            table,
            columns,
            indexes,
            constraints,
        })
    }

    pub async fn browse_rows(
        &self,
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
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let t0 = Instant::now();

        let mut select_parts: Vec<String> = columns
            .iter()
            .enumerate()
            .map(|(i, (name, _))| format!("_src.{}::text AS _c{i}", sql::ident(name)))
            .collect();
        if include_ctid {
            select_parts.push("_src.ctid::text AS _ctid_col".to_string());
        }
        if select_parts.is_empty() {
            select_parts.push("1::text".to_string());
        }

        let (where_sql, params, where_preview) = sql::build_where(&filters, 1);
        let preview_order_sql = sort
            .as_ref()
            .map(|s| {
                format!(
                    " ORDER BY {} {} NULLS LAST",
                    sql::ident(&s.column),
                    if s.asc { "ASC" } else { "DESC" }
                )
            })
            .unwrap_or_default();
        let order_sql = sort
            .as_ref()
            .map(|s| {
                format!(
                    " ORDER BY _src.{} {} NULLS LAST",
                    sql::ident(&s.column),
                    if s.asc { "ASC" } else { "DESC" }
                )
            })
            .unwrap_or_default();

        let q_tbl = sql::qualified(&schema, &table);
        let query_sql = format!(
            "SELECT {} FROM {q_tbl} AS _src{where_sql}{order_sql} LIMIT {} OFFSET {}",
            select_parts.join(", "),
            limit + 1,
            offset
        );
        let preview_sql = format!(
            "SELECT * FROM {}{where_preview}{preview_order_sql} LIMIT {limit} OFFSET {offset};",
            sql::table(&schema, &table)
        );

        let param_refs: Vec<&(dyn ToSql + Sync)> = params.iter().map(|p| p as &(dyn ToSql + Sync)).collect();
        let pg_rows = client
            .query(&query_sql, &param_refs)
            .await
            .map_err(|e| explain_pg_error(&e, Some(&preview_sql), &th, &ch))?;

        let truncated = pg_rows.len() > limit as usize;
        let take_n = pg_rows.len().min(limit as usize);

        let mut result_cols: Vec<ResultColumn> = columns
            .iter()
            .map(|(name, ty)| ResultColumn {
                name: name.clone(),
                r#type: ty.clone(),
            })
            .collect();
        if include_ctid {
            result_cols.push(ResultColumn {
                name: "__ctid".into(),
                r#type: "tid".into(),
            });
        }

        let col_count = result_cols.len();
        let mut rows = Vec::with_capacity(take_n);
        for r in pg_rows.into_iter().take(take_n) {
            let mut row_vals = Vec::with_capacity(col_count);
            for i in 0..col_count {
                row_vals.push(r.get::<_, Option<String>>(i));
            }
            rows.push(row_vals);
        }

        // Conteo exacto con timeout breve para no bloquear tablas gigantes
        let count_sql = format!("SELECT count(*)::bigint FROM {q_tbl}{where_sql}");
        let total_count = tokio::time::timeout(
            Duration::from_secs(2),
            client.query_one(&count_sql, &param_refs),
        )
        .await
        .ok()
        .and_then(|res| res.ok())
        .map(|r| r.get::<_, i64>(0));

        Ok(BrowseResponse {
            result: QueryResult {
                columns: result_cols,
                rows,
                truncated,
                update_count: -1,
                statements: 1,
                millis: t0.elapsed().as_millis() as u64,
                notices: vec![],
            },
            total_count,
            preview_sql,
            has_ctid: include_ctid,
        })
    }

    pub async fn execute_sql(
        &self,
        session_id: Option<String>,
        raw_sql: String,
    ) -> Result<(QueryResult, String), ExplainedError> {
        let (_, client, current_db, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let t0 = Instant::now();

        let messages = client
            .simple_query(&raw_sql)
            .await
            .map_err(|e| explain_pg_error(&e, Some(&raw_sql), &th, &ch))?;

        let mut columns: Vec<ResultColumn> = Vec::new();
        let mut rows: Vec<Vec<Option<String>>> = Vec::new();
        let mut truncated = false;
        let mut update_count: i64 = 0;
        let mut statements: usize = 0;
        let mut reading_new_set = true;

        for msg in messages {
            match msg {
                SimpleQueryMessage::Row(row) => {
                    if reading_new_set {
                        columns = row
                            .columns()
                            .iter()
                            .map(|c| ResultColumn {
                                name: c.name().to_string(),
                                r#type: String::new(),
                            })
                            .collect();
                        rows.clear();
                        truncated = false;
                        reading_new_set = false;
                    }
                    if rows.len() < MAX_ROWS {
                        let vals: Vec<Option<String>> =
                            (0..row.len()).map(|i| row.get(i).map(|s| s.to_string())).collect();
                        rows.push(vals);
                    } else {
                        truncated = true;
                    }
                }
                SimpleQueryMessage::CommandComplete(n) => {
                    statements += 1;
                    update_count += n as i64;
                    reading_new_set = true;
                }
                _ => {}
            }
        }

        let res = QueryResult {
            columns,
            rows,
            truncated,
            update_count,
            statements: statements.max(1),
            millis: t0.elapsed().as_millis() as u64,
            notices: vec![],
        };
        Ok((res, current_db))
    }

    pub async fn run_transaction(
        &self,
        session_id: Option<String>,
        statements: Vec<String>,
    ) -> Result<u64, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let t0 = Instant::now();
        let script = format!("BEGIN;\n{}\nCOMMIT;", statements.join("\n"));
        if let Err(e) = client.batch_execute(&script).await {
            let _ = client.batch_execute("ROLLBACK;").await;
            return Err(explain_pg_error(&e, Some(&script), &th, &ch));
        }
        Ok(t0.elapsed().as_millis() as u64)
    }

    pub async fn update_row(
        &self,
        session_id: Option<String>,
        schema: String,
        table: String,
        changes: Vec<RowCellChange>,
        key: RowKey,
    ) -> Result<u64, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let (stmt, params) = sql::build_update_sql(&schema, &table, &changes, &key);
        let refs: Vec<&(dyn ToSql + Sync)> = params.iter().map(|p| p as &(dyn ToSql + Sync)).collect();
        let affected = client
            .execute(&stmt, &refs)
            .await
            .map_err(|e| explain_pg_error(&e, Some(&stmt), &th, &ch))?;
        Ok(affected)
    }

    pub async fn update_rows_batch(
        &self,
        session_id: Option<String>,
        schema: String,
        table: String,
        updates: Vec<BatchRowUpdate>,
    ) -> Result<u64, ExplainedError> {
        if updates.is_empty() {
            return Ok(0);
        }
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        client
            .batch_execute("BEGIN")
            .await
            .map_err(|e| explain_pg_error(&e, Some("BEGIN"), &th, &ch))?;

        let mut total_affected = 0u64;
        for u in updates {
            if u.changes.is_empty() {
                continue;
            }
            let (stmt, params) = sql::build_update_sql(&schema, &table, &u.changes, &u.key);
            let refs: Vec<&(dyn ToSql + Sync)> = params.iter().map(|p| p as &(dyn ToSql + Sync)).collect();
            match client.execute(&stmt, &refs).await {
                Ok(n) => total_affected += n,
                Err(e) => {
                    let _ = client.batch_execute("ROLLBACK").await;
                    return Err(explain_pg_error(&e, Some(&stmt), &th, &ch));
                }
            }
        }

        client
            .batch_execute("COMMIT")
            .await
            .map_err(|e| explain_pg_error(&e, Some("COMMIT"), &th, &ch))?;
        Ok(total_affected)
    }

    pub async fn fk_options(
        &self,
        session_id: Option<String>,
        schema: String,
        table: String,
        column: String,
        search: Option<String>,
    ) -> Result<Vec<FkOption>, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let reg = "(quote_ident($1) || '.' || quote_ident($2))::regclass";
        let meta_rows = client
            .query(
                &format!(
                    "SELECT a.attname, t.typname \
                     FROM pg_attribute a \
                     JOIN pg_type t ON t.oid = a.atttypid \
                     WHERE a.attrelid = {reg} AND a.attnum > 0 AND NOT a.attisdropped AND t.typname <> 'bytea' \
                     ORDER BY a.attnum"
                ),
                &[&schema, &table],
            )
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;

        let mut ranked: Vec<(u8, usize, String)> = meta_rows
            .into_iter()
            .enumerate()
            .filter_map(|(idx, r)| {
                let name: String = r.get(0);
                let typ: String = r.get(1);
                if name == column {
                    return None;
                }
                let low = name.to_lowercase();
                let text_like = matches!(typ.as_str(), "varchar" | "text" | "bpchar" | "name");
                let prio = if text_like
                    && (low.contains("nom")
                        || low.contains("name")
                        || low.contains("tit")
                        || low.contains("desc")
                        || low.contains("cod")
                        || low.contains("folio")
                        || low.contains("sku")
                        || low.contains("alias"))
                {
                    0
                } else if text_like {
                    1
                } else if matches!(typ.as_str(), "numeric" | "int2" | "int4" | "int8" | "date" | "timestamp" | "timestamptz") {
                    2
                } else {
                    3
                };
                Some((prio, idx, name))
            })
            .collect();
        ranked.sort_by_key(|(p, idx, _)| (*p, *idx));
        let label_cols: Vec<String> = ranked.into_iter().take(3).map(|(_, _, n)| n).collect();

        let key_ident = sql::ident(&column);
        let lbl_expr = if label_cols.is_empty() {
            format!("COALESCE({key_ident}::text, '')")
        } else {
            let parts: Vec<String> = label_cols
                .iter()
                .map(|c| format!("NULLIF(left(btrim(COALESCE({}::text, '')), 48), '')", sql::ident(c)))
                .collect();
            format!("concat_ws(' · ', {})", parts.join(", "))
        };

        let tbl_ref = sql::qualified(&schema, &table);
        let q_trim = search.as_deref().map(str::trim).filter(|s| !s.is_empty());

        let _ = client.batch_execute("SET statement_timeout = '900'").await;
        let rows_res = if let Some(q) = q_trim {
            let pat = format!(
                "%{}%",
                q.replace('\\', "\\\\").replace('%', "\\%").replace('_', "\\_")
            );
            let sql_str = format!(
                "SELECT {key_ident}::text AS k, {lbl_expr} AS lbl \
                 FROM {tbl_ref} \
                 WHERE {key_ident} IS NOT NULL AND ({key_ident}::text ILIKE $1 OR {lbl_expr} ILIKE $1) \
                 ORDER BY {key_ident} \
                 LIMIT 40"
            );
            tokio::time::timeout(Duration::from_millis(1000), client.query(&sql_str, &[&pat])).await
        } else {
            let sql_str = format!(
                "SELECT {key_ident}::text AS k, {lbl_expr} AS lbl \
                 FROM {tbl_ref} \
                 WHERE {key_ident} IS NOT NULL \
                 ORDER BY {key_ident} \
                 LIMIT 40"
            );
            tokio::time::timeout(Duration::from_millis(1000), client.query(&sql_str, &[])).await
        };
        let _ = client.batch_execute("RESET statement_timeout").await;

        let out = match rows_res {
            Ok(Ok(rows)) => rows
                .into_iter()
                .filter_map(|r| {
                    let value: Option<String> = r.get(0);
                    let value = value?;
                    let lbl: String = r.try_get::<_, Option<String>>(1).ok().flatten().unwrap_or_default();
                    let label = if lbl.trim().is_empty() { value.clone() } else { lbl.trim().to_string() };
                    Some(FkOption { value, label })
                })
                .collect(),
            _ => Vec::new(),
        };

        Ok(out)
    }

    pub async fn insert_row(
        &self,
        session_id: Option<String>,
        schema: String,
        table: String,
        values: Vec<RowCellChange>,
    ) -> Result<u64, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let (stmt, params) = sql::build_insert_sql(&schema, &table, &values);
        let refs: Vec<&(dyn ToSql + Sync)> = params.iter().map(|p| p as &(dyn ToSql + Sync)).collect();
        let affected = client
            .execute(&stmt, &refs)
            .await
            .map_err(|e| explain_pg_error(&e, Some(&stmt), &th, &ch))?;
        Ok(affected)
    }

    pub async fn delete_row(
        &self,
        session_id: Option<String>,
        schema: String,
        table: String,
        key: RowKey,
    ) -> Result<u64, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let (stmt, params) = sql::build_delete_sql(&schema, &table, &key);
        let refs: Vec<&(dyn ToSql + Sync)> = params.iter().map(|p| p as &(dyn ToSql + Sync)).collect();
        let affected = client
            .execute(&stmt, &refs)
            .await
            .map_err(|e| explain_pg_error(&e, Some(&stmt), &th, &ch))?;
        Ok(affected)
    }

    pub async fn referenced_by(
        &self,
        session_id: Option<String>,
        schema: String,
        table: String,
        ref_column: Option<String>,
        ref_value: Option<String>,
    ) -> Result<Vec<RefIn>, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let rows = client
            .query(
                "SELECT co.conname, n.nspname, cl.relname, a.attname, format_type(a.atttypid, a.atttypmod), af.attname \
                 FROM pg_constraint co \
                 JOIN pg_class cl ON cl.oid = co.conrelid \
                 JOIN pg_namespace n ON n.oid = cl.relnamespace \
                 CROSS JOIN LATERAL unnest(co.conkey, co.confkey) AS k(l, f) \
                 JOIN pg_attribute a ON a.attrelid = co.conrelid AND a.attnum = k.l \
                 JOIN pg_attribute af ON af.attrelid = co.confrelid AND af.attnum = k.f \
                 WHERE co.contype = 'f' \
                   AND NOT cl.relispartition \
                   AND co.confrelid = (quote_ident($1) || '.' || quote_ident($2))::regclass \
                 ORDER BY cl.relname, a.attname",
                &[&schema, &table],
            )
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;

        let mut out = Vec::new();
        for r in rows {
            let r_ref_col: String = r.get(5);
            if let Some(ref wanted_col) = ref_column {
                if wanted_col != &r_ref_col {
                    continue;
                }
            }
            let r_schema: String = r.get(1);
            let r_table: String = r.get(2);
            let r_col: String = r.get(3);
            let r_type: String = r.get(4);

            let count = if let Some(ref val) = ref_value {
                let count_sql = format!(
                    "SELECT count(*)::bigint FROM {} WHERE {} = CAST($1::text AS {})",
                    sql::qualified(&r_schema, &r_table),
                    sql::ident(&r_col),
                    r_type
                );
                tokio::time::timeout(
                    Duration::from_millis(1500),
                    client.query_one(&count_sql, &[val]),
                )
                .await
                .ok()
                .and_then(|res| res.ok())
                .map(|row| row.get::<_, i64>(0))
            } else {
                None
            };

            out.push(RefIn {
                constraint: r.get(0),
                schema: r_schema,
                table: r_table,
                column: r_col,
                r#type: r_type,
                ref_column: r_ref_col,
                count,
            });
        }

        Ok(out)
    }

    pub async fn explore_relations(
        &self,
        session_id: Option<String>,
        schema: String,
        table: String,
        ref_column: Option<String>,
        ref_value: Option<String>,
        max_depth: Option<u8>,
    ) -> Result<RelationExploreResponse, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;

        #[derive(Clone)]
        struct FkEdge {
            constraint: String,
            from_schema: String,
            from_table: String,
            from_col: String,
            from_type: String,
            to_schema: String,
            to_table: String,
            to_col: String,
            to_type: String,
        }

        #[derive(Clone, Default)]
        struct TableMeta {
            est_rows: i64,
            pk_col: Option<String>,
            pk_type: Option<String>,
            cols: Vec<(String, String, bool)>,
        }

        #[derive(Clone)]
        struct JoinStep {
            from_alias: usize,
            from_col: String,
            to_schema: String,
            to_table: String,
            to_col: String,
        }

        struct GraphItem {
            node: RelationNode,
            joins: Vec<JoinStep>,
            where_col: String,
            where_type: String,
            path_tables: HashSet<(String, String)>,
            can_expand_incoming: bool,
            can_expand_outgoing: bool,
        }

        fn short_name(s: &str, t: &str) -> String {
            if s == "public" {
                t.to_string()
            } else {
                format!("{s}.{t}")
            }
        }

        fn col_priority(typname: &str, name: &str) -> u8 {
            let low = name.to_lowercase();
            let text_like = matches!(typname, "varchar" | "text" | "bpchar" | "name");
            if text_like
                && (low.contains("nom")
                    || low.contains("name")
                    || low.contains("tit")
                    || low.contains("desc")
                    || low.contains("cod")
                    || low.contains("folio")
                    || low.contains("sku")
                    || low.contains("alias")
                    || low.contains("clave"))
            {
                return 0;
            }
            if text_like {
                return 1;
            }
            if matches!(
                typname,
                "numeric" | "int2" | "int4" | "int8" | "float4" | "float8" | "date" | "timestamp"
                    | "timestamptz" | "time"
            ) {
                return 2;
            }
            if matches!(typname, "bool" | "uuid") {
                return 3;
            }
            4
        }

        fn pick_label_expr(meta: Option<&TableMeta>, alias: &str, exclude_col: &str, fallback_col: &str) -> String {
            let Some(m) = meta else {
                return format!("COALESCE({alias}.{}::text, '')", sql::ident(fallback_col));
            };
            let mut candidates: Vec<(u8, usize, &str)> = m
                .cols
                .iter()
                .enumerate()
                .filter(|(_, (name, _, is_pk))| !*is_pk && name != exclude_col)
                .map(|(i, (name, typ, _))| (col_priority(typ, name), i, name.as_str()))
                .collect();
            candidates.sort_by_key(|(prio, idx, _)| (*prio, *idx));
            let picked: Vec<&str> = candidates.into_iter().take(3).map(|(_, _, n)| n).collect();
            if picked.is_empty() {
                let col_fallback = m.pk_col.as_deref().unwrap_or(fallback_col);
                return format!("COALESCE({alias}.{}::text, '')", sql::ident(col_fallback));
            }
            let parts: Vec<String> = picked
                .into_iter()
                .map(|c| {
                    format!(
                        "NULLIF(left(btrim(COALESCE({alias}.{}::text, '')), 48), '')",
                        sql::ident(c)
                    )
                })
                .collect();
            format!("concat_ws(' · ', {})", parts.join(", "))
        }

        let fk_rows = client
            .query(
                "SELECT co.conname,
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
                 ORDER BY c1.relname, a1.attname",
                &[],
            )
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;

        let mut edges = Vec::with_capacity(fk_rows.len());
        let mut incoming_map: HashMap<(String, String), Vec<usize>> = HashMap::new();
        let mut outgoing_map: HashMap<(String, String), Vec<usize>> = HashMap::new();
        for r in fk_rows {
            let idx = edges.len();
            let edge = FkEdge {
                constraint: r.get(0),
                from_schema: r.get(1),
                from_table: r.get(2),
                from_col: r.get(3),
                from_type: r.get(4),
                to_schema: r.get(5),
                to_table: r.get(6),
                to_col: r.get(7),
                to_type: r.get(8),
            };
            incoming_map
                .entry((edge.to_schema.clone(), edge.to_table.clone()))
                .or_default()
                .push(idx);
            outgoing_map
                .entry((edge.from_schema.clone(), edge.from_table.clone()))
                .or_default()
                .push(idx);
            edges.push(edge);
        }

        let meta_rows = client
            .query(
                "SELECT n.nspname, c.relname, GREATEST(c.reltuples::bigint, 0),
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
                 ORDER BY n.nspname, c.relname, is_pk DESC, a.attnum",
                &[],
            )
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;

        let mut table_meta: HashMap<(String, String), TableMeta> = HashMap::new();
        for r in meta_rows {
            let key = (r.get::<_, String>(0), r.get::<_, String>(1));
            let est_rows: i64 = r.get(2);
            let col_name: String = r.get(3);
            let col_fmt: String = r.get(4);
            let typname: String = r.get(5);
            let is_pk: bool = r.get(6);
            let entry = table_meta.entry(key).or_insert_with(|| TableMeta {
                est_rows,
                pk_col: None,
                pk_type: None,
                cols: Vec::new(),
            });
            if is_pk && entry.pk_col.is_none() {
                entry.pk_col = Some(col_name.clone());
                entry.pk_type = Some(col_fmt);
            }
            entry.cols.push((col_name, typname, is_pk));
        }

        let depth_limit = max_depth.unwrap_or(3).clamp(1, 3);
        let max_nodes: usize = 48;
        let origin_key = (schema.clone(), table.clone());
        let origin_meta = table_meta.get(&origin_key);
        let effective_origin_col = ref_column
            .clone()
            .or_else(|| origin_meta.and_then(|m| m.pk_col.clone()));
        let effective_origin_type = effective_origin_col
            .as_ref()
            .and_then(|oc| {
                origin_meta.and_then(|m| {
                    if m.pk_col.as_deref() == Some(oc.as_str()) {
                        m.pk_type.clone()
                    } else {
                        None
                    }
                })
            })
            .or_else(|| {
                incoming_map
                    .get(&origin_key)
                    .and_then(|idxs| idxs.iter().map(|i| &edges[*i]).find(|e| Some(&e.to_col) == effective_origin_col.as_ref()))
                    .map(|e| e.to_type.clone())
            })
            .unwrap_or_else(|| "text".to_string());

        let mut items: Vec<GraphItem> = Vec::new();
        let mut queue: VecDeque<usize> = VecDeque::new();
        let mut seen_edges: HashSet<String> = HashSet::new();

        // Depth 1: direct incoming FKs pointing to origin
        if let Some(inc_idxs) = incoming_map.get(&origin_key) {
            for &ei in inc_idxs {
                if items.len() >= max_nodes {
                    break;
                }
                let e = &edges[ei];
                if let Some(ref wanted) = ref_column {
                    if wanted != &e.to_col {
                        continue;
                    }
                }
                let sig = format!(
                    "in:root->{}.{}.{}:{}",
                    e.from_schema, e.from_table, e.from_col, e.constraint
                );
                if !seen_edges.insert(sig) {
                    continue;
                }
                let target_key = (e.from_schema.clone(), e.from_table.clone());
                let mut path_tables = HashSet::new();
                path_tables.insert(origin_key.clone());
                path_tables.insert(target_key.clone());

                let est_rows = table_meta.get(&target_key).map(|m| m.est_rows).unwrap_or(0);
                let id = items.len().to_string();
                let path_label = format!(
                    "{}.{} → {}",
                    short_name(&e.from_schema, &e.from_table),
                    e.from_col,
                    e.to_col
                );
                items.push(GraphItem {
                    node: RelationNode {
                        id,
                        parent_id: None,
                        depth: 1,
                        direction: "incoming".to_string(),
                        schema: e.from_schema.clone(),
                        table: e.from_table.clone(),
                        column: e.from_col.clone(),
                        column_type: e.from_type.clone(),
                        via_schema: Some(schema.clone()),
                        via_table: Some(table.clone()),
                        via_column: Some(e.to_col.clone()),
                        from_column: e.to_col.clone(),
                        constraint: e.constraint.clone(),
                        path_label,
                        est_rows,
                        count: None,
                        filter_op: "eq".to_string(),
                        filter_value: None,
                        previews: Vec::new(),
                    },
                    joins: vec![JoinStep {
                        from_alias: 0,
                        from_col: e.to_col.clone(),
                        to_schema: e.from_schema.clone(),
                        to_table: e.from_table.clone(),
                        to_col: e.from_col.clone(),
                    }],
                    where_col: e.to_col.clone(),
                    where_type: e.to_type.clone(),
                    path_tables,
                    can_expand_incoming: true,
                    can_expand_outgoing: true,
                });
                queue.push_back(items.len() - 1);
            }
        }

        // Depth 1: direct outgoing FKs from origin (e.g. tickets.cliente_id -> clientes.id)
        if let Some(out_idxs) = outgoing_map.get(&origin_key) {
            for &ei in out_idxs {
                if items.len() >= max_nodes {
                    break;
                }
                let e = &edges[ei];
                let target_key = (e.to_schema.clone(), e.to_table.clone());
                if target_key == origin_key {
                    continue;
                }
                let sig = format!(
                    "out:root->{}.{}.{}:{}",
                    e.to_schema, e.to_table, e.to_col, e.constraint
                );
                if !seen_edges.insert(sig) {
                    continue;
                }
                let mut path_tables = HashSet::new();
                path_tables.insert(origin_key.clone());
                path_tables.insert(target_key.clone());
                let est_rows = table_meta.get(&target_key).map(|m| m.est_rows).unwrap_or(0);
                let id = items.len().to_string();
                let where_col = effective_origin_col
                    .clone()
                    .unwrap_or_else(|| e.from_col.clone());
                let where_type = if Some(&where_col) == effective_origin_col.as_ref() {
                    effective_origin_type.clone()
                } else {
                    e.from_type.clone()
                };
                let path_label = format!(
                    "{}.{} → {}",
                    e.from_col,
                    short_name(&e.to_schema, &e.to_table),
                    e.to_col
                );
                items.push(GraphItem {
                    node: RelationNode {
                        id,
                        parent_id: None,
                        depth: 1,
                        direction: "outgoing".to_string(),
                        schema: e.to_schema.clone(),
                        table: e.to_table.clone(),
                        column: e.to_col.clone(),
                        column_type: e.to_type.clone(),
                        via_schema: Some(schema.clone()),
                        via_table: Some(table.clone()),
                        via_column: Some(e.from_col.clone()),
                        from_column: e.from_col.clone(),
                        constraint: e.constraint.clone(),
                        path_label,
                        est_rows,
                        count: None,
                        filter_op: "eq".to_string(),
                        filter_value: None,
                        previews: Vec::new(),
                    },
                    joins: vec![JoinStep {
                        from_alias: 0,
                        from_col: e.from_col.clone(),
                        to_schema: e.to_schema.clone(),
                        to_table: e.to_table.clone(),
                        to_col: e.to_col.clone(),
                    }],
                    where_col,
                    where_type,
                    path_tables,
                    can_expand_incoming: false,
                    can_expand_outgoing: true,
                });
                queue.push_back(items.len() - 1);
            }
        }

        // BFS Multi-hop expansion (automatically pulls bridge outgoing entities like detalle_tickets -> productos)
        while let Some(parent_idx) = queue.pop_front() {
            if items.len() >= max_nodes {
                break;
            }
            let parent_depth = items[parent_idx].node.depth;
            if parent_depth >= depth_limit {
                continue;
            }
            let parent_id = items[parent_idx].node.id.clone();
            let parent_key = (
                items[parent_idx].node.schema.clone(),
                items[parent_idx].node.table.clone(),
            );
            let parent_col = items[parent_idx].node.column.clone();
            let parent_joins = items[parent_idx].joins.clone();
            let parent_alias_idx = parent_joins.len();
            let parent_where_col = items[parent_idx].where_col.clone();
            let parent_where_type = items[parent_idx].where_type.clone();
            let parent_path = items[parent_idx].path_tables.clone();
            let can_out = items[parent_idx].can_expand_outgoing;
            let can_inc = items[parent_idx].can_expand_incoming;

            if can_out {
                if let Some(out_idxs) = outgoing_map.get(&parent_key) {
                    for &ei in out_idxs {
                        if items.len() >= max_nodes {
                            break;
                        }
                        let e = &edges[ei];
                        let target_key = (e.to_schema.clone(), e.to_table.clone());
                        if parent_path.contains(&target_key) || e.from_col == parent_col {
                            continue;
                        }
                        let sig = format!(
                            "out_via:{}.{}->{}.{}.{}:{}",
                            parent_key.0, parent_key.1, e.to_schema, e.to_table, e.to_col, e.constraint
                        );
                        if !seen_edges.insert(sig) {
                            continue;
                        }
                        let mut next_joins = parent_joins.clone();
                        next_joins.push(JoinStep {
                            from_alias: parent_alias_idx,
                            from_col: e.from_col.clone(),
                            to_schema: e.to_schema.clone(),
                            to_table: e.to_table.clone(),
                            to_col: e.to_col.clone(),
                        });
                        let mut next_path = parent_path.clone();
                        next_path.insert(target_key.clone());
                        let est_rows = table_meta.get(&target_key).map(|m| m.est_rows).unwrap_or(0);
                        let id = items.len().to_string();
                        let path_label = format!(
                            "vía {}.{} → {}.{}",
                            short_name(&parent_key.0, &parent_key.1),
                            e.from_col,
                            short_name(&e.to_schema, &e.to_table),
                            e.to_col
                        );
                        items.push(GraphItem {
                            node: RelationNode {
                                id,
                                parent_id: Some(parent_id.clone()),
                                depth: parent_depth + 1,
                                direction: "outgoing_via".to_string(),
                                schema: e.to_schema.clone(),
                                table: e.to_table.clone(),
                                column: e.to_col.clone(),
                                column_type: e.to_type.clone(),
                                via_schema: Some(parent_key.0.clone()),
                                via_table: Some(parent_key.1.clone()),
                                via_column: Some(e.from_col.clone()),
                                from_column: e.from_col.clone(),
                                constraint: e.constraint.clone(),
                                path_label,
                                est_rows,
                                count: None,
                                filter_op: "eq".to_string(),
                                filter_value: None,
                                previews: Vec::new(),
                            },
                            joins: next_joins,
                            where_col: parent_where_col.clone(),
                            where_type: parent_where_type.clone(),
                            path_tables: next_path,
                            can_expand_incoming: false,
                            can_expand_outgoing: parent_depth + 1 < depth_limit,
                        });
                        queue.push_back(items.len() - 1);
                    }
                }
            }

            if can_inc {
                if let Some(inc_idxs) = incoming_map.get(&parent_key) {
                    for &ei in inc_idxs {
                        if items.len() >= max_nodes {
                            break;
                        }
                        let e = &edges[ei];
                        let target_key = (e.from_schema.clone(), e.from_table.clone());
                        if parent_path.contains(&target_key) {
                            continue;
                        }
                        let sig = format!(
                            "in2:{}.{}->{}.{}.{}:{}",
                            parent_key.0, parent_key.1, e.from_schema, e.from_table, e.from_col, e.constraint
                        );
                        if !seen_edges.insert(sig) {
                            continue;
                        }
                        let mut next_joins = parent_joins.clone();
                        next_joins.push(JoinStep {
                            from_alias: parent_alias_idx,
                            from_col: e.to_col.clone(),
                            to_schema: e.from_schema.clone(),
                            to_table: e.from_table.clone(),
                            to_col: e.from_col.clone(),
                        });
                        let mut next_path = parent_path.clone();
                        next_path.insert(target_key.clone());
                        let est_rows = table_meta.get(&target_key).map(|m| m.est_rows).unwrap_or(0);
                        let id = items.len().to_string();
                        let path_label = format!(
                            "vía {}: {}.{} → {}",
                            short_name(&parent_key.0, &parent_key.1),
                            short_name(&e.from_schema, &e.from_table),
                            e.from_col,
                            e.to_col
                        );
                        items.push(GraphItem {
                            node: RelationNode {
                                id,
                                parent_id: Some(parent_id.clone()),
                                depth: parent_depth + 1,
                                direction: "incoming".to_string(),
                                schema: e.from_schema.clone(),
                                table: e.from_table.clone(),
                                column: e.from_col.clone(),
                                column_type: e.from_type.clone(),
                                via_schema: Some(parent_key.0.clone()),
                                via_table: Some(parent_key.1.clone()),
                                via_column: Some(e.to_col.clone()),
                                from_column: e.to_col.clone(),
                                constraint: e.constraint.clone(),
                                path_label,
                                est_rows,
                                count: None,
                                filter_op: "eq".to_string(),
                                filter_value: None,
                                previews: Vec::new(),
                            },
                            joins: next_joins,
                            where_col: parent_where_col.clone(),
                            where_type: parent_where_type.clone(),
                            path_tables: next_path,
                            can_expand_incoming: parent_depth + 1 < depth_limit,
                            can_expand_outgoing: parent_depth + 1 < depth_limit,
                        });
                        queue.push_back(items.len() - 1);
                    }
                }
            }
        }

        let trimmed_value = ref_value
            .as_deref()
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| s.to_string());

        let mut origin_summary: Option<String> = None;

        if let Some(ref val) = trimmed_value {
            let _ = client.batch_execute("SET statement_timeout = '1500'").await;

            if let Some(ref o_col) = effective_origin_col {
                let lbl_expr = pick_label_expr(origin_meta, "a0", o_col, o_col);
                let sum_sql = format!(
                    "SELECT {lbl_expr} FROM {} a0 WHERE a0.{} = CAST($1::text AS {}) LIMIT 1",
                    sql::qualified(&schema, &table),
                    sql::ident(o_col),
                    effective_origin_type
                );
                if let Ok(Ok(row)) = tokio::time::timeout(
                    Duration::from_millis(1200),
                    client.query_opt(&sum_sql, &[val]),
                )
                .await
                {
                    if let Some(r) = row {
                        let s: String = r.get(0);
                        if !s.trim().is_empty() {
                            origin_summary = Some(s.trim().to_string());
                        }
                    }
                }
            }

            let mut counts_by_id: HashMap<String, i64> = HashMap::new();
            for item in items.iter_mut() {
                if let Some(ref pid) = item.node.parent_id {
                    if counts_by_id.get(pid).copied().unwrap_or(0) <= 0 {
                        item.node.count = Some(0);
                        counts_by_id.insert(item.node.id.clone(), 0);
                        continue;
                    }
                }

                let target_idx = item.joins.len();
                let target_alias = format!("a{target_idx}");
                let target_key = (item.node.schema.clone(), item.node.table.clone());
                let target_meta = table_meta.get(&target_key);
                let pk_col = target_meta.and_then(|m| m.pk_col.clone());
                let pk_type = target_meta.and_then(|m| m.pk_type.clone());
                let pk_expr = pk_col
                    .as_ref()
                    .map(|p| format!("{target_alias}.{}::text", sql::ident(p)))
                    .unwrap_or_else(|| "NULL::text".to_string());
                let lbl_expr = pick_label_expr(
                    target_meta,
                    &target_alias,
                    &item.node.column,
                    &item.node.column,
                );

                let mut join_clauses = Vec::with_capacity(item.joins.len());
                for (j_i, step) in item.joins.iter().enumerate() {
                    let next_alias = format!("a{}", j_i + 1);
                    let prev_alias = format!("a{}", step.from_alias);
                    join_clauses.push(format!(
                        "JOIN {} {next_alias} ON {next_alias}.{} = {prev_alias}.{}",
                        sql::qualified(&step.to_schema, &step.to_table),
                        sql::ident(&step.to_col),
                        sql::ident(&step.from_col)
                    ));
                }

                let query_sql = format!(
                    "WITH matched AS MATERIALIZED (
                        SELECT DISTINCT ON ({target_alias}.tableoid, {target_alias}.ctid)
                            {target_alias}.{}::text AS mval,
                            {pk_expr} AS pkval,
                            {lbl_expr} AS lbl
                        FROM {} a0
                        {}
                        WHERE a0.{} = CAST($1::text AS {})
                        LIMIT 5001
                    )
                    SELECT
                        (SELECT count(*)::bigint FROM matched),
                        COALESCE((SELECT jsonb_agg(v)::text FROM (SELECT DISTINCT mval AS v FROM matched WHERE mval IS NOT NULL ORDER BY v LIMIT 100) _d), '[]'),
                        pkval,
                        lbl
                    FROM matched
                    LIMIT 6",
                    sql::ident(&item.node.column),
                    sql::qualified(&schema, &table),
                    join_clauses.join(" "),
                    sql::ident(&item.where_col),
                    item.where_type
                );

                match tokio::time::timeout(
                    Duration::from_millis(1600),
                    client.query(&query_sql, &[val]),
                )
                .await
                {
                    Ok(Ok(rows)) => {
                        if rows.is_empty() {
                            item.node.count = Some(0);
                            counts_by_id.insert(item.node.id.clone(), 0);
                        } else {
                            let cnt: i64 = rows[0].get(0);
                            let vals_json: String = rows[0].get(1);
                            let vals: Vec<String> = serde_json::from_str(&vals_json).unwrap_or_default();
                            if vals.len() == 1 {
                                item.node.filter_op = "eq".to_string();
                                item.node.filter_value = Some(vals[0].clone());
                            } else if !vals.is_empty() {
                                item.node.filter_op = "in".to_string();
                                item.node.filter_value = Some(vals_json);
                            }
                            let previews = rows
                                .into_iter()
                                .map(|r| {
                                    let pk_val: Option<String> = r.get(2);
                                    let raw_lbl: Option<String> = r.get(3);
                                    let trimmed_lbl = raw_lbl
                                        .unwrap_or_default()
                                        .trim()
                                        .to_string();
                                    let label = if !trimmed_lbl.is_empty() {
                                        trimmed_lbl
                                    } else if let Some(ref pv) = pk_val {
                                        format!("#{pv}")
                                    } else {
                                        item.node.table.clone()
                                    };
                                    RelationPreviewRow {
                                        label,
                                        pk_column: pk_col.clone(),
                                        pk_type: pk_type.clone(),
                                        pk_value: pk_val,
                                    }
                                })
                                .collect();
                            item.node.count = Some(cnt);
                            item.node.previews = previews;
                            counts_by_id.insert(item.node.id.clone(), cnt);
                        }
                    }
                    _ => {
                        item.node.count = None;
                        counts_by_id.insert(item.node.id.clone(), -1);
                    }
                }
            }

            let _ = client.batch_execute("RESET statement_timeout").await;
        }

        let nodes: Vec<RelationNode> = items.into_iter().map(|i| i.node).collect();
        Ok(RelationExploreResponse {
            origin_schema: schema,
            origin_table: table,
            origin_column: effective_origin_col,
            origin_value: trimmed_value,
            origin_summary,
            nodes,
        })
    }

    pub async fn completions(&self, session_id: Option<String>) -> Result<CompletionsResponse, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let col_rows = client
            .query(
                "SELECT CASE WHEN n.nspname = 'public' THEN c.relname ELSE n.nspname || '.' || c.relname END, a.attname \
                 FROM pg_class c \
                 JOIN pg_namespace n ON n.oid = c.relnamespace \
                 JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped \
                 WHERE n.nspname !~ '^pg_' AND n.nspname <> 'information_schema' \
                   AND c.relkind IN ('r','v','m','p','f') AND NOT c.relispartition \
                 ORDER BY n.nspname <> 'public', n.nspname, c.relname, a.attnum",
                &[],
            )
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;

        let mut tables: BTreeMap<String, Vec<String>> = BTreeMap::new();
        for r in col_rows {
            tables.entry(r.get(0)).or_default().push(r.get(1));
        }

        let fk_rows = client
            .query(
                "SELECT CASE WHEN n.nspname = 'public' THEN c.relname ELSE n.nspname || '.' || c.relname END, \
                        a.attname, \
                        CASE WHEN rn.nspname = 'public' THEN rc.relname ELSE rn.nspname || '.' || rc.relname END, \
                        ra.attname \
                 FROM pg_constraint k \
                 JOIN pg_class c ON c.oid = k.conrelid \
                 JOIN pg_namespace n ON n.oid = c.relnamespace \
                 JOIN pg_class rc ON rc.oid = k.confrelid \
                 JOIN pg_namespace rn ON rn.oid = rc.relnamespace \
                 JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = k.conkey[1] \
                 JOIN pg_attribute ra ON ra.attrelid = k.confrelid AND ra.attnum = k.confkey[1] \
                 WHERE k.contype = 'f' AND n.nspname !~ '^pg_' AND n.nspname <> 'information_schema' \
                   AND array_length(k.conkey, 1) = 1",
                &[],
            )
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;

        let foreign_keys = fk_rows
            .into_iter()
            .map(|r| SchemaFk {
                table: r.get(0),
                column: r.get(1),
                ref_table: r.get(2),
                ref_column: r.get(3),
            })
            .collect();

        Ok(CompletionsResponse { tables, foreign_keys })
    }

    pub async fn column_suggestions(
        &self,
        session_id: Option<String>,
        schema: String,
        table: String,
    ) -> Result<HashMap<String, Vec<String>>, ExplainedError> {
        let (_, client, _, th, ch) = self.session_parts(session_id.as_deref()).await?;
        let reg = "(quote_ident($1) || '.' || quote_ident($2))::regclass";

        let mut result: HashMap<String, Vec<String>> = HashMap::new();

        // 1) Valores nativos ENUM (pg_enum)
        let enum_rows = client
            .query(
                &format!(
                    "SELECT a.attname, e.enumlabel \
                     FROM pg_attribute a \
                     JOIN pg_type t ON t.oid = a.atttypid \
                     JOIN pg_enum e ON e.enumtypid = t.oid \
                     WHERE a.attrelid = {reg} AND a.attnum > 0 AND NOT a.attisdropped AND t.typtype = 'e' \
                     ORDER BY a.attname, e.enumsortorder"
                ),
                &[&schema, &table],
            )
            .await
            .map_err(|e| explain_pg_error(&e, None, &th, &ch))?;
        for r in enum_rows {
            result.entry(r.get(0)).or_default().push(r.get(1));
        }

        // 2) Literales simples de CHECK constraints (util incluso si la tabla esta vacia)
        let check_rows = client
            .query(
                &format!(
                    "SELECT a.attname, pg_get_constraintdef(c.oid) \
                     FROM pg_constraint c \
                     JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1] \
                     WHERE c.conrelid = {reg} AND c.contype = 'c' AND cardinality(c.conkey) = 1"
                ),
                &[&schema, &table],
            )
            .await
            .unwrap_or_default();
        for r in check_rows {
            let col_name: String = r.get(0);
            if result.contains_key(&col_name) {
                continue;
            }
            let def: String = r.get(1);
            if def.contains("ARRAY[") || def.to_ascii_uppercase().contains(" IN (") {
                let mut vals = Vec::new();
                let mut rest = def.as_str();
                while let Some(start) = rest.find('\'') {
                    rest = &rest[start + 1..];
                    let mut lit = String::new();
                    let mut chars = rest.char_indices();
                    let mut end_idx = None;
                    while let Some((i, ch_v)) = chars.next() {
                        if ch_v == '\'' {
                            if let Some((_, '\'')) = chars.clone().next() {
                                chars.next();
                                lit.push('\'');
                            } else {
                                end_idx = Some(i + 1);
                                break;
                            }
                        } else {
                            lit.push(ch_v);
                        }
                    }
                    if let Some(ei) = end_idx {
                        let trimmed = lit.trim();
                        if !trimmed.is_empty() && trimmed.len() <= 48 && !vals.contains(&trimmed.to_string()) {
                            vals.push(trimmed.to_string());
                        }
                        rest = &rest[ei..];
                    } else {
                        break;
                    }
                }
                if !vals.is_empty() && vals.len() <= 15 {
                    result.insert(col_name, vals);
                }
            }
        }

        // 3) Deteccion rapida de valores repetidos tipicos en columnas de texto
        let cand_rows = client
            .query(
                &format!(
                    "SELECT a.attname \
                     FROM pg_attribute a \
                     JOIN pg_type t ON t.oid = a.atttypid \
                     WHERE a.attrelid = {reg} \
                       AND a.attnum > 0 AND NOT a.attisdropped \
                       AND a.attgenerated = '' \
                       AND t.typname IN ('varchar', 'text', 'bpchar', 'citext', 'name') \
                       AND NOT EXISTS (SELECT 1 FROM pg_index i WHERE i.indrelid = a.attrelid AND i.indisprimary AND a.attnum = ANY(i.indkey)) \
                       AND NOT EXISTS (SELECT 1 FROM pg_constraint fk WHERE fk.conrelid = a.attrelid AND fk.contype = 'f' AND a.attnum = ANY(fk.conkey)) \
                     ORDER BY CASE WHEN a.atttypmod > 0 THEN 0 ELSE 1 END, a.attnum \
                     LIMIT 16"
                ),
                &[&schema, &table],
            )
            .await
            .unwrap_or_default();

        let candidates: Vec<String> = cand_rows
            .into_iter()
            .map(|r| r.get::<_, String>(0))
            .filter(|name| !result.contains_key(name))
            .collect();

        if !candidates.is_empty() {
            let select_list: Vec<String> = candidates
                .iter()
                .map(|c| format!("{}::text", sql::ident(c)))
                .collect();
            let sample_sql = format!(
                "SELECT {} FROM {} LIMIT 1200",
                select_list.join(", "),
                sql::qualified(&schema, &table)
            );
            let _ = client.batch_execute("SET statement_timeout = '900'").await;
            let sample_res = tokio::time::timeout(
                Duration::from_millis(1000),
                client.query(&sample_sql, &[]),
            )
            .await;
            let _ = client.batch_execute("RESET statement_timeout").await;

            if let Ok(Ok(rows)) = sample_res {
                let n_cols = candidates.len();
                let mut freqs: Vec<HashMap<String, usize>> = vec![HashMap::new(); n_cols];
                let mut disqualified: Vec<bool> = vec![false; n_cols];

                for r in rows {
                    for ci in 0..n_cols {
                        if disqualified[ci] {
                            continue;
                        }
                        if let Ok(Some(raw)) = r.try_get::<_, Option<String>>(ci) {
                            let v = raw.trim();
                            if v.is_empty() {
                                continue;
                            }
                            if v.len() > 48 || v.contains('\n') || v.contains('\r') || v.starts_with('{') || v.starts_with('[') {
                                disqualified[ci] = true;
                                continue;
                            }
                            if !freqs[ci].contains_key(v) && freqs[ci].len() >= 13 {
                                disqualified[ci] = true;
                                continue;
                            }
                            *freqs[ci].entry(v.to_string()).or_insert(0) += 1;
                        }
                    }
                }

                for (ci, col_name) in candidates.into_iter().enumerate() {
                    if disqualified[ci] {
                        continue;
                    }
                    let map = &freqs[ci];
                    let distinct = map.len();
                    if distinct == 0 || distinct > 12 {
                        continue;
                    }
                    let total: usize = map.values().sum();
                    let max_freq: usize = map.values().copied().max().unwrap_or(0);
                    if max_freq >= 2 && total >= distinct * 2 {
                        let mut sorted: Vec<(String, usize)> = map.iter().map(|(k, v)| (k.clone(), *v)).collect();
                        sorted.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
                        result.insert(col_name, sorted.into_iter().map(|(k, _)| k).collect());
                    }
                }
            }
        }

        Ok(result)
    }
}

async fn fetch_databases(client: &Client) -> Result<Vec<String>, ExplainedError> {
    let rows = client
        .query(
            "SELECT datname FROM pg_database \
             WHERE datallowconn AND NOT datistemplate AND has_database_privilege(datname, 'CONNECT') \
             ORDER BY datname",
            &[],
        )
        .await
        .map_err(|e| explain_pg_error(&e, None, &[], &[]))?;
    Ok(rows.into_iter().map(|r| r.get(0)).collect())
}

async fn fetch_schemas(client: &Client) -> Result<Vec<String>, ExplainedError> {
    let rows = client
        .query(
            "SELECT nspname FROM pg_namespace \
             WHERE nspname !~ '^pg_' AND nspname <> 'information_schema' \
             ORDER BY nspname <> 'public', nspname",
            &[],
        )
        .await
        .map_err(|e| explain_pg_error(&e, None, &[], &[]))?;
    Ok(rows.into_iter().map(|r| r.get(0)).collect())
}

async fn fetch_tables(client: &Client) -> Result<Vec<TableInfo>, ExplainedError> {
    let rows = client
        .query(
            "SELECT n.nspname, c.relname, c.relkind::text, \
                    GREATEST(c.reltuples, 0)::bigint, \
                    CASE WHEN c.relkind IN ('r','m','p') THEN GREATEST(c.relpages, 0)::bigint * 8192 ELSE 0 END::bigint, \
                    obj_description(c.oid, 'pg_class'), \
                    c.relispartition, \
                    pn.nspname, pc.relname, \
                    CASE WHEN c.relispartition THEN pg_get_expr(c.relpartbound, c.oid) END \
             FROM pg_class c \
             JOIN pg_namespace n ON n.oid = c.relnamespace \
             LEFT JOIN pg_inherits inh ON inh.inhrelid = c.oid AND c.relispartition \
             LEFT JOIN pg_class pc ON pc.oid = inh.inhparent \
             LEFT JOIN pg_namespace pn ON pn.oid = pc.relnamespace \
             WHERE n.nspname !~ '^pg_' AND n.nspname <> 'information_schema' \
               AND c.relkind IN ('r','v','m','p','f') \
             ORDER BY n.nspname <> 'public', n.nspname, c.relname",
            &[],
        )
        .await
        .map_err(|e| explain_pg_error(&e, None, &[], &[]))?;

    let mut parents: Vec<TableInfo> = Vec::new();
    let mut part_map: HashMap<(String, String), Vec<PartitionInfo>> = HashMap::new();

    for r in rows {
        let schema: String = r.get(0);
        let name: String = r.get(1);
        let code: String = r.get(2);
        let est_rows: i64 = r.get(3);
        let size_bytes: i64 = r.get(4);
        let comment: Option<String> = r.get(5);
        let is_part: bool = r.get(6);

        if is_part {
            let p_schema: Option<String> = r.get(7);
            let p_name: Option<String> = r.get(8);
            if let (Some(ps), Some(pn)) = (p_schema, p_name) {
                part_map.entry((ps, pn)).or_default().push(PartitionInfo {
                    schema,
                    name,
                    est_rows,
                    size_bytes,
                    bound: r.get(9),
                });
            }
        } else {
            let kind = match code.as_str() {
                "p" => "partitioned",
                "v" => "view",
                "m" => "matview",
                "f" => "foreign",
                _ => "table",
            };
            parents.push(TableInfo {
                schema,
                name,
                kind: kind.to_string(),
                est_rows,
                size_bytes,
                comment,
                partitions: Vec::new(),
            });
        }
    }

    for t in &mut parents {
        if let Some(parts) = part_map.remove(&(t.schema.clone(), t.name.clone())) {
            if t.kind == "partitioned" && t.est_rows == 0 {
                t.est_rows = parts.iter().map(|p| p.est_rows).sum();
            }
            if t.kind == "partitioned" && t.size_bytes == 0 {
                t.size_bytes = parts.iter().map(|p| p.size_bytes).sum();
            }
            t.partitions = parts;
        }
    }

    Ok(parents)
}
