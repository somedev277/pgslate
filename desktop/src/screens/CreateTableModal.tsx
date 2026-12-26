import { useState } from "react";
import { Plus, Trash2, X } from "lucide-react";
import type { ExplainedError } from "../types";
import { buildCreateTableSql, TYPE_OPTIONS, type ColumnDraft } from "../utils/sql";
import { ErrorCard } from "../components/ErrorCard";
import { PgsSelect } from "../components/PgsSelect";
import { useI18n } from "../i18n";

interface Props {
  schemas: string[];
  onExecute: (sql: string) => Promise<void>;
  onClose: () => void;
}

export function CreateTableModal({ schemas, onExecute, onClose }: Props) {
  const { tr } = useI18n();
  const [schema, setSchema] = useState(schemas[0] || "public");
  const [name, setName] = useState("");
  const [cols, setCols] = useState<ColumnDraft[]>([
    {
      name: "id",
      type: TYPE_OPTIONS[0].sql,
      notNull: true,
      defaultVal: "",
      unique: false,
      pk: true,
    },
    {
      name: tr("nombre", "name"),
      type: "text",
      notNull: true,
      defaultVal: "",
      unique: false,
      pk: false,
    },
    {
      name: tr("creado_en", "created_at"),
      type: "timestamptz",
      notNull: true,
      defaultVal: "now()",
      unique: false,
      pk: false,
    },
  ]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ExplainedError | null>(null);

  const sql = buildCreateTableSql(schema, name, cols);

  const updateCol = (idx: number, patch: Partial<ColumnDraft>) => {
    setCols((prev) => prev.map((c, i) => (i === idx ? { ...c, ...patch } : c)));
  };

  const addCol = () => {
    setCols((prev) => [
      ...prev,
      { name: "", type: "text", notNull: false, defaultVal: "", unique: false, pk: false },
    ]);
  };

  const removeCol = (idx: number) => {
    setCols((prev) => prev.filter((_, i) => i !== idx));
  };

  const handleSubmit = async () => {
    if (!name.trim()) {
      setError({
        title: tr("Falta el nombre de la tabla", "Table name required"),
        explanation: tr("Escribe un nombre para la tabla antes de crearla.", "Enter a table name before creating it."),
        fix: null,
        code: null,
        position: null,
        facts: [],
        suggestion: null,
        original: "",
        connectionLost: false,
      });
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await onExecute(sql);
      onClose();
    } catch (e) {
      setError(e as ExplainedError);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="modal-backdrop" onClick={() => !busy && onClose()}>
      <div className="modal-card" style={{ width: "min(760px, 100%)" }} onClick={(e) => e.stopPropagation()}>
        <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "14px 18px", borderBottom: "1px solid var(--pgs-line)" }}>
          <span style={{ fontWeight: 600, fontSize: 15 }}>{tr("Nueva tabla", "New table")}</span>
          <button type="button" className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost" onClick={onClose} disabled={busy}>
            <X size={16} />
          </button>
        </div>

        <div style={{ padding: 18, display: "flex", flexDirection: "column", gap: 14, overflowY: "auto" }}>
          {error && <ErrorCard error={error} onDismiss={() => setError(null)} />}

          <div style={{ display: "grid", gridTemplateColumns: "180px 1fr", gap: 10 }}>
            <div className="pgs-field-group">
              <span className="pgs-label">{tr("Esquema", "Schema")}</span>
              <PgsSelect
                mono
                value={schema}
                options={(schemas.length ? schemas : ["public"]).map((s) => ({ value: s, label: s }))}
                onChange={setSchema}
              />
            </div>
            <div className="pgs-field-group">
              <span className="pgs-label">{tr("Nombre de la tabla", "Table name")}</span>
              <input
                className="pgs-input pgs-mono"
                placeholder={tr("ej. facturas", "e.g. invoices")}
                value={name}
                onChange={(e) => setName(e.target.value)}
              />
            </div>
          </div>

          <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between" }}>
            <span className="pgs-label">{tr(`Columnas (${cols.length})`, `Columns (${cols.length})`)}</span>
            <button type="button" className="pgs-btn pgs-btn-sm" onClick={addCol}>
              <Plus size={14} />
              <span>{tr("Agregar columna", "Add column")}</span>
            </button>
          </div>

          <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
            {cols.map((c, idx) => (
              <div
                key={idx}
                style={{
                  display: "grid",
                  gridTemplateColumns: "minmax(120px, 1fr) minmax(150px, 1.1fr) minmax(100px, 0.8fr) auto auto auto",
                  gap: 8,
                  alignItems: "center",
                  padding: 8,
                  borderRadius: 12,
                  background: "var(--pgs-field)",
                  border: "1px solid var(--pgs-line)",
                }}
              >
                <input
                  className="pgs-input pgs-mono"
                  placeholder={tr("columna", "column")}
                  value={c.name}
                  onChange={(e) => updateCol(idx, { name: e.target.value })}
                />
                <PgsSelect
                  value={TYPE_OPTIONS.some((o) => o.sql === c.type) ? c.type : "custom"}
                  options={TYPE_OPTIONS.map((o) => ({
                    value: o.sql,
                    label: o.label,
                    hint: o.sql.split(" ")[0],
                  }))}
                  onChange={(v) => updateCol(idx, { type: v })}
                  menuMinWidth={240}
                />
                <input
                  className="pgs-input pgs-mono"
                  placeholder="default"
                  value={c.defaultVal}
                  onChange={(e) => updateCol(idx, { defaultVal: e.target.value })}
                />
                <label style={{ display: "flex", alignItems: "center", gap: 4, fontSize: 12, cursor: "pointer" }} title={tr("Llave primaria", "Primary key")}>
                  <input type="checkbox" checked={c.pk} onChange={(e) => updateCol(idx, { pk: e.target.checked })} />
                  <span>PK</span>
                </label>
                <label style={{ display: "flex", alignItems: "center", gap: 4, fontSize: 12, cursor: "pointer" }} title={tr("No acepta nulos", "Not null")}>
                  <input type="checkbox" checked={c.notNull} onChange={(e) => updateCol(idx, { notNull: e.target.checked })} />
                  <span>NN</span>
                </label>
                <button
                  type="button"
                  className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                  onClick={() => removeCol(idx)}
                  disabled={cols.length <= 1}
                  title={tr("Quitar columna", "Remove column")}
                >
                  <Trash2 size={14} />
                </button>
              </div>
            ))}
          </div>

          <div className="pgs-field-group">
            <span className="pgs-label">{tr("Vista previa SQL", "SQL preview")}</span>
            <pre className="sql-preview-box">{sql}</pre>
          </div>
        </div>

        <div style={{ display: "flex", justifyContent: "flex-end", gap: 8, padding: "12px 18px", borderTop: "1px solid var(--pgs-line)" }}>
          <button type="button" className="pgs-btn pgs-btn-sm" onClick={onClose} disabled={busy}>
            {tr("Cancelar", "Cancel")}
          </button>
          <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-primary" onClick={handleSubmit} disabled={busy}>
            {busy ? tr("Creando...", "Creating...") : tr("Crear tabla", "Create table")}
          </button>
        </div>
      </div>
    </div>
  );
}
