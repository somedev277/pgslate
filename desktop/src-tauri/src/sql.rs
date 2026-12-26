use once_cell::sync::Lazy;
use regex::Regex;
use std::collections::HashSet;

use crate::models::{RowCellChange, RowFilter, RowKey};

static PLAIN_IDENT: Lazy<Regex> = Lazy::new(|| Regex::new(r"^[a-z_][a-z0-9_$]*$").unwrap());

pub static RESERVED: Lazy<HashSet<&'static str>> = Lazy::new(|| {
    [
        "all", "analyse", "analyze", "and", "any", "array", "as", "asc", "asymmetric", "both",
        "case", "cast", "check", "collate", "column", "constraint", "create", "current_catalog",
        "current_date", "current_role", "current_time", "current_timestamp", "current_user",
        "default", "deferrable", "desc", "distinct", "do", "else", "end", "except", "false",
        "fetch", "for", "foreign", "from", "grant", "group", "having", "in", "initially",
        "intersect", "into", "lateral", "leading", "limit", "localtime", "localtimestamp", "not",
        "null", "offset", "on", "only", "or", "order", "placing", "primary", "references",
        "returning", "select", "session_user", "some", "symmetric", "table", "then", "to",
        "trailing", "true", "union", "unique", "user", "using", "variadic", "when", "where",
        "window", "with", "authorization", "binary", "collation", "concurrently", "cross",
        "current_schema", "freeze", "full", "ilike", "inner", "is", "isnull", "join", "left",
        "like", "natural", "notnull", "outer", "overlaps", "right", "similar", "tablesample",
        "verbose",
    ]
    .into_iter()
    .collect()
});

pub fn ident(s: &str) -> String {
    if PLAIN_IDENT.is_match(s) && !RESERVED.contains(s) {
        s.to_string()
    } else {
        format!("\"{}\"", s.replace('"', "\"\""))
    }
}

pub fn table(schema: &str, name: &str) -> String {
    if schema == "public" {
        ident(name)
    } else {
        format!("{}.{}", ident(schema), ident(name))
    }
}

pub fn qualified(schema: &str, name: &str) -> String {
    format!("{}.{}", ident(schema), ident(name))
}

pub fn literal(v: Option<&str>) -> String {
    match v {
        None => "NULL".to_string(),
        Some(s) => format!("'{}'", s.replace('\'', "''")),
    }
}

pub fn is_numeric(ty: &str) -> bool {
    let t = ty.to_lowercase();
    t.starts_with("int")
        || matches!(
            t.as_str(),
            "integer" | "bigint" | "smallint" | "numeric" | "real" | "double precision" | "oid"
        )
        || t.starts_with("numeric")
        || t.starts_with("decimal")
}

fn escape_like(s: &str) -> String {
    s.replace('\\', "\\\\")
        .replace('%', "\\%")
        .replace('_', "\\_")
}

pub fn build_where(filters: &[RowFilter], start_idx: usize) -> (String, Vec<String>, String) {
    if filters.is_empty() {
        return (String::new(), Vec::new(), String::new());
    }
    let mut clauses = Vec::new();
    let mut previews = Vec::new();
    let mut params = Vec::new();
    let mut idx = start_idx;

    for f in filters {
        let col = ident(&f.column);
        let ty = f.r#type.trim();
        let preview_lit = if is_numeric(ty) && f.value.parse::<f64>().is_ok() {
            f.value.clone()
        } else {
            literal(Some(&f.value))
        };

        match f.op.as_str() {
            "eq" => {
                clauses.push(format!("{col} = CAST(${idx}::text AS {ty})"));
                previews.push(format!("{col} = {preview_lit}"));
                params.push(f.value.clone());
                idx += 1;
            }
            "ne" => {
                clauses.push(format!("{col} IS DISTINCT FROM CAST(${idx}::text AS {ty})"));
                previews.push(format!("{col} <> {preview_lit}"));
                params.push(f.value.clone());
                idx += 1;
            }
            "gt" => {
                clauses.push(format!("{col} > CAST(${idx}::text AS {ty})"));
                previews.push(format!("{col} > {preview_lit}"));
                params.push(f.value.clone());
                idx += 1;
            }
            "ge" => {
                clauses.push(format!("{col} >= CAST(${idx}::text AS {ty})"));
                previews.push(format!("{col} >= {preview_lit}"));
                params.push(f.value.clone());
                idx += 1;
            }
            "lt" => {
                clauses.push(format!("{col} < CAST(${idx}::text AS {ty})"));
                previews.push(format!("{col} < {preview_lit}"));
                params.push(f.value.clone());
                idx += 1;
            }
            "le" => {
                clauses.push(format!("{col} <= CAST(${idx}::text AS {ty})"));
                previews.push(format!("{col} <= {preview_lit}"));
                params.push(f.value.clone());
                idx += 1;
            }
            "contains" => {
                clauses.push(format!("{col}::text ILIKE ${idx}"));
                previews.push(format!("{col}::text ILIKE {}", literal(Some(&format!("%{}%", f.value)))));
                params.push(format!("%{}%", escape_like(&f.value)));
                idx += 1;
            }
            "starts_with" => {
                clauses.push(format!("{col}::text ILIKE ${idx}"));
                previews.push(format!("{col}::text ILIKE {}", literal(Some(&format!("{}%", f.value)))));
                params.push(format!("{}%", escape_like(&f.value)));
                idx += 1;
            }
            "is_null" => {
                clauses.push(format!("{col} IS NULL"));
                previews.push(format!("{col} IS NULL"));
            }
            "not_null" => {
                clauses.push(format!("{col} IS NOT NULL"));
                previews.push(format!("{col} IS NOT NULL"));
            }
            "in" => {
                let items: Vec<String> = serde_json::from_str::<Vec<String>>(&f.value)
                    .unwrap_or_else(|_| {
                        f.value
                            .split(',')
                            .map(|s| s.trim().to_string())
                            .filter(|s| !s.is_empty())
                            .collect()
                    });
                if items.is_empty() {
                    clauses.push("1 = 0".to_string());
                    previews.push(format!("{col} IN ()"));
                } else if items.len() == 1 {
                    let v = &items[0];
                    let one_lit = if is_numeric(ty) && v.parse::<f64>().is_ok() {
                        v.clone()
                    } else {
                        literal(Some(v))
                    };
                    clauses.push(format!("{col} = CAST(${idx}::text AS {ty})"));
                    previews.push(format!("{col} = {one_lit}"));
                    params.push(v.clone());
                    idx += 1;
                } else {
                    let json = serde_json::to_string(&items).unwrap_or_else(|_| "[]".to_string());
                    let shown: Vec<String> = items
                        .iter()
                        .take(5)
                        .map(|v| {
                            if is_numeric(ty) && v.parse::<f64>().is_ok() {
                                v.clone()
                            } else {
                                literal(Some(v))
                            }
                        })
                        .collect();
                    let extra = if items.len() > 5 {
                        format!(", … +{}", items.len() - 5)
                    } else {
                        String::new()
                    };
                    clauses.push(format!(
                        "{col} = ANY(ARRAY(SELECT CAST(e AS {ty}) FROM jsonb_array_elements_text(CAST(${idx}::text AS jsonb)) AS _t(e)))"
                    ));
                    previews.push(format!("{col} IN ({}{extra})", shown.join(", ")));
                    params.push(json);
                    idx += 1;
                }
            }
            _ => {}
        }
    }

    if clauses.is_empty() {
        (String::new(), Vec::new(), String::new())
    } else {
        (
            format!(" WHERE {}", clauses.join(" AND ")),
            params,
            format!(" WHERE {}", previews.join(" AND ")),
        )
    }
}

pub fn build_key_where(key: &RowKey, start_idx: usize) -> (String, Vec<Option<String>>) {
    if let Some(ref ctid) = key.ctid {
        return (format!("ctid = CAST(${start_idx}::text AS tid)"), vec![Some(ctid.clone())]);
    }
    let mut parts = Vec::new();
    let mut params = Vec::new();
    let mut idx = start_idx;
    for c in &key.cols {
        if c.value.is_none() {
            parts.push(format!("{} IS NULL", ident(&c.column)));
        } else {
            parts.push(format!("{} = CAST(${idx}::text AS {})", ident(&c.column), c.r#type));
            params.push(c.value.clone());
            idx += 1;
        }
    }
    (parts.join(" AND "), params)
}

pub fn build_update_sql(
    schema: &str,
    tbl: &str,
    changes: &[RowCellChange],
    key: &RowKey,
) -> (String, Vec<Option<String>>) {
    let mut sets = Vec::new();
    let mut params: Vec<Option<String>> = Vec::new();
    let mut idx = 1usize;

    for ch in changes {
        if ch.value.is_none() {
            sets.push(format!("{} = NULL", ident(&ch.column)));
        } else {
            sets.push(format!("{} = CAST(${idx}::text AS {})", ident(&ch.column), ch.r#type));
            params.push(ch.value.clone());
            idx += 1;
        }
    }

    let (where_sql, where_params) = build_key_where(key, idx);
    params.extend(where_params);
    (
        format!(
            "UPDATE {} SET {} WHERE {}",
            qualified(schema, tbl),
            sets.join(", "),
            where_sql
        ),
        params,
    )
}

pub fn build_insert_sql(
    schema: &str,
    tbl: &str,
    values: &[RowCellChange],
) -> (String, Vec<Option<String>>) {
    if values.is_empty() {
        return (
            format!("INSERT INTO {} DEFAULT VALUES", qualified(schema, tbl)),
            Vec::new(),
        );
    }
    let mut cols = Vec::new();
    let mut placeholders = Vec::new();
    let mut params = Vec::new();
    let mut idx = 1usize;

    for v in values {
        cols.push(ident(&v.column));
        if v.value.is_none() {
            placeholders.push("NULL".to_string());
        } else {
            placeholders.push(format!("CAST(${idx}::text AS {})", v.r#type));
            params.push(v.value.clone());
            idx += 1;
        }
    }

    (
        format!(
            "INSERT INTO {} ({}) VALUES ({})",
            qualified(schema, tbl),
            cols.join(", "),
            placeholders.join(", ")
        ),
        params,
    )
}

pub fn build_delete_sql(schema: &str, tbl: &str, key: &RowKey) -> (String, Vec<Option<String>>) {
    let (where_sql, params) = build_key_where(key, 1);
    (
        format!("DELETE FROM {} WHERE {}", qualified(schema, tbl), where_sql),
        params,
    )
}
