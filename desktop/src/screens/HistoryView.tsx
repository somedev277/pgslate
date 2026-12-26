import { useState } from "react";
import { Bookmark, CheckCircle2, Clock, Copy, Play, Trash2, XCircle } from "lucide-react";
import type { HistoryItem, SavedQuery } from "../types";
import { useI18n } from "../i18n";

interface Props {
  history: HistoryItem[];
  saved: SavedQuery[];
  onOpenSql: (sql: string) => void;
  onDeleteSaved: (id: string) => Promise<void>;
  onClearHistory: () => Promise<void>;
  onToast: (msg: string) => void;
}

export function HistoryView({
  history,
  saved,
  onOpenSql,
  onDeleteSaved,
  onClearHistory,
  onToast,
}: Props) {
  const { tr } = useI18n();
  const [tab, setTab] = useState<"history" | "saved">("history");
  const [search, setSearch] = useState("");

  const q = search.trim().toLowerCase();
  const filteredHistory = history.filter((h) => !q || h.sql.toLowerCase().includes(q));
  const filteredSaved = saved.filter(
    (s) => !q || s.name.toLowerCase().includes(q) || s.sql.toLowerCase().includes(q),
  );

  return (
    <div style={{ padding: 20, display: "flex", flexDirection: "column", gap: 16, maxWidth: 1020, width: "100%", margin: "0 auto" }}>
      <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", justifyContent: "space-between", gap: 10 }}>
        <div className="segmented">
          <button
            type="button"
            className={`segmented-btn ${tab === "history" ? "active" : ""}`}
            onClick={() => setTab("history")}
          >
            {tr(`Historial (${history.length})`, `History (${history.length})`)}
          </button>
          <button
            type="button"
            className={`segmented-btn ${tab === "saved" ? "active" : ""}`}
            onClick={() => setTab("saved")}
          >
            {tr(`Guardadas (${saved.length})`, `Saved (${saved.length})`)}
          </button>
        </div>

        <div style={{ display: "flex", gap: 8, alignItems: "center" }}>
          <input
            className="pgs-input"
            style={{ width: 240 }}
            placeholder={tr("Buscar consulta...", "Search query...")}
            value={search}
            onChange={(e) => setSearch(e.target.value)}
          />
          {tab === "history" && history.length > 0 && (
            <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-danger" onClick={() => void onClearHistory()}>
              <Trash2 size={14} />
              <span>{tr("Limpiar", "Clear")}</span>
            </button>
          )}
        </div>
      </div>

      {tab === "history" ? (
        filteredHistory.length === 0 ? (
          <div className="pgs-card" style={{ padding: 32, textAlign: "center", color: "var(--pgs-text-3)" }}>
            <Clock size={24} style={{ marginBottom: 8 }} />
            <div>{tr("No hay consultas en el historial.", "No queries in history.")}</div>
          </div>
        ) : (
          <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
            {filteredHistory.map((item) => (
              <div key={item.id} className="pgs-card" style={{ padding: 14, display: "flex", flexDirection: "column", gap: 8 }}>
                <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
                  <div style={{ display: "flex", alignItems: "center", gap: 6, flexWrap: "wrap" }}>
                    {item.ok ? (
                      <span className="pgs-chip pgs-chip-accent">
                        <CheckCircle2 size={12} />
                        <span>{tr("Correcta", "OK")}</span>
                      </span>
                    ) : (
                      <span className="pgs-chip pgs-chip-danger">
                        <XCircle size={12} />
                        <span>Error</span>
                      </span>
                    )}
                    {item.database && <span className="pgs-chip pgs-mono">{item.database}</span>}
                    <span className="pgs-chip pgs-mono">{item.millis} ms</span>
                    {item.rows != null && <span className="pgs-chip pgs-mono">{item.rows} {tr("filas", "rows")}</span>}
                  </div>
                  <div style={{ display: "flex", gap: 6 }}>
                    <button
                      type="button"
                      className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                      onClick={() => {
                        void navigator.clipboard.writeText(item.sql);
                        onToast(tr("SQL copiado", "SQL copied"));
                      }}
                      title={tr("Copiar SQL", "Copy SQL")}
                    >
                      <Copy size={14} />
                    </button>
                    <button type="button" className="pgs-btn pgs-btn-sm" onClick={() => onOpenSql(item.sql)}>
                      <Play size={13} />
                      <span>{tr("Abrir en SQL", "Open in SQL")}</span>
                    </button>
                  </div>
                </div>
                <pre className="sql-preview-box" style={{ maxHeight: 110 }}>{item.sql}</pre>
              </div>
            ))}
          </div>
        )
      ) : filteredSaved.length === 0 ? (
        <div className="pgs-card" style={{ padding: 32, textAlign: "center", color: "var(--pgs-text-3)" }}>
          <Bookmark size={24} style={{ marginBottom: 8 }} />
          <div>{tr("Aún no guardas consultas frecuentes.", "No saved queries yet.")}</div>
        </div>
      ) : (
        <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
          {filteredSaved.map((qItem) => (
            <div key={qItem.id} className="pgs-card" style={{ padding: 14, display: "flex", flexDirection: "column", gap: 8 }}>
              <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
                <span style={{ fontWeight: 600, fontSize: 14.5 }}>{qItem.name}</span>
                <div style={{ display: "flex", gap: 6 }}>
                  <button
                    type="button"
                    className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                    onClick={() => void onDeleteSaved(qItem.id)}
                    title={tr("Borrar", "Delete")}
                  >
                    <Trash2 size={14} color="var(--pgs-danger)" />
                  </button>
                  <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-primary" onClick={() => onOpenSql(qItem.sql)}>
                    <Play size={13} />
                    <span>Abrir en SQL</span>
                  </button>
                </div>
              </div>
              <pre className="sql-preview-box" style={{ maxHeight: 110 }}>{qItem.sql}</pre>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
