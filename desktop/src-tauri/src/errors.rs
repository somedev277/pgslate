use once_cell::sync::Lazy;
use regex::Regex;
use std::sync::atomic::{AtomicBool, Ordering};

use crate::models::ExplainedError;
use crate::sql::RESERVED;

static LANG_EN: AtomicBool = AtomicBool::new(true);

pub fn set_language(lang: &str) {
    LANG_EN.store(!lang.eq_ignore_ascii_case("es"), Ordering::Relaxed);
}

#[inline]
pub fn is_en() -> bool {
    LANG_EN.load(Ordering::Relaxed)
}

#[inline]
fn tr(es: &str, en: &str) -> String {
    if is_en() {
        en.to_string()
    } else {
        es.to_string()
    }
}

static NEAR_RX: Lazy<Regex> =
    Lazy::new(|| Regex::new(r#"at or near "(.*)"|cerca de «(.*)»"#).unwrap());
static QUOTED_RX: Lazy<Regex> =
    Lazy::new(|| Regex::new(r#""([^"]+)"|«([^»]+)»"#).unwrap());
static KEY_RX: Lazy<Regex> = Lazy::new(|| Regex::new(r"\((.+?)\)=\((.*)\)").unwrap());
static LIMIT_RX: Lazy<Regex> = Lazy::new(|| Regex::new(r"\((\d+)\)").unwrap());
static TYPE_RX: Lazy<Regex> =
    Lazy::new(|| Regex::new(r"type (\w[\w ]*?):|tipo (\w[\w ]*?):").unwrap());

pub fn explain_pg_error(
    err: &tokio_postgres::Error,
    sql: Option<&str>,
    table_hints: &[String],
    column_hints: &[String],
) -> ExplainedError {
    if let Some(db) = err.as_db_error() {
        return from_db_error(db, sql, table_hints, column_hints);
    }

    let raw = err.to_string();
    let lower = raw.to_lowercase();

    if lower.contains("dns") || lower.contains("failed to lookup") || lower.contains("no such host") {
        return ExplainedError {
            title: tr("No se encontró el servidor", "Server not found"),
            explanation: tr(
                "El nombre del servidor no existe o no se pudo resolver.",
                "The server hostname does not exist or could not be resolved.",
            ),
            fix: Some(tr(
                "Revisa que el host esté bien escrito y que tengas conexión a la red.",
                "Check that the host is spelled correctly and you have network access.",
            )),
            code: None,
            position: None,
            facts: vec![],
            suggestion: None,
            original: raw,
            connection_lost: true,
        };
    }

    if lower.contains("connection refused") || lower.contains("actively refused") {
        return ExplainedError {
            title: tr("El servidor rechazó la conexión", "Connection refused"),
            explanation: tr(
                "Se llegó a la máquina pero nadie está escuchando en ese puerto, o un firewall lo bloquea.",
                "The host was reached, but nothing is listening on that port or a firewall is blocking it.",
            ),
            fix: Some(tr(
                "Revisa el puerto (normalmente 5432), que Postgres esté encendido y que acepte conexiones externas (listen_addresses y pg_hba.conf).",
                "Verify the port (usually 5432), that PostgreSQL is running, and that it accepts remote connections (listen_addresses and pg_hba.conf).",
            )),
            code: None,
            position: None,
            facts: vec![],
            suggestion: None,
            original: raw,
            connection_lost: true,
        };
    }

    if lower.contains("timed out") || lower.contains("timeout") {
        return ExplainedError {
            title: tr("El servidor no respondió a tiempo", "Connection timed out"),
            explanation: tr(
                "Pasaron más de 10 segundos sin respuesta del servidor.",
                "More than 10 seconds passed without a response from the server.",
            ),
            fix: Some(tr(
                "Puede ser una red lenta, un firewall que descarta paquetes o una IP equivocada.",
                "This may be caused by a slow network, a firewall dropping packets, or an incorrect IP address.",
            )),
            code: None,
            position: None,
            facts: vec![],
            suggestion: None,
            original: raw,
            connection_lost: true,
        };
    }

    if lower.contains("tls") || lower.contains("ssl") {
        return ExplainedError {
            title: "Error de conexión SSL".into(),
            explanation: "El servidor no aceptó el cifrado SSL solicitado o el intercambio TLS falló.".into(),
            fix: Some("Desactiva «Usar SSL» en la conexión, o habilita ssl = on en el servidor.".into()),
            code: None,
            position: None,
            facts: vec![],
            suggestion: None,
            original: raw,
            connection_lost: false,
        };
    }

    if err.is_closed() || lower.contains("connection closed") || lower.contains("broken pipe") {
        return ExplainedError {
            title: "Se perdió la conexión".into(),
            explanation: "La conexión con el servidor se cortó (red, servidor reiniciado o tiempo de espera).".into(),
            fix: Some("Vuelve a intentarlo: puedes reconectar desde la barra superior.".into()),
            code: None,
            position: None,
            facts: vec![],
            suggestion: None,
            original: raw,
            connection_lost: true,
        };
    }

    ExplainedError {
        title: "Error al comunicarse con Postgres".into(),
        explanation: raw.clone(),
        fix: None,
        code: None,
        position: None,
        facts: vec![],
        suggestion: None,
        original: raw,
        connection_lost: false,
    }
}

pub fn explain_message(title: &str, msg: &str) -> ExplainedError {
    ExplainedError {
        title: title.to_string(),
        explanation: msg.to_string(),
        fix: None,
        code: None,
        position: None,
        facts: vec![],
        suggestion: None,
        original: msg.to_string(),
        connection_lost: false,
    }
}

fn from_db_error(
    db: &tokio_postgres::error::DbError,
    sql: Option<&str>,
    table_hints: &[String],
    column_hints: &[String],
) -> ExplainedError {
    let code = db.code().code().to_string();
    let msg = db.message().to_string();
    let detail = db.detail().map(|s| s.to_string());
    let hint = db.hint().map(|s| s.to_string());
    let pos = db.position().and_then(|p| match p {
        tokio_postgres::error::ErrorPosition::Original(n) if *n > 0 => Some((*n - 1) as usize),
        _ => None,
    });

    let quoted: Vec<String> = QUOTED_RX
        .captures_iter(&msg)
        .filter_map(|c| c.get(1).or_else(|| c.get(2)).map(|m| m.as_str().to_string()))
        .collect();
    let first = quoted.first().cloned();

    let mut facts: Vec<(String, String)> = Vec::new();
    if let Some(s) = db.schema() {
        facts.push(("Esquema".into(), s.into()));
    }
    if let Some(t) = db.table() {
        facts.push(("Tabla".into(), t.into()));
    }
    if let Some(c) = db.column() {
        facts.push(("Columna".into(), c.into()));
    }
    if let Some(c) = db.constraint() {
        facts.push(("Restricción".into(), c.into()));
    }
    if let Some(d) = db.datatype() {
        facts.push(("Tipo".into(), d.into()));
    }
    if let Some(ref det) = detail {
        if let Some(k) = KEY_RX.captures(det) {
            facts.push(("Valor".into(), format!("{} = {}", &k[1], &k[2])));
        }
    }

    let near = NEAR_RX
        .captures(&msg)
        .and_then(|c| c.get(1).or_else(|| c.get(2)).map(|m| m.as_str().to_string()))
        .or_else(|| {
            pos.and_then(|p| {
                sql.and_then(|s| {
                    let tail: String = s.chars().skip(p).take_while(|ch| !ch.is_whitespace()).take(24).collect();
                    if tail.is_empty() { None } else { Some(tail) }
                })
            })
        });

    let mut original_parts = vec![msg.clone()];
    if let Some(ref d) = detail {
        original_parts.push(format!("Detalle: {d}"));
    }
    if let Some(ref h) = hint {
        original_parts.push(format!("Pista: {h}"));
    }
    let original = original_parts.join("\n");

    let make = |title: String, explanation: String, fix: Option<String>, suggestion: Option<String>| {
        ExplainedError {
            title,
            explanation,
            fix: fix.or_else(|| hint.as_ref().map(|h| format!("Pista del servidor: {h}"))),
            code: Some(code.clone()),
            position: pos,
            facts: facts.clone(),
            suggestion,
            original: original.clone(),
            connection_lost: false,
        }
    };

    match code.as_str() {
        "42601" => {
            let empty_near = near.as_deref().unwrap_or("").is_empty() || msg.contains("end of input");
            make(
                if empty_near {
                    "La consulta está incompleta".into()
                } else {
                    format!("Error de sintaxis cerca de «{}»", near.as_deref().unwrap_or(""))
                },
                if empty_near {
                    "La consulta terminó antes de tiempo: falta algo al final.".into()
                } else {
                    format!(
                        "Postgres no esperaba «{}» en ese lugar. El marcador señala dónde se detuvo.",
                        near.as_deref().unwrap_or("")
                    )
                },
                Some(syntax_fix(near.as_deref(), sql)),
                None,
            )
        }
        "42P01" => {
            let name = first.clone().or_else(|| db.table().map(|s| s.to_string())).unwrap_or_else(|| "?".into());
            let clean = name.rsplit('.').next().unwrap_or(&name);
            let sug = similar(clean, table_hints);
            make(
                format!("La tabla «{name}» no existe"),
                "No hay ninguna tabla o vista con ese nombre en los esquemas que se están buscando.".into(),
                case_fix(clean, sug.as_deref()).or_else(|| {
                    Some("Revisa el nombre y el esquema. Si está en otro esquema, escríbelo así: esquema.tabla.".into())
                }),
                sug.map(|s| format!("¿Quisiste decir «{s}»?")),
            )
        }
        "42703" => {
            let name = first
                .as_deref()
                .and_then(|s| s.rsplit('.').next())
                .map(|s| s.to_string())
                .or_else(|| db.column().map(|s| s.to_string()))
                .unwrap_or_else(|| "?".into());
            let sug = similar(&name, column_hints);
            let double_quoted = sql.map(|s| s.contains(&format!("\"{name}\""))).unwrap_or(false);
            let fix = if double_quoted && sug.is_none() {
                Some(format!("Si querías escribir un texto, usa comillas simples: '{name}'. Las comillas dobles son solo para nombres de columnas y tablas."))
            } else {
                case_fix(&name, sug.as_deref()).or_else(|| {
                    Some("Revisa cómo se llama la columna en la pestaña Estructura.".into())
                })
            };
            make(
                format!("La columna «{name}» no existe"),
                "La tabla que usas no tiene una columna con ese nombre.".into(),
                fix,
                sug.map(|s| format!("¿Quisiste decir «{s}»?")),
            )
        }
        "42804" => make(
            "Los tipos de datos no coinciden".into(),
            "Un valor es de un tipo distinto al que espera la columna o la expresión.".into(),
            Some("Convierte el valor con CAST(valor AS tipo) o valor::tipo.".into()),
            None,
        ),
        "22P02" => {
            let val = quoted.last().map(|s| format!("«{s}» ")).unwrap_or_default();
            let ty = TYPE_RX
                .captures(&msg)
                .and_then(|c| c.get(1).or_else(|| c.get(2)).map(|m| spanish_type(m.as_str())))
                .unwrap_or_else(|| "el tipo de la columna".into());
            make(
                "Valor con formato incorrecto".into(),
                format!("El valor {val}no se puede convertir a {ty}."),
                Some("Escribe un valor válido para ese tipo (por ejemplo, solo dígitos para un entero, true o false para sí/no).".into()),
                None,
            )
        }
        "23505" => {
            let exp = detail
                .as_deref()
                .and_then(|d| KEY_RX.captures(d))
                .map(|k| format!("Ya hay una fila con {} = {}, y esa columna no acepta repetidos.", &k[1], &k[2]))
                .unwrap_or_else(|| "Se repetiría un valor en una columna que debe ser única.".into());
            make(
                "Ese valor ya existe".into(),
                exp,
                Some("Usa otro valor, o edita la fila que ya existe en lugar de insertar una nueva.".into()),
                None,
            )
        }
        "23503" => {
            let det = detail.as_deref().unwrap_or("");
            let referenced = det.contains("is still referenced") || det.contains("todavía es referida");
            if referenced {
                make(
                    "Otras filas dependen de esta".into(),
                    "No se puede borrar o cambiar porque otra tabla tiene filas que apuntan a este registro.".into(),
                    Some("Borra o cambia primero esas filas, o define la llave foránea con ON DELETE CASCADE.".into()),
                    None,
                )
            } else {
                make(
                    "El registro relacionado no existe".into(),
                    "El valor no existe en la tabla referenciada por la llave foránea.".into(),
                    Some("Crea primero el registro relacionado o usa un valor que sí exista.".into()),
                    None,
                )
            }
        }
        "23502" => make(
            "Falta un valor obligatorio".into(),
            format!(
                "La columna «{}» no acepta valores vacíos (NULL).",
                db.column().or(first.as_deref()).unwrap_or("?")
            ),
            Some("Escribe un valor para esa columna, o dale un valor por defecto en Estructura.".into()),
            None,
        ),
        "23514" => make(
            "El valor no pasa una validación".into(),
            format!("La restricción «{}» rechazó la fila.", db.constraint().unwrap_or("?")),
            Some("Revisa la regla de la restricción en la pestaña Estructura y ajusta el valor.".into()),
            None,
        ),
        "22001" => {
            let lim = LIMIT_RX
                .captures(&msg)
                .map(|c| c[1].to_string())
                .unwrap_or_else(|| "caracteres".into());
            make(
                "El texto es demasiado largo".into(),
                format!("El valor no cabe: la columna tiene un límite de {lim}."),
                Some("Acorta el texto o cambia la columna a un tipo más grande (por ejemplo text).".into()),
                None,
            )
        }
        "22003" => make(
            "Número fuera de rango".into(),
            "El número es demasiado grande (o pequeño) para el tipo de la columna.".into(),
            Some("Usa un tipo más amplio, como bigint o numeric.".into()),
            None,
        ),
        "22007" | "22008" => make(
            "Fecha u hora inválida".into(),
            "No se pudo interpretar el valor como fecha u hora.".into(),
            Some("Usa el formato aaaa-mm-dd (por ejemplo 2026-12-03) y hh:mm:ss para la hora.".into()),
            None,
        ),
        "22012" => make(
            "División entre cero".into(),
            "Una expresión intentó dividir entre cero.".into(),
            Some("Usa NULLIF(divisor, 0) para evitarlo.".into()),
            None,
        ),
        "42501" => make(
            "No tienes permiso".into(),
            "El usuario de esta conexión no tiene permiso para hacer esa operación.".into(),
            Some("Pide al dueño de la base un GRANT, o conéctate con un usuario que tenga permisos.".into()),
            None,
        ),
        "28P01" => make(
            "Contraseña incorrecta".into(),
            format!("El servidor rechazó la contraseña del usuario «{}».", first.as_deref().unwrap_or("?")),
            Some("Revisa usuario y contraseña en la conexión.".into()),
            None,
        ),
        "28000" => make(
            "Acceso no autorizado".into(),
            "El servidor no permite que este usuario entre desde tu dirección.".into(),
            Some("Agrega una regla en pg_hba.conf para tu IP, usuario y base, y recarga Postgres.".into()),
            None,
        ),
        "3D000" => make(
            "La base de datos no existe".into(),
            format!("No hay una base llamada «{}» en este servidor.", first.as_deref().unwrap_or("?")),
            Some("Revisa el nombre de la base en la conexión.".into()),
            None,
        ),
        "57014" => make(
            "Consulta cancelada".into(),
            "La consulta se detuvo antes de terminar.".into(),
            None,
            None,
        ),
        "42P07" => make(
            "Esa tabla ya existe".into(),
            format!("Ya hay una tabla o índice llamado «{}».", first.as_deref().unwrap_or("?")),
            Some("Elige otro nombre o usa IF NOT EXISTS.".into()),
            None,
        ),
        "2BP01" => make(
            "Hay objetos que dependen de esto".into(),
            "No se puede borrar porque otros objetos (vistas, llaves foráneas) lo usan.".into(),
            Some("Borra primero lo que depende, o agrega CASCADE con cuidado.".into()),
            None,
        ),
        _ => {
            let class = &code[..code.len().min(2)];
            let (t, f) = match class {
                "22" => ("Dato inválido", Some("Revisa que el valor tenga el formato del tipo de la columna.")),
                "23" => ("Se violó una restricción", None),
                "42" => ("Error en la consulta", Some("Revisa nombres, tipos y sintaxis.")),
                "08" => ("Problema de conexión", None),
                "53" => ("Al servidor le faltan recursos", None),
                _ => ("Error de Postgres", None),
            };
            make(t.into(), msg, f.map(|s| s.into()), None)
        }
    }
}

fn spanish_type(t: &str) -> String {
    match t.to_lowercase().as_str() {
        "timestamp with time zone" | "timestamptz" | "timestamp without time zone" | "timestamp" => {
            "fecha y hora".into()
        }
        "text" | "character varying" | "varchar" => "texto".into(),
        "integer" | "int4" => "número entero".into(),
        "bigint" | "int8" => "número entero grande".into(),
        "smallint" | "int2" => "número entero pequeño".into(),
        "numeric" => "número decimal".into(),
        "boolean" | "bool" => "sí/no (boolean)".into(),
        "date" => "fecha".into(),
        "uuid" => "uuid".into(),
        "json" | "jsonb" => "JSON".into(),
        other => other.into(),
    }
}

fn syntax_fix(near: Option<&str>, sql: Option<&str>) -> String {
    let n = near.unwrap_or("").to_lowercase();
    if n.is_empty() {
        "Revisa que no falte cerrar un paréntesis o una comilla, ni la última parte de la instrucción.".into()
    } else if n == "from" {
        "Puede sobrar una coma justo antes de FROM, o faltar la lista de columnas después de SELECT.".into()
    } else if n == "where" {
        "Revisa lo que va antes del WHERE: quizá falta el nombre de la tabla o sobra una coma.".into()
    } else if n == ")" {
        "Puede sobrar una coma antes de «)» o faltar un valor.".into()
    } else if n == "," {
        "Puede haber dos comas seguidas o faltar algo entre ellas.".into()
    } else if RESERVED.contains(n.as_str()) {
        format!("«{}» es una palabra reservada. Si es el nombre de una columna o tabla, escríbelo entre comillas dobles: \"{}\".", near.unwrap_or(""), near.unwrap_or(""))
    } else if sql.map(|s| s.chars().filter(|c| *c == '\'').count() % 2 == 1).unwrap_or(false) {
        "Hay una comilla simple sin cerrar.".into()
    } else {
        "Revisa comas, comillas y paréntesis justo antes del marcador.".into()
    }
}

fn case_fix(name: &str, suggestion: Option<&str>) -> Option<String> {
    let s = suggestion?;
    if s.to_lowercase() == name.to_lowercase() && s != name {
        Some(format!("El nombre real lleva mayúsculas. Escríbelo entre comillas dobles: \"{s}\"."))
    } else {
        None
    }
}

fn similar(name: &str, pool: &[String]) -> Option<String> {
    if pool.is_empty() {
        return None;
    }
    let target = name.to_lowercase();
    if let Some(exact) = pool.iter().find(|p| p.to_lowercase() == target && p.as_str() != name) {
        return Some(exact.clone());
    }
    let mut best: Option<(&String, usize)> = None;
    for candidate in pool {
        if candidate == name {
            continue;
        }
        let d = lev(&candidate.to_lowercase(), &target);
        if best.map(|(_, bd)| d < bd).unwrap_or(true) {
            best = Some((candidate, d));
        }
    }
    let max_d = 2usize.max(target.len() / 3);
    best.and_then(|(s, d)| if d <= max_d { Some(s.clone()) } else { None })
}

fn lev(a: &str, b: &str) -> usize {
    let a: Vec<char> = a.chars().collect();
    let b: Vec<char> = b.chars().collect();
    let mut dp: Vec<usize> = (0..=b.len()).collect();
    for i in 1..=a.len() {
        let mut prev = dp[0];
        dp[0] = i;
        for j in 1..=b.len() {
            let tmp = dp[j];
            let cost = if a[i - 1] == b[j - 1] { 0 } else { 1 };
            dp[j] = (dp[j] + 1).min(dp[j - 1] + 1).min(prev + cost);
            prev = tmp;
        }
    }
    dp[b.len()]
}
