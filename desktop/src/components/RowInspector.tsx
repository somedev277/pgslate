import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { ArrowUpRight, Check, ChevronDown, KeyRound, Save, Trash2, X } from "lucide-react";
import type { ColumnInfo, ExplainedError, RowFilter, TableDetail } from "../types";
import type { RowCellChange, RowKey } from "../api";
import { ident, isNumericType, literal, tableRef } from "../utils/sql";
import { ErrorCard } from "./ErrorCard";
import { ConfirmSqlModal } from "./ConfirmSqlModal";
import { PgsSelect } from "./PgsSelect";
import { useI18n } from "../i18n";

interface SuggestInputProps {
  value: string;
  placeholder: string;
  options: string[];
  onChange: (value: string) => void;
}

function SuggestInput({ value, placeholder, options, onChange }: SuggestInputProps) {
  const { tr } = useI18n();
  const [open, setOpen] = useState(false);
  const [activeIndex, setActiveIndex] = useState(-1);
  const [coords, setCoords] = useState<{
    left: number;
    top: number;
    width: number;
    maxHeight: number;
  }>({ left: 0, top: 0, width: 220, maxHeight: 220 });

  const wrapRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);

  const filtered = useMemo(() => {
    const q = value.trim().toLowerCase();
    if (!q || options.some((o) => o.toLowerCase() === q)) return options;
    const matches = options.filter((o) => o.toLowerCase().includes(q));
    return matches.length > 0 ? matches : options;
  }, [options, value]);

  useLayoutEffect(() => {
    if (!open || !wrapRef.current) return;
    const r = wrapRef.current.getBoundingClientRect();
    const width = Math.max(r.width, 180);
    const left = Math.max(8, Math.min(r.left, window.innerWidth - width - 12));
    const spaceBelow = window.innerHeight - r.bottom - 14;
    const spaceAbove = r.top - 14;
    const headerH = 30;
    const estH = Math.min(248, filtered.length * 32 + headerH + 10);

    if (spaceBelow >= Math.min(estH, 160) || spaceBelow >= spaceAbove) {
      setCoords({
        left,
        top: Math.round(r.bottom + 5),
        width: Math.round(width),
        maxHeight: Math.max(120, Math.min(248, spaceBelow)),
      });
    } else {
      const mh = Math.max(120, Math.min(248, spaceAbove));
      const h = Math.min(estH, mh);
      setCoords({
        left,
        top: Math.max(8, Math.round(r.top - h - 5)),
        width: Math.round(width),
        maxHeight: mh,
      });
    }
  }, [open, filtered.length]);

  useEffect(() => {
    if (!open) {
      setActiveIndex(-1);
      return;
    }
    const onPointerDown = (e: PointerEvent) => {
      const target = e.target as Node;
      if (wrapRef.current?.contains(target) || menuRef.current?.contains(target)) return;
      setOpen(false);
    };
    const onScrollOrResize = (e: Event) => {
      if (menuRef.current?.contains(e.target as Node)) return;
      setOpen(false);
    };
    window.addEventListener("pointerdown", onPointerDown, true);
    window.addEventListener("scroll", onScrollOrResize, true);
    window.addEventListener("resize", onScrollOrResize);
    return () => {
      window.removeEventListener("pointerdown", onPointerDown, true);
      window.removeEventListener("scroll", onScrollOrResize, true);
      window.removeEventListener("resize", onScrollOrResize);
    };
  }, [open]);

  const pick = (opt: string) => {
    onChange(opt);
    setOpen(false);
    setActiveIndex(-1);
    inputRef.current?.focus();
  };

  const handleKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === "ArrowDown") {
      e.preventDefault();
      if (!open) {
        setOpen(true);
        setActiveIndex(0);
      } else {
        setActiveIndex((i) => Math.min(filtered.length - 1, i + 1));
      }
    } else if (e.key === "ArrowUp") {
      if (!open) return;
      e.preventDefault();
      setActiveIndex((i) => Math.max(0, i - 1));
    } else if (e.key === "Enter" && open && activeIndex >= 0 && activeIndex < filtered.length) {
      e.preventDefault();
      pick(filtered[activeIndex]);
    } else if (e.key === "Escape" && open) {
      e.stopPropagation();
      setOpen(false);
    }
  };

  return (
    <div ref={wrapRef} style={{ position: "relative", flex: 1, minWidth: 0 }}>
      <input
        ref={inputRef}
        className="pgs-input pgs-mono"
        style={{ paddingRight: 32, width: "100%" }}
        placeholder={placeholder}
        value={value}
        onFocus={() => setOpen(true)}
        onKeyDown={handleKeyDown}
        onChange={(e) => {
          onChange(e.target.value);
          setActiveIndex(-1);
          if (!open) setOpen(true);
        }}
      />
      <button
        type="button"
        tabIndex={-1}
        aria-label={tr("Mostrar valores sugeridos", "Show suggested values")}
        onMouseDown={(e) => {
          e.preventDefault();
          setOpen((v) => !v);
          inputRef.current?.focus();
        }}
        style={{
          position: "absolute",
          right: 6,
          top: "50%",
          transform: `translateY(-50%) ${open ? "rotate(180deg)" : ""}`,
          border: "none",
          background: "transparent",
          color: open ? "var(--pgs-accent-text)" : "var(--pgs-text-3)",
          cursor: "pointer",
          padding: 4,
          display: "grid",
          placeItems: "center",
          transition: "transform 150ms ease, color 140ms ease",
        }}
      >
        <ChevronDown size={14} />
      </button>

      {open &&
        createPortal(
          <div
            ref={menuRef}
            className="pgs-select-menu"
            role="listbox"
            style={{
              left: coords.left,
              top: coords.top,
              width: coords.width,
              maxHeight: coords.maxHeight,
              zIndex: 400,
            }}
          >
            <div
              style={{
                fontSize: 11,
                fontWeight: 500,
                color: "var(--pgs-text-3)",
                padding: "7px 10px 6px",
                borderBottom: "1px solid var(--pgs-line)",
                flexShrink: 0,
              }}
            >
              {tr("Valores frecuentes · puedes escribir otro", "Frequent values · you can type another")}
            </div>
            <div className="pgs-select-list">
              {filtered.map((opt, idx) => {
                const selected = value === opt;
                const active = idx === activeIndex;
                return (
                  <button
                    key={opt}
                    type="button"
                    role="option"
                    aria-selected={selected}
                    className={`pgs-select-option pgs-mono ${selected ? "selected" : ""}`}
                    style={
                      active && !selected
                        ? { background: "var(--pgs-selected)", color: "var(--pgs-text)" }
                        : undefined
                    }
                    onMouseEnter={() => setActiveIndex(idx)}
                    onMouseDown={(e) => {
                      e.preventDefault();
                      pick(opt);
                    }}
                  >
                    <span className="pgs-select-option-text">{opt}</span>
                    {selected && <Check size={14} className="pgs-select-check" />}
                  </button>
                );
              })}
            </div>
          </div>,
          document.body,
        )}
    </div>
  );
}

interface Props {
  detail: TableDetail;
  mode: "edit" | "insert";
  row: (string | null)[] | null;
  hasCtid: boolean;
  suggestions?: Record<string, string[]>;
  onClose: () => void;
  onSaveEdit: (changes: RowCellChange[], key: RowKey) => Promise<void>;
  onSaveInsert: (values: RowCellChange[]) => Promise<void>;
  onDelete: (key: RowKey) => Promise<void>;
  onInspectReferences?: (colName: string, value: string | null) => void;
  onJumpToTable?: (schema: string, table: string, initialFilter?: RowFilter) => void;
}

export function RowInspector({
  detail,
  mode,
  row,
  hasCtid,
  suggestions = {},
  onClose,
  onSaveEdit,
  onSaveInsert,
  onDelete,
  onInspectReferences,
  onJumpToTable,
}: Props) {
  const { tr } = useI18n();
  const [values, setValues] = useState<Record<string, string | null>>({});
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<ExplainedError | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);

  const editable = detail.table.kind === "table" || detail.table.kind === "partitioned";

  useEffect(() => {
    const next: Record<string, string | null> = {};
    detail.columns.forEach((col, i) => {
      if (mode === "edit" && row) {
        next[col.name] = row[i] ?? null;
      } else {
        next[col.name] = null;
      }
    });
    setValues(next);
    setError(null);
  }, [detail, mode, row]);

  const buildRowKey = (): RowKey => {
    const pkCols = detail.columns.filter((c) => c.isPk);
    if (pkCols.length > 0 && row) {
      return {
        cols: pkCols.map((c) => {
          const idx = detail.columns.findIndex((x) => x.name === c.name);
          return { column: c.name, type: c.type, value: row[idx] ?? null };
        }),
        ctid: null,
      };
    }
    const ctid = hasCtid && row ? row[row.length - 1] ?? null : null;
    return { cols: [], ctid };
  };

  const getChangedCells = (): RowCellChange[] => {
    const out: RowCellChange[] = [];
    detail.columns.forEach((col, i) => {
      if (col.generated) return;
      const cur = values[col.name] ?? null;
      if (mode === "insert") {
        if (cur !== null && !(col.identity && cur === "")) {
          out.push({ column: col.name, type: col.type, value: cur });
        }
      } else if (row) {
        const orig = row[i] ?? null;
        if (cur !== orig) {
          out.push({ column: col.name, type: col.type, value: cur });
        }
      }
    });
    return out;
  };

  const deletePreviewSql = (): string => {
    const key = buildRowKey();
    const where = key.ctid
      ? `ctid = '${key.ctid}'`
      : key.cols
          .map((c) => `${ident(c.column)} = ${c.value === null ? "NULL" : isNumericType(c.type) ? c.value : literal(c.value)}`)
          .join(" AND ");
    return `DELETE FROM ${tableRef(detail.table.schema, detail.table.name)}\nWHERE ${where};`;
  };

  const handleSave = async () => {
    const changes = getChangedCells();
    if (mode === "edit" && changes.length === 0) {
      onClose();
      return;
    }
    setBusy(true);
    setError(null);
    try {
      if (mode === "insert") {
        await onSaveInsert(changes);
      } else {
        await onSaveEdit(changes, buildRowKey());
      }
      onClose();
    } catch (e) {
      setError(e as ExplainedError);
    } finally {
      setBusy(false);
    }
  };

  const handleDelete = async () => {
    setBusy(true);
    setError(null);
    try {
      await onDelete(buildRowKey());
      setConfirmDelete(false);
      onClose();
    } catch (e) {
      setError(e as ExplainedError);
      setConfirmDelete(false);
    } finally {
      setBusy(false);
    }
  };

  const renderField = (col: ColumnInfo) => {
    const val = values[col.name] ?? null;
    const isNull = val === null;
    const disabled = !editable || col.generated || (mode === "insert" && col.identity);

    return (
      <div key={col.name} className="pgs-field-group">
        <div className="pgs-label-row">
          <span className="pgs-label" style={{ display: "flex", alignItems: "center", gap: 5 }}>
            {col.isPk && (
              <button
                type="button"
                onClick={() => onInspectReferences?.(col.name, mode === "edit" ? val : null)}
                title={tr("Ver dónde se usa esta llave (llaves foráneas)", "View where this key is referenced (foreign keys)")}
                style={{
                  border: "none",
                  background: "var(--pgs-warn-soft)",
                  color: "var(--pgs-warn)",
                  borderRadius: 6,
                  padding: "2px 5px",
                  display: "inline-flex",
                  alignItems: "center",
                  gap: 3,
                  cursor: "pointer",
                  fontSize: 11,
                  fontWeight: 600,
                }}
              >
                <KeyRound size={12} />
                <span>{tr("Relaciones", "Relations")}</span>
              </button>
            )}
            <span>{col.name}</span>
            {col.notNull && <span style={{ color: "var(--pgs-danger)" }}>*</span>}
            {col.fk && val !== null && onJumpToTable && (
              <button
                type="button"
                onClick={() =>
                  onJumpToTable(col.fk!.schema, col.fk!.table, {
                    column: col.fk!.column,
                    type: col.type,
                    op: "eq",
                    value: val,
                  })
                }
                title={tr(`Ir a ${col.fk.table}.${col.fk.column} = ${val}`, `Go to ${col.fk.table}.${col.fk.column} = ${val}`)}
                style={{
                  border: "none",
                  background: "var(--pgs-accent-soft)",
                  color: "var(--pgs-accent-text)",
                  borderRadius: 6,
                  padding: "2px 6px",
                  display: "inline-flex",
                  alignItems: "center",
                  gap: 3,
                  cursor: "pointer",
                  fontSize: 11,
                  fontWeight: 600,
                }}
              >
                <span>{col.fk.table}</span>
                <ArrowUpRight size={11} />
              </button>
            )}
          </span>
          <span className="pgs-hint pgs-mono">{col.type}</span>
        </div>

        <div style={{ display: "flex", gap: 6, alignItems: "flex-start" }}>
          {col.baseType === "bool" ? (
            <PgsSelect
              mono
              disabled={disabled}
              value={isNull ? "__NULL__" : val ?? "false"}
              options={[
                ...(!col.notNull ? [{ value: "__NULL__", label: "NULL" }] : []),
                { value: "true", label: "true" },
                { value: "false", label: "false" },
              ]}
              onChange={(v) => setValues((prev) => ({ ...prev, [col.name]: v === "__NULL__" ? null : v }))}
            />
          ) : (val && val.length > 80) || col.baseType === "json" || col.baseType === "jsonb" ? (
            <textarea
              className="pgs-textarea pgs-mono"
              disabled={disabled}
              placeholder={
                col.identity
                  ? tr("Autonumérico", "Auto-increment")
                  : col.default
                    ? tr(`Por defecto: ${col.default}`, `Default: ${col.default}`)
                    : isNull
                      ? "NULL"
                      : ""
              }
              value={val ?? ""}
              onChange={(e) => setValues((prev) => ({ ...prev, [col.name]: e.target.value }))}
            />
          ) : (
            (() => {
              const colOpts = suggestions[col.name] ?? [];
              const hasSuggest = !disabled && colOpts.length > 0;
              const ph = col.identity
                ? tr("Autonumérico", "Auto-increment")
                : col.default
                  ? tr(`Por defecto: ${col.default}`, `Default: ${col.default}`)
                  : isNull
                    ? "NULL"
                    : "";
              if (!hasSuggest) {
                return (
                  <input
                    className="pgs-input pgs-mono"
                    disabled={disabled}
                    placeholder={ph}
                    value={val ?? ""}
                    onChange={(e) => setValues((prev) => ({ ...prev, [col.name]: e.target.value }))}
                  />
                );
              }
              return (
                <SuggestInput
                  value={val ?? ""}
                  placeholder={ph}
                  options={colOpts}
                  onChange={(nextVal) => setValues((prev) => ({ ...prev, [col.name]: nextVal }))}
                />
              );
            })()
          )}

          {!disabled && !col.notNull && col.baseType !== "bool" && (
            <button
              type="button"
              className={`pgs-btn pgs-btn-sm ${isNull ? "pgs-chip-accent" : ""}`}
              style={{ flexShrink: 0 }}
              onClick={() =>
                setValues((prev) => ({ ...prev, [col.name]: isNull ? "" : null }))
              }
              title={tr("Alternar NULL", "Toggle NULL")}
            >
              NULL
            </button>
          )}
        </div>
      </div>
    );
  };

  const changedCount = getChangedCells().length;

  return (
    <aside className="app-inspector" aria-label={tr("Inspector de fila", "Row inspector")}>
      <div
        style={{
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          padding: "12px 16px",
          borderBottom: "1px solid var(--pgs-line)",
        }}
      >
        <div>
          <div style={{ fontWeight: 600, fontSize: 15 }}>
            {mode === "insert" ? tr("Nueva fila", "New row") : tr("Detalle de fila", "Row details")}
          </div>
          <div style={{ fontSize: 12, color: "var(--pgs-text-3)" }} className="pgs-mono">
            {detail.table.schema}.{detail.table.name}
          </div>
        </div>
        <button
          type="button"
          className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
          onClick={onClose}
          aria-label={tr("Cerrar inspector", "Close inspector")}
        >
          <X size={16} />
        </button>
      </div>

      <div style={{ flex: 1, overflowY: "auto", padding: "16px 16px 64px", display: "flex", flexDirection: "column", gap: 14 }}>
        {error && <ErrorCard error={error} onDismiss={() => setError(null)} />}
        {detail.columns.map(renderField)}
      </div>

      {editable && (
        <div
          style={{
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
            gap: 8,
            padding: "12px 16px",
            borderTop: "1px solid var(--pgs-line)",
          }}
        >
          {mode === "edit" ? (
            <button
              type="button"
              className="pgs-btn pgs-btn-sm pgs-btn-danger"
              onClick={() => setConfirmDelete(true)}
              disabled={busy}
            >
              <Trash2 size={14} />
              <span>{tr("Borrar fila", "Delete row")}</span>
            </button>
          ) : (
            <span />
          )}
          <div style={{ display: "flex", gap: 8 }}>
            <button type="button" className="pgs-btn pgs-btn-sm" onClick={onClose} disabled={busy}>
              {tr("Cancelar", "Cancel")}
            </button>
            <button
              type="button"
              className="pgs-btn pgs-btn-sm pgs-btn-primary"
              onClick={handleSave}
              disabled={busy || (mode === "edit" && changedCount === 0)}
            >
              <Save size={14} />
              <span>
                {busy
                  ? tr("Guardando...", "Saving...")
                  : mode === "insert"
                    ? tr("Insertar fila", "Insert row")
                    : changedCount > 0
                      ? tr(`Guardar (${changedCount})`, `Save (${changedCount})`)
                      : tr("Guardar", "Save")}
              </span>
            </button>
          </div>
        </div>
      )}

      {confirmDelete && (
        <ConfirmSqlModal
          title={tr("Borrar fila", "Delete row")}
          description={tr("Esta acción elimina el registro de forma permanente.", "This action permanently deletes the record.")}
          sql={deletePreviewSql()}
          confirmLabel={tr("Borrar definitivamente", "Delete permanently")}
          busy={busy}
          onConfirm={handleDelete}
          onCancel={() => setConfirmDelete(false)}
        />
      )}
    </aside>
  );
}
