import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { Calendar, Check, KeyRound, Link2, RotateCcw, X } from "lucide-react";
import type { ColumnInfo, FkOption } from "../types";
import { api } from "../api";
import { isNumericType } from "../utils/sql";
import { useI18n } from "../i18n";

export interface CellAnchorRect {
  top: number;
  left: number;
  bottom: number;
  width: number;
}

interface Props {
  sessionId?: string | null;
  col: ColumnInfo;
  initialValue: string | null;
  originalValue: string | null;
  isDirty: boolean;
  suggestions?: string[];
  rect: CellAnchorRect;
  onApply: (value: string | null, moveStep?: -1 | 0 | 1) => void;
  onRevert: () => void;
  onCancel: () => void;
}

function nowDateSql(): string {
  const d = new Date();
  const pad = (n: number, w = 2) => String(n).padStart(w, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

function nowTimestampSql(): string {
  const d = new Date();
  const pad = (n: number, w = 2) => String(n).padStart(w, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}.${pad(d.getMilliseconds(), 3)}`;
}

function nowTimeSql(): string {
  const d = new Date();
  const pad = (n: number, w = 2) => String(n).padStart(w, "0");
  return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}.${pad(d.getMilliseconds(), 3)}`;
}

/** Convierte timestamp de Postgres (`2026-12-04 14:10:38.397736-06`) a `datetime-local` (`YYYY-MM-DDTHH:MM:SS.mmm`). */
function toDatetimeLocalValue(pgVal: string): string {
  const m = /^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2})(?::(\d{2})(?:\.(\d+))?)?/.exec(pgVal.trim());
  if (!m) return "";
  const ss = m[3] ?? "00";
  const ms = (m[4] ?? "000").slice(0, 3).padEnd(3, "0");
  return `${m[1]}T${m[2]}:${ss}.${ms}`;
}

function toTimeLocalValue(pgVal: string): string {
  const m = /^(\d{2}:\d{2})(?::(\d{2})(?:\.(\d+))?)?/.exec(pgVal.trim());
  if (!m) return "";
  const ss = m[2] ?? "00";
  const ms = (m[3] ?? "000").slice(0, 3).padEnd(3, "0");
  return `${m[1]}:${ss}.${ms}`;
}

export function CellEditorPopover({
  sessionId = null,
  col,
  initialValue,
  originalValue,
  isDirty,
  suggestions = [],
  rect,
  onApply,
  onRevert,
  onCancel,
}: Props) {
  const { tr } = useI18n();
  const [draft, setDraft] = useState<string>(initialValue ?? "");
  const [isNull, setIsNull] = useState<boolean>(initialValue === null);
  const [validationErr, setValidationErr] = useState<string | null>(null);
  const [fkOptions, setFkOptions] = useState<FkOption[]>([]);
  const [fkLoading, setFkLoading] = useState(false);

  const rootRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const textAreaRef = useRef<HTMLTextAreaElement>(null);
  const [pos, setPos] = useState<{ left: number; top: number }>({ left: rect.left, top: rect.top });
  const latestRef = useRef({ isNull, draft, validationErr });
  latestRef.current = { isNull, draft, validationErr };

  const base = col.baseType.toLowerCase();
  const isBool = base === "bool";
  const isDate = base === "date";
  const isTimestamp = base === "timestamp" || base === "timestamptz";
  const isTime = base === "time" || base === "timetz";
  const isJson = base === "json" || base === "jsonb";
  const isNum = isNumericType(col.type) || ["int2", "int4", "int8", "numeric", "float4", "float8", "oid"].includes(base);
  const isInt = ["int2", "int4", "int8", "oid"].includes(base) || base.startsWith("int");
  const isMultiline = isJson || (!col.fk && suggestions.length === 0 && (draft.length > 64 || draft.includes("\n")));
  const isDirtyInModal = (isNull ? null : draft) !== originalValue;

  const [vw, setVw] = useState<number>(() => (typeof window !== "undefined" ? window.innerWidth : 1280));
  const [vh, setVh] = useState<number>(() => (typeof window !== "undefined" ? window.innerHeight : 820));

  useEffect(() => {
    const onResize = () => {
      setVw(window.innerWidth);
      setVh(window.innerHeight);
    };
    window.addEventListener("resize", onResize);
    return () => window.removeEventListener("resize", onResize);
  }, []);

  const basePopWidth =
    isMultiline || col.fk || isTimestamp ? 380 : suggestions.length > 0 ? 330 : 310;
  const popWidth = Math.max(
    240,
    Math.min(vw - 24, Math.max(basePopWidth, Math.min(440, Math.round(rect.width)))),
  );

  useLayoutEffect(() => {
    const el = rootRef.current;
    const estHeight = el?.offsetHeight || 220;
    const left = Math.max(12, Math.min(rect.left, vw - popWidth - 12));
    const fitsBelow = rect.bottom + 4 + estHeight <= vh - 12;
    const top = fitsBelow ? rect.top : Math.max(12, rect.bottom - estHeight);
    setPos({ left, top });
  }, [rect, popWidth, vw, vh, fkOptions.length, suggestions.length, isMultiline]);

  useEffect(() => {
    if (isMultiline) {
      textAreaRef.current?.focus();
      textAreaRef.current?.select();
    } else if (!isBool) {
      inputRef.current?.focus();
      inputRef.current?.select();
    }
  }, [isMultiline, isBool]);

  const validateValue = (nextNull: boolean, nextVal: string): { ok: true; val: string | null } | { ok: false; err: string } => {
    if (nextNull) {
      if (col.notNull) return { ok: false, err: tr("Esta columna no permite NULL.", "This column does not allow NULL.") };
      return { ok: true, val: null };
    }
    const trimmed = nextVal.trim();
    if (isNum) {
      if (!trimmed) {
        if (!col.notNull) return { ok: true, val: null };
        return { ok: false, err: tr("Ingresa un número válido.", "Enter a valid number.") };
      }
      if (isInt && !/^-?\d+$/.test(trimmed)) return { ok: false, err: tr("Ingresa un número entero válido.", "Enter a valid integer.") };
      if (!isInt && !/^-?\d+(\.\d+)?$/.test(trimmed)) return { ok: false, err: tr("Ingresa un número decimal válido.", "Enter a valid decimal number.") };
      return { ok: true, val: trimmed };
    }
    if (isJson && trimmed) {
      try {
        JSON.parse(trimmed);
      } catch {
        return { ok: false, err: tr("JSON inválido.", "Invalid JSON.") };
      }
    }
    return { ok: true, val: nextVal };
  };

  const validateAndCommit = (nextNull: boolean, nextVal: string, moveStep: -1 | 0 | 1 = 0) => {
    const res = validateValue(nextNull, nextVal);
    if (!res.ok) {
      setValidationErr(res.err);
      return false;
    }
    setValidationErr(null);
    onApply(res.val, moveStep);
    return true;
  };

  const validateAndCommitRef = useRef(validateAndCommit);
  validateAndCommitRef.current = validateAndCommit;

  useEffect(() => {
    const onPointerDown = (e: PointerEvent) => {
      if (rootRef.current && !rootRef.current.contains(e.target as Node)) {
        const cur = latestRef.current;
        const ok = validateAndCommitRef.current(cur.isNull, cur.draft, 0);
        if (!ok) {
          e.stopPropagation();
        }
      }
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.stopPropagation();
        onCancel();
      } else if (e.key === "Tab") {
        e.preventDefault();
        e.stopPropagation();
        const cur = latestRef.current;
        validateAndCommitRef.current(cur.isNull, cur.draft, e.shiftKey ? -1 : 1);
      }
    };
    window.addEventListener("pointerdown", onPointerDown, true);
    window.addEventListener("keydown", onKeyDown, true);
    return () => {
      window.removeEventListener("pointerdown", onPointerDown, true);
      window.removeEventListener("keydown", onKeyDown, true);
    };
  }, [onCancel]);

  useEffect(() => {
    if (!col.fk) return;
    let alive = true;
    setFkLoading(true);
    const t = window.setTimeout(() => {
      api
        .fkOptions(col.fk!.schema, col.fk!.table, col.fk!.column, isNull ? null : draft, sessionId)
        .then((opts) => {
          if (alive) setFkOptions(opts);
        })
        .catch(() => {
          if (alive) setFkOptions([]);
        })
        .finally(() => {
          if (alive) setFkLoading(false);
        });
    }, 120);
    return () => {
      alive = false;
      window.clearTimeout(t);
    };
  }, [col.fk, draft, isNull, sessionId]);

  const filteredSuggestions = useMemo(() => {
    if (suggestions.length === 0) return [];
    const q = draft.trim().toLowerCase();
    if (!q) return suggestions;
    const prefix = suggestions.filter((s) => s.toLowerCase().includes(q));
    return prefix.length > 0 ? prefix : suggestions;
  }, [suggestions, draft]);

  const typeBadge = col.fk
    ? `FK → ${col.fk.schema === "public" ? col.fk.table : `${col.fk.schema}.${col.fk.table}`}.${col.fk.column}`
    : col.type;

  return (
    <div
      ref={rootRef}
      style={{
        position: "fixed",
        left: pos.left,
        top: pos.top,
        width: popWidth,
        maxWidth: "calc(100vw - 24px)",
        maxHeight: "calc(100vh - 24px)",
        overflowY: "auto",
        zIndex: 120,
        background: "var(--pgs-card-solid)",
        border: "1px solid var(--pgs-accent)",
        borderRadius: 12,
        boxShadow: "0 18px 42px rgba(0,0,0,0.48)",
        padding: 12,
        display: "flex",
        flexDirection: "column",
        gap: 9,
      }}
      onClick={(e) => e.stopPropagation()}
      onDoubleClick={(e) => e.stopPropagation()}
    >
      {/* Cabecera compacta */}
      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
        <div style={{ display: "flex", alignItems: "center", gap: 5, minWidth: 0 }}>
          {col.isPk && <KeyRound size={12} color="var(--pgs-warn)" style={{ flexShrink: 0 }} />}
          {col.fk && <Link2 size={12} color="var(--pgs-accent)" style={{ flexShrink: 0 }} />}
          <span className="pgs-mono" style={{ fontWeight: 700, fontSize: 12, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
            {col.name}
          </span>
        </div>
        <span className="pgs-hint pgs-mono" style={{ fontSize: 10.5, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
          {typeBadge}
        </span>
      </div>

      {/* Control según tipo */}
      {isBool ? (
        <div style={{ display: "flex", gap: 6 }}>
          {(["true", "false"] as const).map((b) => {
            const active = !isNull && (draft.toLowerCase() === b || (b === "true" && draft === "t") || (b === "false" && draft === "f"));
            return (
              <button
                key={b}
                type="button"
                className={`pgs-btn pgs-btn-sm ${active ? "pgs-btn-primary" : ""}`}
                style={{ flex: 1, fontFamily: "var(--font-mono)" }}
                onClick={() => validateAndCommit(false, b)}
              >
                {b}
              </button>
            );
          })}
          {!col.notNull && (
            <button
              type="button"
              className={`pgs-btn pgs-btn-sm ${isNull ? "pgs-chip-accent" : ""}`}
              style={{ fontFamily: "var(--font-mono)" }}
              onClick={() => validateAndCommit(true, "")}
            >
              NULL
            </button>
          )}
        </div>
      ) : isMultiline ? (
        <textarea
          ref={textAreaRef}
          className="pgs-textarea pgs-mono"
          rows={4}
          style={{ width: "100%", fontSize: 12.5, resize: "vertical" }}
          placeholder={isNull ? "NULL" : ""}
          value={isNull ? "" : draft}
          onChange={(e) => {
            setIsNull(false);
            setDraft(e.target.value);
            setValidationErr(null);
          }}
          onKeyDown={(e) => {
            if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) {
              e.preventDefault();
              validateAndCommit(isNull, draft);
            }
          }}
        />
      ) : (
        <div style={{ display: "flex", flexDirection: "column", gap: 6 }}>
          <div style={{ display: "flex", gap: 6, alignItems: "center" }}>
            <input
              ref={inputRef}
              className="pgs-input pgs-mono"
              inputMode={isInt ? "numeric" : isNum ? "decimal" : "text"}
              style={{
                flex: 1,
                fontSize: 12.5,
                textAlign: isNum ? "right" : "left",
                height: 32,
              }}
              placeholder={isNull ? "NULL" : isTimestamp ? tr("AAAA-MM-DD HH:MM:SS.mmmmmm", "YYYY-MM-DD HH:MM:SS.mmmmmm") : isDate ? tr("AAAA-MM-DD", "YYYY-MM-DD") : ""}
              value={isNull ? "" : draft}
              onChange={(e) => {
                setIsNull(false);
                setDraft(e.target.value);
                setValidationErr(null);
              }}
              onKeyDown={(e) => {
                if (e.key === "Enter") {
                  e.preventDefault();
                  validateAndCommit(isNull, draft);
                }
              }}
            />

            {isDate && (
              <>
                <input
                  type="date"
                  className="pgs-input"
                  style={{ width: 34, height: 32, padding: "0 4px", cursor: "pointer" }}
                  value={/^\d{4}-\d{2}-\d{2}/.test(draft) ? draft.slice(0, 10) : ""}
                  onChange={(e) => {
                    if (!e.target.value) return;
                    setIsNull(false);
                    setDraft(e.target.value);
                    setValidationErr(null);
                  }}
                  title={tr("Elegir fecha en calendario", "Pick date from calendar")}
                />
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm"
                  onClick={() => {
                    setIsNull(false);
                    setDraft(nowDateSql());
                  }}
                >
                  {tr("Hoy", "Today")}
                </button>
              </>
            )}

            {isTimestamp && (
              <>
                <label
                  className="pgs-btn pgs-btn-sm pgs-btn-icon"
                  style={{ position: "relative", width: 32, height: 32, overflow: "hidden", cursor: "pointer" }}
                  title={tr("Selector fecha + hora + ms", "Date + time + ms picker")}
                >
                  <Calendar size={14} />
                  <input
                    type="datetime-local"
                    step="0.001"
                    value={toDatetimeLocalValue(draft)}
                    onChange={(e) => {
                      if (!e.target.value) return;
                      setIsNull(false);
                      setDraft(e.target.value.replace("T", " "));
                      setValidationErr(null);
                    }}
                    style={{ position: "absolute", inset: 0, opacity: 0, cursor: "pointer" }}
                  />
                </label>
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm"
                  onClick={() => {
                    setIsNull(false);
                    setDraft(nowTimestampSql());
                  }}
                >
                  {tr("Ahora", "Now")}
                </button>
              </>
            )}

            {isTime && (
              <>
                <input
                  type="time"
                  step="0.001"
                  className="pgs-input"
                  style={{ width: 34, height: 32, padding: "0 4px" }}
                  value={toTimeLocalValue(draft)}
                  onChange={(e) => {
                    if (!e.target.value) return;
                    setIsNull(false);
                    setDraft(e.target.value);
                    setValidationErr(null);
                  }}
                />
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm"
                  onClick={() => {
                    setIsNull(false);
                    setDraft(nowTimeSql());
                  }}
                >
                  {tr("Ahora", "Now")}
                </button>
              </>
            )}
          </div>

          {isTimestamp && (
            <div className="pgs-hint" style={{ fontSize: 10.5 }}>
              {tr("Conserva milisegundos/microsegundos y zona horaria al editar directo.", "Preserves milliseconds/microseconds and timezone when editing directly.")}
            </div>
          )}

          {/* Lista rápida para FK */}
          {col.fk && (
            <div
              style={{
                maxHeight: 155,
                overflowY: "auto",
                border: "1px solid var(--pgs-line)",
                borderRadius: 8,
                background: "var(--pgs-bg)",
                padding: 4,
                display: "flex",
                flexDirection: "column",
                gap: 2,
              }}
            >
              {fkLoading && fkOptions.length === 0 ? (
                <div className="pgs-hint" style={{ padding: "6px 8px", fontSize: 11.5 }}>
                  {tr(`Buscando registros en ${col.fk.table}…`, `Searching records in ${col.fk.table}…`)}
                </div>
              ) : fkOptions.length === 0 ? (
                <div className="pgs-hint" style={{ padding: "6px 8px", fontSize: 11.5 }}>
                  {tr(`Sin coincidencias en ${col.fk.table}`, `No matches in ${col.fk.table}`)}
                </div>
              ) : (
                fkOptions.map((opt) => {
                  const selected = !isNull && draft === opt.value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      onClick={() => validateAndCommit(false, opt.value)}
                      style={{
                        border: "none",
                        background: selected ? "var(--pgs-accent-soft)" : "transparent",
                        color: selected ? "var(--pgs-accent-text)" : "var(--pgs-text)",
                        borderRadius: 6,
                        padding: "5px 8px",
                        fontSize: 12,
                        textAlign: "left",
                        cursor: "pointer",
                        display: "flex",
                        alignItems: "center",
                        gap: 8,
                      }}
                    >
                      <span className="pgs-mono" style={{ color: "var(--pgs-accent)", fontWeight: 700, flexShrink: 0 }}>
                        #{opt.value}
                      </span>
                      <span style={{ flex: 1, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                        {opt.label}
                      </span>
                      {selected && <Check size={12} style={{ flexShrink: 0 }} />}
                    </button>
                  );
                })
              )}
            </div>
          )}

          {/* Lista rápida para valores frecuentes detectados */}
          {!col.fk && filteredSuggestions.length > 0 && (
            <div
              style={{
                maxHeight: 145,
                overflowY: "auto",
                border: "1px solid var(--pgs-line)",
                borderRadius: 8,
                background: "var(--pgs-bg)",
                padding: 4,
                display: "flex",
                flexDirection: "column",
                gap: 2,
              }}
            >
              {filteredSuggestions.map((opt) => {
                const selected = !isNull && draft === opt;
                return (
                  <button
                    key={opt}
                    type="button"
                    onClick={() => validateAndCommit(false, opt)}
                    className="pgs-mono"
                    style={{
                      border: "none",
                      background: selected ? "var(--pgs-accent-soft)" : "transparent",
                      color: selected ? "var(--pgs-accent-text)" : "var(--pgs-text)",
                      borderRadius: 6,
                      padding: "5px 8px",
                      fontSize: 12,
                      textAlign: "left",
                      cursor: "pointer",
                      display: "flex",
                      alignItems: "center",
                      justifyContent: "space-between",
                      gap: 8,
                    }}
                  >
                    <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                      {opt}
                    </span>
                    {selected && <Check size={12} style={{ flexShrink: 0 }} />}
                  </button>
                );
              })}
            </div>
          )}
        </div>
      )}

      {validationErr && (
        <div style={{ color: "var(--pgs-danger)", fontSize: 11.5 }}>{validationErr}</div>
      )}

      {/* Barra inferior: NULL / Revertir / Cancelar / Listo */}
      <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", justifyContent: "space-between", gap: 8, paddingTop: 2 }}>
        <div style={{ display: "flex", alignItems: "center", gap: 6, flexShrink: 0 }}>
          {!isBool && !col.notNull && (
            <button
              type="button"
              className={`pgs-btn pgs-btn-sm ${isNull ? "pgs-chip-accent" : ""}`}
              style={{ fontFamily: "var(--font-mono)", whiteSpace: "nowrap" }}
              onClick={() => validateAndCommit(true, "")}
              title={tr("Establecer NULL", "Set NULL")}
            >
              NULL
            </button>
          )}
          {(isDirty || isDirtyInModal) && (
            <button
              type="button"
              className="pgs-btn pgs-btn-sm pgs-btn-ghost"
              onClick={onRevert}
              title={tr("Revertir al valor guardado", "Revert to saved value")}
              style={{ whiteSpace: "nowrap" }}
            >
              <RotateCcw size={13} />
            </button>
          )}
        </div>

        <div style={{ display: "flex", alignItems: "center", gap: 6, flexShrink: 0, marginLeft: "auto" }}>
          <button
            type="button"
            className="pgs-btn pgs-btn-sm pgs-btn-ghost"
            onClick={onCancel}
            title={tr("Descartar edición de esta celda (Esc)", "Discard edit for this cell (Esc)")}
          >
            <X size={13} />
          </button>
          {!isBool && (
            <button
              type="button"
              className="pgs-btn pgs-btn-sm"
              style={{ whiteSpace: "nowrap" }}
              onClick={() => validateAndCommit(isNull, draft, 0)}
              title={tr("Guardar cambio en borrador local (Enter o clic fuera)", "Stage change in local draft (Enter or click outside)")}
            >
              <Check size={13} />
              <span>{tr("Listo", "Done")}</span>
            </button>
          )}
        </div>
      </div>
      {!isBool && (
        <div
          className="pgs-hint"
          style={{
            fontSize: 10.5,
            whiteSpace: "nowrap",
            overflow: "hidden",
            textOverflow: "ellipsis",
          }}
        >
          {tr("Tab: sig. celda · Enter: borrador · Esc: cancelar", "Tab: next cell · Enter: stage · Esc: cancel")}
        </div>
      )}
    </div>
  );
}
