import { useEffect, useMemo, useRef, useState } from "react";
import { Bookmark, Download, Play, Square, Trash2 } from "lucide-react";
import type { ExplainedError, OpenSession, QueryResult } from "../types";
import { api, normalizeError, type CompletionsResponse } from "../api";
import { DataGrid } from "../components/DataGrid";
import { ErrorCard } from "../components/ErrorCard";
import { PgsSelect } from "../components/PgsSelect";
import { useI18n } from "../i18n";

const SQL_KEYWORDS = [
  "SELECT", "FROM", "WHERE", "ORDER BY", "GROUP BY", "LIMIT", "OFFSET",
  "INSERT INTO", "VALUES", "UPDATE", "SET", "DELETE FROM",
  "INNER JOIN", "LEFT JOIN", "ON", "AND", "OR", "NOT", "IS NULL", "IS NOT NULL",
  "COUNT(*)", "DISTINCT", "RETURNING", "CREATE TABLE", "ALTER TABLE",
];

interface Props {
  sql: string;
  onChangeSql: (sql: string) => void;
  sessions: OpenSession[];
  selectedSessionId: string | null;
  onSelectSession: (sessionId: string) => void;
  completions: CompletionsResponse | null;
  runSignal?: number;
  onSaveQuery: (name: string, sql: string) => Promise<void>;
  onToast: (msg: string) => void;
}

export function SqlEditorView({
  sql,
  onChangeSql,
  sessions,
  selectedSessionId,
  onSelectSession,
  completions,
  runSignal = 0,
  onSaveQuery,
  onToast,
}: Props) {
  const { tr } = useI18n();
  const [running, setRunning] = useState(false);
  const [result, setResult] = useState<QueryResult | null>(null);
  const [error, setError] = useState<ExplainedError | null>(null);
  const [cursor, setCursor] = useState(0);
  const [acIndex, setAcIndex] = useState(0);
  const [acOpen, setAcOpen] = useState(false);
  const [savingOpen, setSavingOpen] = useState(false);
  const [queryName, setQueryName] = useState("");
  const taRef = useRef<HTMLTextAreaElement>(null);

  const currentWord = useMemo(() => {
    const left = sql.slice(0, cursor);
    const match = left.match(/([a-zA-Z0-9_."]+)$/);
    return match ? match[1] : "";
  }, [sql, cursor]);

  const suggestions = useMemo(() => {
    const q = currentWord.toLowerCase();
    if (!q || q.length < 2) return [];
    const items: { label: string; kind: string }[] = [];
    if (completions) {
      for (const tbl of Object.keys(completions.tables)) {
        if (tbl.toLowerCase().includes(q)) items.push({ label: tbl, kind: tr("tabla", "table") });
        for (const col of completions.tables[tbl]) {
          if (col.toLowerCase().includes(q) && !items.some((x) => x.label === col)) {
            items.push({ label: col, kind: tr("columna", "column") });
          }
        }
      }
    }
    for (const kw of SQL_KEYWORDS) {
      if (kw.toLowerCase().startsWith(q)) items.push({ label: kw, kind: "SQL" });
    }
    return items.slice(0, 10);
  }, [currentWord, completions]);

  const applySuggestion = (label: string) => {
    const start = cursor - currentWord.length;
    const next = sql.slice(0, start) + label + sql.slice(cursor);
    onChangeSql(next);
    setAcOpen(false);
    requestAnimationFrame(() => {
      if (taRef.current) {
        const pos = start + label.length;
        taRef.current.focus();
        taRef.current.setSelectionRange(pos, pos);
        setCursor(pos);
      }
    });
  };

  const connected = sessions.length > 0 && Boolean(selectedSessionId);

  const handleRun = async () => {
    if (!connected || !selectedSessionId) {
      onToast(tr("Conéctate primero a un servidor", "Connect to a server first"));
      return;
    }
    const ta = taRef.current;
    const selected = ta && ta.selectionStart !== ta.selectionEnd
      ? sql.slice(ta.selectionStart, ta.selectionEnd).trim()
      : sql.trim();
    if (!selected) return;

    setRunning(true);
    setError(null);
    setAcOpen(false);
    try {
      const res = await api.executeSql(selected, selectedSessionId);
      setResult(res);
    } catch (e) {
      setError(normalizeError(e));
    } finally {
      setRunning(false);
    }
  };

  const handleRunRef = useRef(handleRun);
  handleRunRef.current = handleRun;
  const lastRunSignalRef = useRef(runSignal);
  useEffect(() => {
    if (runSignal > 0 && runSignal !== lastRunSignalRef.current) {
      lastRunSignalRef.current = runSignal;
      void handleRunRef.current();
    }
  }, [runSignal]);

  const handleCancel = async () => {
    if (!selectedSessionId) return;
    await api.cancelQuery(selectedSessionId);
    onToast(tr("Cancelando consulta...", "Canceling query..."));
  };

  const handleExport = async () => {
    if (!result || result.columns.length === 0) return;
    const saved = await api.exportCsv(
      "consulta.csv",
      result.columns.map((c) => c.name),
      result.rows,
    );
    if (saved) onToast(tr("Resultado exportado a CSV", "Result exported to CSV"));
  };

  const handleSave = async () => {
    if (!queryName.trim() || !sql.trim()) return;
    await onSaveQuery(queryName.trim(), sql.trim());
    setQueryName("");
    setSavingOpen(false);
    onToast(tr("Consulta guardada", "Query saved"));
  };

  return (
    <div className="sql-split">
      <div className="toolbar">
        <div className="toolbar-group">
          {running ? (
            <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-danger" onClick={() => void handleCancel()}>
              <Square size={13} />
              <span>{tr("Cancelar", "Cancel")}</span>
            </button>
          ) : (
            <button
              type="button"
              className="pgs-btn pgs-btn-sm pgs-btn-primary"
              onClick={() => void handleRun()}
              disabled={!sql.trim()}
            >
              <Play size={14} />
              <span>{tr("Ejecutar", "Run")}</span>
              <span className="pgs-kbd" style={{ background: "rgba(4,38,27,0.18)", borderColor: "rgba(4,38,27,0.28)", color: "#04261b" }}>
                Ctrl+Enter
              </span>
            </button>
          )}
          <button
            type="button"
            className="pgs-btn pgs-btn-sm"
            onClick={() => setSavingOpen(true)}
            disabled={!sql.trim()}
          >
            <Bookmark size={14} />
            <span>{tr("Guardar", "Save")}</span>
          </button>
          <button
            type="button"
            className="pgs-btn pgs-btn-sm pgs-btn-ghost"
            onClick={() => {
              onChangeSql("");
              setResult(null);
              setError(null);
            }}
            disabled={!sql}
          >
            <Trash2 size={14} />
            <span>{tr("Limpiar", "Clear")}</span>
          </button>
          {sessions.length > 0 && (
            <PgsSelect
              mono
              style={{ height: 30, fontSize: 12, width: 220 }}
              menuMinWidth={240}
              value={selectedSessionId ?? ""}
              options={sessions.map((s) => ({
                value: s.sessionId,
                label: s.profile.name || s.profile.host,
                hint: s.currentDb,
              }))}
              onChange={onSelectSession}
              title={tr("Conexión y base de datos donde se ejecutará esta pestaña SQL", "Connection and database where this SQL tab runs")}
            />
          )}
        </div>

        <div className="toolbar-group">
          {result && (
            <>
              <span className="pgs-chip pgs-chip-accent pgs-mono">
                {result.columns.length > 0
                  ? `${result.rows.length}${result.truncated ? "+" : ""} ${tr("filas", "rows")}`
                  : tr(`${result.updateCount} filas afectadas`, `${result.updateCount} rows affected`)}
              </span>
              <span className="pgs-chip pgs-mono">{result.millis} ms</span>
              {result.columns.length > 0 && (
                <button type="button" className="pgs-btn pgs-btn-sm" onClick={() => void handleExport()}>
                  <Download size={14} />
                  <span>CSV</span>
                </button>
              )}
            </>
          )}
        </div>
      </div>

      <div className="sql-editor-pane">
        <textarea
          ref={taRef}
          className="sql-textarea"
          spellCheck={false}
          placeholder={tr(
            "Escribe tu consulta SQL aquí... (Ctrl+Enter para ejecutar, selecciona texto para ejecutar solo una parte)",
            "Write your SQL query here... (Ctrl+Enter to run, select text to run a portion)",
          )}
          value={sql}
          onChange={(e) => {
            onChangeSql(e.target.value);
            setCursor(e.target.selectionStart);
            setAcIndex(0);
            setAcOpen(true);
          }}
          onClick={(e) => setCursor(e.currentTarget.selectionStart)}
          onKeyUp={(e) => setCursor(e.currentTarget.selectionStart)}
          onKeyDown={(e) => {
            if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
              e.preventDefault();
              void handleRun();
              return;
            }
            if (acOpen && suggestions.length > 0) {
              if (e.key === "ArrowDown") {
                e.preventDefault();
                setAcIndex((i) => (i + 1) % suggestions.length);
              } else if (e.key === "ArrowUp") {
                e.preventDefault();
                setAcIndex((i) => (i - 1 + suggestions.length) % suggestions.length);
              } else if (e.key === "Tab" || (e.key === "Enter" && !e.shiftKey && e.altKey)) {
                e.preventDefault();
                applySuggestion(suggestions[acIndex].label);
              } else if (e.key === "Escape") {
                setAcOpen(false);
              }
            }
          }}
        />

        {acOpen && suggestions.length > 0 && (
          <div className="sql-autocomplete">
            {suggestions.map((s, idx) => (
              <button
                key={`${s.kind}-${s.label}`}
                type="button"
                className={`sql-ac-item ${idx === acIndex ? "active" : ""}`}
                onMouseDown={(e) => {
                  e.preventDefault();
                  applySuggestion(s.label);
                }}
              >
                <span>{s.label}</span>
                <span style={{ fontSize: 11, color: "var(--pgs-text-3)" }}>{s.kind}</span>
              </button>
            ))}
          </div>
        )}
      </div>

      <div style={{ flex: 1, minHeight: 0, display: "flex", flexDirection: "column", overflow: "hidden" }}>
        {error ? (
          <div style={{ padding: 16, overflowY: "auto" }}>
            <ErrorCard error={error} onDismiss={() => setError(null)} />
          </div>
        ) : result ? (
          result.columns.length > 0 ? (
            <DataGrid
              columns={result.columns}
              rows={result.rows}
              onCopyCell={(v) => {
                void navigator.clipboard.writeText(v);
                onToast(tr("Celda copiada", "Cell copied"));
              }}
            />
          ) : (
            <div style={{ padding: 24, color: "var(--pgs-text-2)" }}>
              {tr(
                `Consulta ejecutada correctamente (${result.statements} sentencia(s), ${result.updateCount} filas afectadas, ${result.millis} ms).`,
                `Query executed successfully (${result.statements} statement(s), ${result.updateCount} rows affected, ${result.millis} ms).`,
              )}
            </div>
          )
        ) : (
          <div style={{ padding: 28, color: "var(--pgs-text-3)", fontSize: 13.5 }}>
            {tr(
              "Los resultados aparecerán aquí. Pulsa ",
              "Results will appear here. Press ",
            )}
            <span className="pgs-kbd">Ctrl+Enter</span>
            {tr(" para ejecutar o ", " to run or ")}
            <span className="pgs-kbd">Tab</span>
            {tr(" para autocompletar tablas y columnas.", " to autocomplete tables and columns.")}
          </div>
        )}
      </div>

      {savingOpen && (
        <div className="modal-backdrop" onClick={() => setSavingOpen(false)}>
          <div className="modal-card" style={{ width: "min(420px, 100%)" }} onClick={(e) => e.stopPropagation()}>
            <div style={{ padding: "14px 18px", borderBottom: "1px solid var(--pgs-line)", fontWeight: 600 }}>
              {tr("Guardar consulta", "Save query")}
            </div>
            <div style={{ padding: 18 }}>
              <div className="pgs-field-group">
                <span className="pgs-label">{tr("Nombre", "Name")}</span>
                <input
                  className="pgs-input"
                  autoFocus
                  placeholder={tr("Ej. Clientes activos del mes", "e.g. Active customers this month")}
                  value={queryName}
                  onChange={(e) => setQueryName(e.target.value)}
                  onKeyDown={(e) => e.key === "Enter" && void handleSave()}
                />
              </div>
            </div>
            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8, padding: "12px 18px", borderTop: "1px solid var(--pgs-line)" }}>
              <button type="button" className="pgs-btn pgs-btn-sm" onClick={() => setSavingOpen(false)}>
                {tr("Cancelar", "Cancel")}
              </button>
              <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-primary" onClick={() => void handleSave()}>
                {tr("Guardar", "Save")}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
