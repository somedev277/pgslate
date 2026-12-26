import { useState } from "react";
import { AlertCircle, ChevronDown, ChevronUp, Lightbulb, X } from "lucide-react";
import type { ExplainedError } from "../types";
import { useI18n } from "../i18n";

interface Props {
  error: ExplainedError;
  onDismiss?: () => void;
}

export function ErrorCard({ error, onDismiss }: Props) {
  const [showRaw, setShowRaw] = useState(false);
  const { tr } = useI18n();

  return (
    <div className="error-card" role="alert">
      <div className="error-card-header">
        <div className="error-card-title">
          <AlertCircle size={17} style={{ flexShrink: 0, marginTop: 1 }} />
          <span>{error.title}</span>
          {error.code && <span className="pgs-chip pgs-chip-danger pgs-mono">{error.code}</span>}
        </div>
        {onDismiss && (
          <button
            type="button"
            className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
            onClick={onDismiss}
            aria-label={tr("Cerrar error", "Dismiss error")}
          >
            <X size={15} />
          </button>
        )}
      </div>

      <div style={{ fontSize: 13.5, color: "var(--pgs-text)" }}>{error.explanation}</div>

      {error.suggestion && (
        <div className="pgs-chip pgs-chip-accent" style={{ alignSelf: "flex-start" }}>
          <Lightbulb size={13} />
          <span>{error.suggestion}</span>
        </div>
      )}

      {error.facts.length > 0 && (
        <div style={{ display: "flex", flexWrap: "wrap", gap: 6 }}>
          {error.facts.map(([k, v], i) => (
            <span key={i} className="pgs-chip">
              <strong style={{ color: "var(--pgs-text)" }}>{k}:</strong>
              <span className="pgs-mono">{v}</span>
            </span>
          ))}
        </div>
      )}

      {error.fix && (
        <div className="error-card-fix">
          <strong style={{ color: "var(--pgs-accent-text)" }}>{tr("Cómo arreglarlo: ", "How to fix: ")}</strong>
          {error.fix}
        </div>
      )}

      <div>
        <button
          type="button"
          className="pgs-btn pgs-btn-sm pgs-btn-ghost"
          onClick={() => setShowRaw((s) => !s)}
          style={{ paddingLeft: 4 }}
        >
          {showRaw ? <ChevronUp size={14} /> : <ChevronDown size={14} />}
          <span>{showRaw ? tr("Ocultar detalle de Postgres", "Hide Postgres details") : tr("Ver mensaje original de Postgres", "Show original Postgres message")}</span>
        </button>
        {showRaw && <pre className="error-card-raw">{error.original}</pre>}
      </div>
    </div>
  );
}
