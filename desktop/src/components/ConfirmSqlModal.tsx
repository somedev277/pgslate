import { AlertTriangle, X } from "lucide-react";
import { useI18n } from "../i18n";

interface Props {
  title: string;
  description: string;
  sql: string;
  confirmLabel: string;
  danger?: boolean;
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

export function ConfirmSqlModal({
  title,
  description,
  sql,
  confirmLabel,
  danger = true,
  busy = false,
  onConfirm,
  onCancel,
}: Props) {
  const { tr } = useI18n();
  return (
    <div className="modal-backdrop" onClick={() => !busy && onCancel()}>
      <div className="modal-card" onClick={(e) => e.stopPropagation()}>
        <div
          style={{
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
            padding: "14px 18px",
            borderBottom: "1px solid var(--pgs-line)",
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: 8, fontWeight: 600, fontSize: 15 }}>
            {danger && <AlertTriangle size={17} color="var(--pgs-danger)" />}
            <span>{title}</span>
          </div>
          <button
            type="button"
            className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
            onClick={onCancel}
            disabled={busy}
          >
            <X size={16} />
          </button>
        </div>

        <div style={{ padding: 18, display: "flex", flexDirection: "column", gap: 12, overflowY: "auto" }}>
          <p style={{ margin: 0, color: "var(--pgs-text-2)", fontSize: 13.5 }}>{description}</p>
          <div className="pgs-field-group">
            <span className="pgs-label">{tr("SQL que se va a ejecutar", "SQL to execute")}</span>
            <pre className="sql-preview-box">{sql}</pre>
          </div>
        </div>

        <div
          style={{
            display: "flex",
            justifyContent: "flex-end",
            gap: 8,
            padding: "12px 18px",
            borderTop: "1px solid var(--pgs-line)",
          }}
        >
          <button type="button" className="pgs-btn pgs-btn-sm" onClick={onCancel} disabled={busy}>
            {tr("Cancelar", "Cancel")}
          </button>
          <button
            type="button"
            className={`pgs-btn pgs-btn-sm ${danger ? "pgs-btn-danger" : "pgs-btn-primary"}`}
            onClick={onConfirm}
            disabled={busy}
          >
            {busy ? tr("Ejecutando...", "Running...") : confirmLabel}
          </button>
        </div>
      </div>
    </div>
  );
}
