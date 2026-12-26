import { useEffect, useMemo, useState } from "react";
import {
  ArrowUpRight,
  ChevronDown,
  ChevronRight,
  CornerDownRight,
  GitBranch,
  KeyRound,
  Search,
  Table2,
  X,
} from "lucide-react";
import type {
  ExplainedError,
  RelationExploreResponse,
  RelationNode,
  RelationPreviewRow,
  RowFilter,
} from "../types";
import { api, normalizeError } from "../api";
import { ErrorCard } from "./ErrorCard";
import { useI18n } from "../i18n";

interface Props {
  sessionId?: string | null;
  schema: string;
  table: string;
  refColumn: string;
  refValue: string | null;
  onJump: (schema: string, table: string, initialFilter?: RowFilter) => void;
  onClose: () => void;
}

function formatCountLabel(
  count: number | null,
  estRows: number,
  hasValue: boolean,
  tr: (es: string, en: string) => string,
): string {
  if (hasValue) {
    if (count === null) return "…";
    if (count === 0) return tr("Sin filas", "No rows");
    if (count > 5000) return tr("5,000+ filas", "5,000+ rows");
    if (count === 1) return tr("1 fila", "1 row");
    return `${count.toLocaleString()} ${tr("filas", "rows")}`;
  }
  if (estRows <= 0) return tr("Tabla", "Table");
  if (estRows >= 1000) return `~${(estRows / 1000).toFixed(1)}k est.`;
  return `~${estRows.toLocaleString()} est.`;
}

function nodeMatchesSearch(node: RelationNode, q: string): boolean {
  if (!q) return true;
  if (
    node.table.toLowerCase().includes(q) ||
    node.schema.toLowerCase().includes(q) ||
    node.column.toLowerCase().includes(q) ||
    node.pathLabel.toLowerCase().includes(q) ||
    (node.viaTable?.toLowerCase().includes(q) ?? false) ||
    node.constraint.toLowerCase().includes(q)
  ) {
    return true;
  }
  return node.previews.some((p) => p.label.toLowerCase().includes(q));
}

export function ReferencesModal({
  sessionId = null,
  schema,
  table,
  refColumn,
  refValue,
  onJump,
  onClose,
}: Props) {
  const { tr } = useI18n();
  const [probeInput, setProbeInput] = useState<string>(refValue ?? "");
  const [activeValue, setActiveValue] = useState<string | null>(refValue);
  const [search, setSearch] = useState<string>("");
  const [showEmpty, setShowEmpty] = useState<boolean>(false);
  const [data, setData] = useState<RelationExploreResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<ExplainedError | null>(null);

  useEffect(() => {
    setProbeInput(refValue ?? "");
    setActiveValue(refValue);
    setSearch("");
    setShowEmpty(false);
  }, [schema, table, refColumn, refValue]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  useEffect(() => {
    let alive = true;
    setLoading(true);
    setError(null);
    api
      .exploreRelations(schema, table, refColumn, activeValue, 3, sessionId)
      .then((res) => {
        if (alive) setData(res);
      })
      .catch((e) => {
        if (alive) setError(normalizeError(e));
      })
      .finally(() => {
        if (alive) setLoading(false);
      });
    return () => {
      alive = false;
    };
  }, [sessionId, schema, table, refColumn, activeValue]);

  const hasValue = Boolean(activeValue && activeValue.trim() !== "");
  const q = search.trim().toLowerCase();

  const { activeRoots, outgoingRoots, emptyNodes, childrenByParent } = useMemo(() => {
    const all = data?.nodes ?? [];
    const byParent = new Map<string, RelationNode[]>();
    const roots: RelationNode[] = [];

    for (const n of all) {
      if (n.parentId === null) {
        roots.push(n);
      } else {
        const list = byParent.get(n.parentId) ?? [];
        list.push(n);
        byParent.set(n.parentId, list);
      }
    }

    const subtreeMatches = (n: RelationNode): boolean => {
      if (nodeMatchesSearch(n, q)) return true;
      const kids = byParent.get(n.id) ?? [];
      return kids.some(subtreeMatches);
    };

    const filteredChildren = new Map<string, RelationNode[]>();
    for (const [pid, kids] of byParent.entries()) {
      const visibleKids = q ? kids.filter(subtreeMatches) : kids;
      visibleKids.sort((a, b) => (b.count ?? -1) - (a.count ?? -1) || a.depth - b.depth);
      filteredChildren.set(pid, visibleKids);
    }

    const visibleRoots = (q ? roots.filter(subtreeMatches) : roots).slice();
    const empty: RelationNode[] = [];
    const incomingActive: RelationNode[] = [];
    const outgoingActive: RelationNode[] = [];

    for (const r of visibleRoots) {
      if (hasValue && r.count === 0) {
        empty.push(r);
      } else if (r.direction === "outgoing") {
        outgoingActive.push(r);
      } else {
        incomingActive.push(r);
      }
    }

    incomingActive.sort((a, b) => (b.count ?? -1) - (a.count ?? -1) || a.table.localeCompare(b.table));
    outgoingActive.sort((a, b) => (b.count ?? -1) - (a.count ?? -1) || a.table.localeCompare(b.table));

    return {
      activeRoots: incomingActive,
      outgoingRoots: outgoingActive,
      emptyNodes: empty,
      childrenByParent: filteredChildren,
    };
  }, [data, q, hasValue]);

  const submitProbe = () => {
    const next = probeInput.trim();
    setActiveValue(next ? next : null);
  };

  const openNode = (node: RelationNode) => {
    if (hasValue && node.count === 0) return;
    const filter: RowFilter | undefined =
      hasValue && node.filterValue
        ? {
            column: node.column,
            type: node.columnType,
            op: node.filterOp,
            value: node.filterValue,
          }
        : undefined;
    onJump(node.schema, node.table, filter);
    onClose();
  };

  const openPreview = (node: RelationNode, p: RelationPreviewRow) => {
    if (p.pkColumn && p.pkValue !== null) {
      onJump(node.schema, node.table, {
        column: p.pkColumn,
        type: p.pkType || "text",
        op: "eq",
        value: p.pkValue,
      });
      onClose();
      return;
    }
    openNode(node);
  };

  const renderNodeTree = (node: RelationNode, indent = 0): React.ReactNode => {
    const kids = (childrenByParent.get(node.id) ?? []).filter((k) => !(hasValue && k.count === 0));
    const isEmpty = hasValue && node.count === 0;
    const targetName = node.schema === "public" ? node.table : `${node.schema}.${node.table}`;
    const isBridgeChild = indent > 0;

    return (
      <div key={node.id} style={{ display: "flex", flexDirection: "column", gap: 6 }}>
        <div
          style={{
            marginLeft: indent * 20,
            background: isBridgeChild ? "var(--pgs-card-solid)" : "var(--pgs-card)",
            border: "1px solid var(--pgs-line)",
            borderRadius: 10,
            padding: "10px 12px",
            opacity: isEmpty ? 0.55 : 1,
            display: "flex",
            flexDirection: "column",
            gap: 8,
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: 10 }}>
            <button
              type="button"
              disabled={isEmpty}
              onClick={() => openNode(node)}
              style={{
                flex: 1,
                minWidth: 0,
                display: "flex",
                alignItems: "center",
                gap: 10,
                border: "none",
                background: "transparent",
                padding: 0,
                color: "inherit",
                textAlign: "left",
                cursor: isEmpty ? "default" : "pointer",
              }}
            >
              <span
                style={{
                  width: 30,
                  height: 30,
                  borderRadius: 8,
                  background: isBridgeChild ? "var(--pgs-info-soft, rgba(59,130,246,0.14))" : "var(--pgs-accent-soft)",
                  color: isBridgeChild ? "var(--pgs-info, #60a5fa)" : "var(--pgs-accent)",
                  display: "grid",
                  placeItems: "center",
                  flexShrink: 0,
                }}
              >
                {isBridgeChild ? <CornerDownRight size={15} /> : <Table2 size={15} />}
              </span>
              <div style={{ flex: 1, minWidth: 0 }}>
                <div style={{ display: "flex", alignItems: "center", gap: 6, flexWrap: "wrap" }}>
                  <span className="pgs-mono" style={{ fontWeight: 700, fontSize: 13 }}>
                    {targetName}
                  </span>
                  <span
                    className={`pgs-chip ${node.depth > 1 ? "pgs-chip-accent" : ""}`}
                    style={{ fontSize: 10.5, padding: "1px 6px" }}
                  >
                    {node.direction === "outgoing_via"
                      ? tr(`Relacionado · Salto ${node.depth}`, `Related · Hop ${node.depth}`)
                      : node.direction === "outgoing"
                      ? tr("FK directa", "Direct FK")
                      : tr(`Uso · Salto ${node.depth}`, `Ref · Hop ${node.depth}`)}
                  </span>
                </div>
                <div className="pgs-hint pgs-mono" style={{ fontSize: 11, marginTop: 2, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                  {node.pathLabel}
                </div>
              </div>
              <span
                className={`pgs-chip ${hasValue && (node.count ?? 0) > 0 ? "pgs-chip-accent" : ""}`}
                style={{ fontSize: 11, flexShrink: 0 }}
              >
                {formatCountLabel(node.count, node.estRows, hasValue, tr)}
              </span>
              {!isEmpty && <ArrowUpRight size={15} style={{ color: "var(--pgs-text-3)", flexShrink: 0 }} />}
            </button>
          </div>

          {hasValue && node.previews.length > 0 && (
            <div style={{ display: "flex", flexWrap: "wrap", gap: 6, paddingLeft: 40 }}>
              {node.previews.map((p, idx) => (
                <button
                  key={idx}
                  type="button"
                  onClick={() => openPreview(node, p)}
                  title={
                    p.pkColumn && p.pkValue !== null
                      ? tr(`Abrir fila ${targetName}.${p.pkColumn} = ${p.pkValue}`, `Open row ${targetName}.${p.pkColumn} = ${p.pkValue}`)
                      : tr(`Abrir ${targetName}`, `Open ${targetName}`)
                  }
                  style={{
                    border: "1px solid var(--pgs-line)",
                    background: "var(--pgs-bg)",
                    color: "var(--pgs-text-2)",
                    borderRadius: 6,
                    padding: "3px 8px",
                    fontSize: 11.5,
                    cursor: "pointer",
                    display: "inline-flex",
                    alignItems: "center",
                    gap: 5,
                    maxWidth: "100%",
                  }}
                >
                  {p.pkValue !== null && (
                    <span className="pgs-mono" style={{ color: "var(--pgs-accent)", fontWeight: 600 }}>
                      #{p.pkValue}
                    </span>
                  )}
                  <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", maxWidth: 260 }}>
                    {p.label}
                  </span>
                </button>
              ))}
              {(node.count ?? 0) > node.previews.length && (
                <button
                  type="button"
                  onClick={() => openNode(node)}
                  style={{
                    border: "none",
                    background: "transparent",
                    color: "var(--pgs-accent-text)",
                    fontSize: 11.5,
                    cursor: "pointer",
                    padding: "3px 6px",
                    fontWeight: 600,
                  }}
                >
                  {tr(`Ver todos (${(node.count ?? 0).toLocaleString()}) →`, `View all (${(node.count ?? 0).toLocaleString()}) →`)}
                </button>
              )}
            </div>
          )}
        </div>

        {kids.map((k) => renderNodeTree(k, Math.min(indent + 1, 2)))}
      </div>
    );
  };

  const totalMatches = data?.nodes.length ?? 0;

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div
        className="modal-card"
        style={{ width: "min(680px, 100%)" }}
        onClick={(e) => e.stopPropagation()}
      >
        <div
          style={{
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
            padding: "14px 18px",
            borderBottom: "1px solid var(--pgs-line)",
            gap: 12,
          }}
        >
          <div style={{ display: "flex", alignItems: "center", gap: 10, minWidth: 0 }}>
            <GitBranch size={18} style={{ color: "var(--pgs-accent)", flexShrink: 0 }} />
            <div style={{ minWidth: 0 }}>
              <div style={{ fontWeight: 700, fontSize: 15 }}>{tr("Explorador de relaciones", "Relations explorer")}</div>
              <div className="pgs-hint pgs-mono" style={{ fontSize: 12, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                {schema === "public" ? table : `${schema}.${table}`}.{data?.originColumn || refColumn}
                {hasValue ? ` = ${activeValue}` : ""}
                {data?.originSummary ? ` · ${data.originSummary}` : ""}
              </div>
            </div>
          </div>
          <button className="pgs-btn pgs-btn-sm pgs-btn-ghost" onClick={onClose} aria-label={tr("Cerrar", "Close")}>
            <X size={16} />
          </button>
        </div>

        {/* Barra concentrada de búsqueda de tablas y prueba por valor */}
        <div
          style={{
            padding: "10px 18px",
            borderBottom: "1px solid var(--pgs-line)",
            display: "flex",
            flexWrap: "wrap",
            gap: 8,
            background: "var(--pgs-card)",
          }}
        >
          <div style={{ position: "relative", flex: "1 1 200px", display: "flex", alignItems: "center" }}>
            <Search size={14} style={{ position: "absolute", left: 10, color: "var(--pgs-text-3)" }} />
            <input
              className="pgs-input"
              style={{ paddingLeft: 30, width: "100%", height: 32, fontSize: 12.5 }}
              placeholder={tr("Filtrar tabla, columna o ruta...", "Filter table, column or path...")}
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
          </div>

          <div style={{ display: "flex", alignItems: "center", gap: 6, flex: "1 1 230px" }}>
            <div style={{ position: "relative", flex: 1, display: "flex", alignItems: "center" }}>
              <KeyRound size={13} style={{ position: "absolute", left: 10, color: "var(--pgs-warn)" }} />
              <input
                className="pgs-input pgs-mono"
                style={{ paddingLeft: 28, width: "100%", height: 32, fontSize: 12.5 }}
                placeholder={tr(`Valor de ${data?.originColumn || refColumn} (ej. ID)...`, `Value of ${data?.originColumn || refColumn} (e.g. ID)...`)}
                value={probeInput}
                onChange={(e) => setProbeInput(e.target.value)}
                onKeyDown={(e) => e.key === "Enter" && submitProbe()}
              />
            </div>
            <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-primary" onClick={submitProbe}>
              {tr("Rastrear", "Trace")}
            </button>
            {hasValue && (
              <button
                type="button"
                className="pgs-btn pgs-btn-sm pgs-btn-ghost"
                onClick={() => {
                  setProbeInput("");
                  setActiveValue(null);
                }}
                title={tr("Quitar filtro de valor y ver solo el mapa de relaciones", "Clear value filter and show relation map only")}
              >
                <X size={14} />
              </button>
            )}
          </div>
        </div>

        <div style={{ padding: 16, overflowY: "auto", maxHeight: "66vh", display: "flex", flexDirection: "column", gap: 14 }}>
          {error && <ErrorCard error={error} />}

          {loading && (
            <div className="pgs-hint" style={{ padding: 20, textAlign: "center" }}>
              {hasValue
                ? tr("Rastreando coincidencias y entidades conectadas en el grafo de llaves…", "Tracing matches and connected entities in the foreign-key graph…")
                : tr("Analizando grafo de llaves foráneas y tablas conectadas…", "Analyzing foreign-key graph and connected tables…")}
            </div>
          )}

          {!loading && !error && totalMatches === 0 && (
            <div className="empty-state" style={{ minHeight: 150 }}>
              <GitBranch size={24} style={{ color: "var(--pgs-text-3)" }} />
              <p>{tr("Ninguna otra tabla tiene llaves foráneas conectadas con esta columna.", "No other tables have foreign keys connected to this column.")}</p>
            </div>
          )}

          {!loading && !error && totalMatches > 0 && (
            <>
              {activeRoots.length > 0 && (
                <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
                  <div className="pgs-section-title" style={{ margin: 0 }}>
                    {hasValue
                      ? tr("Donde aparece este registro y lo que arrastra", "Where this record appears and related entities")
                      : tr("Donde se usa y entidades conectadas", "Where it is referenced and connected entities")}
                  </div>
                  {activeRoots.map((r) => renderNodeTree(r, 0))}
                </div>
              )}

              {outgoingRoots.length > 0 && (
                <div style={{ display: "flex", flexDirection: "column", gap: 8 }}>
                  <div className="pgs-section-title" style={{ margin: 0 }}>
                    {tr("Referencias salientes desde esta tabla", "Outgoing references from this table")}
                  </div>
                  {outgoingRoots.map((r) => renderNodeTree(r, 0))}
                </div>
              )}

              {hasValue && activeRoots.length === 0 && outgoingRoots.length === 0 && (
                <div className="empty-state" style={{ minHeight: 120 }}>
                  <Search size={22} style={{ color: "var(--pgs-text-3)" }} />
                  <p>
                    {q
                      ? tr("Ninguna relación coincide con ese filtro de texto.", "No relations match that text filter.")
                      : tr(
                          `No se encontraron filas conectadas para ${data?.originColumn || refColumn} = ${activeValue}.`,
                          `No connected rows found for ${data?.originColumn || refColumn} = ${activeValue}.`,
                        )}
                  </p>
                </div>
              )}

              {hasValue && emptyNodes.length > 0 && (
                <div>
                  <button
                    type="button"
                    className="pgs-btn pgs-btn-sm pgs-btn-ghost"
                    onClick={() => setShowEmpty((v) => !v)}
                    style={{ width: "100%", justifyContent: "space-between" }}
                  >
                    <span>{tr(`Tablas conectadas sin coincidencias para este valor (${emptyNodes.length})`, `Connected tables with no matches for this value (${emptyNodes.length})`)}</span>
                    {showEmpty ? <ChevronDown size={14} /> : <ChevronRight size={14} />}
                  </button>
                  {showEmpty && (
                    <div style={{ display: "flex", flexDirection: "column", gap: 6, marginTop: 8 }}>
                      {emptyNodes.map((n) => renderNodeTree(n, 0))}
                    </div>
                  )}
                </div>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
}
