import { useCallback, useEffect, useRef, useState } from "react";
import {
  Check,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Download,
  Filter,
  KeyRound,
  Layers,
  Plus,
  RefreshCw,
  RotateCcw,
  Trash2,
  X,
} from "lucide-react";
import type {
  ColumnInfo,
  ExplainedError,
  FilterOp,
  RowFilter,
  RowSort,
  TableDetail,
  TableInfo,
} from "../types";
import { api, normalizeError, type BrowseResponse, type RowCellChange, type RowKey } from "../api";
import {
  buildAddColumnSql,
  buildDropColumnSql,
  buildDropTableSql,
  buildTruncateSql,
  formatBytes,
  ident,
  isNumericType,
  literal,
  tableRef,
  TYPE_OPTIONS,
} from "../utils/sql";
import { DataGrid } from "../components/DataGrid";
import { ErrorCard } from "../components/ErrorCard";
import { RowInspector } from "../components/RowInspector";
import { ConfirmSqlModal } from "../components/ConfirmSqlModal";
import { ReferencesModal } from "../components/ReferencesModal";
import { PgsSelect } from "../components/PgsSelect";
import { useI18n } from "../i18n";

const PAGE_SIZE = 100;

const FILTER_OPS: { value: FilterOp; es: string; en: string; needsValue: boolean }[] = [
  { value: "eq", es: "es igual a", en: "equals", needsValue: true },
  { value: "ne", es: "es distinto de", en: "not equals", needsValue: true },
  { value: "contains", es: "contiene", en: "contains", needsValue: true },
  { value: "starts_with", es: "empieza con", en: "starts with", needsValue: true },
  { value: "gt", es: "mayor que", en: "greater than", needsValue: true },
  { value: "ge", es: "mayor o igual que", en: "greater or equal", needsValue: true },
  { value: "lt", es: "menor que", en: "less than", needsValue: true },
  { value: "le", es: "menor o igual que", en: "less or equal", needsValue: true },
  { value: "in", es: "está en (lista)", en: "in (list)", needsValue: true },
  { value: "is_null", es: "está vacío (NULL)", en: "is NULL", needsValue: false },
  { value: "not_null", es: "no está vacío", en: "is not NULL", needsValue: false },
];

interface Props {
  sessionId?: string | null;
  table: TableInfo;
  initialFilter?: RowFilter | null;
  initialFilters?: RowFilter[];
  initialSort?: RowSort | null;
  initialPage?: number;
  initialSubtab?: "data" | "structure";
  refreshSignal?: number;
  onTabStateChange?: (state: {
    filters: RowFilter[];
    sort: RowSort | null;
    page: number;
    subtab: "data" | "structure";
  }) => void;
  onJumpToTable: (schema: string, tableName: string, initialFilter?: RowFilter) => void;
  onRefreshCatalog: () => Promise<void>;
  onTableDropped: () => void;
  onToast: (msg: string) => void;
}

export function TableView({
  sessionId = null,
  table,
  initialFilter = null,
  initialFilters,
  initialSort = null,
  initialPage = 0,
  initialSubtab = "data",
  refreshSignal = 0,
  onTabStateChange,
  onJumpToTable,
  onRefreshCatalog,
  onTableDropped,
  onToast,
}: Props) {
  const { lang, tr } = useI18n();
  const [tab, setTab] = useState<"data" | "structure">(initialSubtab);
  const [detail, setDetail] = useState<TableDetail | null>(null);
  const [browse, setBrowse] = useState<BrowseResponse | null>(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<ExplainedError | null>(null);

  const [filters, setFilters] = useState<RowFilter[]>(() =>
    initialFilters && initialFilters.length > 0
      ? initialFilters
      : initialFilter
        ? [initialFilter]
        : [],
  );
  const [showFilterForm, setShowFilterForm] = useState(false);
  const [draftCol, setDraftCol] = useState("");
  const [draftOp, setDraftOp] = useState<FilterOp>("contains");
  const [draftVal, setDraftVal] = useState("");

  const [sort, setSort] = useState<RowSort | null>(initialSort);
  const [page, setPage] = useState(initialPage);

  const [inspector, setInspector] = useState<
    { mode: "edit"; rowIndex: number } | { mode: "insert" } | null
  >(null);
  const [selectedRowIdx, setSelectedRowIdx] = useState<number | null>(null);
  const [pendingEdits, setPendingEdits] = useState<Record<number, Record<string, string | null>>>({});
  const [confirmBatch, setConfirmBatch] = useState<{
    sql: string;
    rowCount: number;
    cellCount: number;
    updates: { key: RowKey; changes: RowCellChange[] }[];
  } | null>(null);
  const [batchBusy, setBatchBusy] = useState(false);
  const [colSuggestions, setColSuggestions] = useState<Record<string, string[]>>({});
  const [refsModal, setRefsModal] = useState<{ column: string; value: string | null } | null>(null);
  const [partitionsOpen, setPartitionsOpen] = useState(false);

  const [confirmDdl, setConfirmDdl] = useState<{
    title: string;
    description: string;
    sql: string;
    confirmLabel: string;
    after?: "refresh" | "dropped";
  } | null>(null);
  const [ddlBusy, setDdlBusy] = useState(false);

  const [addingCol, setAddingCol] = useState(false);
  const [newColName, setNewColName] = useState("");
  const [newColType, setNewColType] = useState("text");
  const [newColNotNull, setNewColNotNull] = useState(false);
  const [newColDef, setNewColDef] = useState("");

  const editable = table.kind === "table" || table.kind === "partitioned";

  const loadRows = useCallback(
    async (
      td: TableDetail,
      activeFilters: RowFilter[],
      activeSort: RowSort | null,
      pageNum: number,
    ) => {
      setLoading(true);
      setError(null);
      try {
        const hasPk = td.columns.some((c) => c.isPk);
        const includeCtid = editable && !hasPk;
        const res = await api.browseRows({
          sessionId,
          schema: td.table.schema,
          table: td.table.name,
          columns: td.columns.map((c) => [c.name, c.type]),
          filters: activeFilters,
          sort: activeSort,
          limit: PAGE_SIZE,
          offset: pageNum * PAGE_SIZE,
          includeCtid,
        });
        setBrowse(res);
        setPendingEdits({});
        setSelectedRowIdx(null);
      } catch (e) {
        setError(normalizeError(e));
      } finally {
        setLoading(false);
      }
    },
    [editable, sessionId],
  );

  const loadAll = useCallback(async () => {
    setLoading(true);
    setError(null);
    setInspector(null);
    try {
      const td = await api.tableDetail(table, sessionId);
      setDetail(td);
      setDraftCol(td.columns[0]?.name || "");
      await loadRows(td, filters, sort, page);
    } catch (e) {
      setError(normalizeError(e));
      setLoading(false);
    }
  }, [sessionId, table, filters, sort, page, loadRows]);

  const onTabStateChangeRef = useRef(onTabStateChange);
  onTabStateChangeRef.current = onTabStateChange;

  useEffect(() => {
    onTabStateChangeRef.current?.({ filters, sort, page, subtab: tab });
  }, [filters, sort, page, tab]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const lastRefreshSignalRef = useRef(refreshSignal);
  useEffect(() => {
    if (refreshSignal > 0 && refreshSignal !== lastRefreshSignalRef.current) {
      lastRefreshSignalRef.current = refreshSignal;
      void loadAll();
    }
  }, [refreshSignal, loadAll]);

  useEffect(() => {
    setColSuggestions({});
  }, [sessionId, table.schema, table.name]);

  useEffect(() => {
    if (!detail || !editable) return;
    let alive = true;
    api
      .columnSuggestions(table.schema, table.name, sessionId)
      .then((map) => {
        if (alive) setColSuggestions(map);
      })
      .catch(() => {
        // sugerencias opcionales: no bloquear tabla
      });
    return () => {
      alive = false;
    };
  }, [detail, editable, sessionId, table.schema, table.name]);

  const handleSort = (col: string) => {
    setPage(0);
    setSort((prev) => {
      if (!prev || prev.column !== col) return { column: col, asc: true };
      if (prev.asc) return { column: col, asc: false };
      return null;
    });
  };

  const addFilter = () => {
    if (!detail) return;
    const colInfo = detail.columns.find((c) => c.name === draftCol) ?? detail.columns[0];
    if (!colInfo) return;
    const opMeta = FILTER_OPS.find((o) => o.value === draftOp)!;
    if (opMeta.needsValue && !draftVal.trim()) return;
    setFilters((prev) => [
      ...prev,
      { column: colInfo.name, type: colInfo.type, op: draftOp, value: draftVal.trim() },
    ]);
    setDraftVal("");
    setPage(0);
    setShowFilterForm(false);
  };

  const removeFilter = (idx: number) => {
    setFilters((prev) => prev.filter((_, i) => i !== idx));
    setPage(0);
  };

  const handleExportCsv = async () => {
    if (!browse) return;
    const cols = browse.hasCtid
      ? browse.result.columns.slice(0, -1).map((c) => c.name)
      : browse.result.columns.map((c) => c.name);
    const rows = browse.hasCtid
      ? browse.result.rows.map((r) => r.slice(0, -1))
      : browse.result.rows;
    try {
      const saved = await api.exportCsv(`${table.name}.csv`, cols, rows);
      if (saved) onToast(`Exportado ${table.name}.csv`);
    } catch (e) {
      setError(normalizeError(e));
    }
  };

  const handleSaveEdit = async (changes: RowCellChange[], key: RowKey) => {
    await api.updateRow(table.schema, table.name, changes, key, sessionId);
    onToast("Fila actualizada");
    if (detail) await loadRows(detail, filters, sort, page);
  };

  const handleSaveInsert = async (values: RowCellChange[]) => {
    await api.insertRow(table.schema, table.name, values, sessionId);
    onToast("Fila insertada");
    if (detail) await loadRows(detail, filters, sort, page);
  };

  const handleDeleteRow = async (key: RowKey) => {
    await api.deleteRow(table.schema, table.name, key, sessionId);
    onToast("Fila borrada");
    if (detail) await loadRows(detail, filters, sort, page);
  };

  const dirtyRowEntries = Object.entries(pendingEdits).filter(
    ([, cols]) => Object.keys(cols).length > 0,
  );
  const dirtyCellCount = dirtyRowEntries.reduce(
    (acc, [, cols]) => acc + Object.keys(cols).length,
    0,
  );

  const stageCellEdit = (rowIndex: number, colName: string, nextVal: string | null) => {
    if (!browse) return;
    const colIdx = browse.result.columns.findIndex((c) => c.name === colName);
    const orig = colIdx >= 0 ? browse.result.rows[rowIndex]?.[colIdx] ?? null : null;
    setPendingEdits((prev) => {
      const next = { ...prev };
      const rowMap = { ...(next[rowIndex] || {}) };
      if (nextVal === orig) {
        delete rowMap[colName];
      } else {
        rowMap[colName] = nextVal;
      }
      if (Object.keys(rowMap).length === 0) {
        delete next[rowIndex];
      } else {
        next[rowIndex] = rowMap;
      }
      return next;
    });
  };

  const revertCellEdit = (rowIndex: number, colName: string) => {
    setPendingEdits((prev) => {
      if (!prev[rowIndex]) return prev;
      const next = { ...prev };
      const rowMap = { ...next[rowIndex] };
      delete rowMap[colName];
      if (Object.keys(rowMap).length === 0) delete next[rowIndex];
      else next[rowIndex] = rowMap;
      return next;
    });
  };

  const openConfirmBatchModal = () => {
    if (!detail || !browse || dirtyCellCount === 0) return;
    const pkCols = detail.columns.filter((c) => c.isPk);
    const updates: { key: RowKey; changes: RowCellChange[] }[] = [];
    const sqlLines: string[] = [];
    const tbl = tableRef(detail.table.schema, detail.table.name);

    const fmtVal = (ty: string, v: string | null) =>
      v === null ? "NULL" : isNumericType(ty) && /^-?\d+(\.\d+)?$/.test(v.trim()) ? v.trim() : literal(v);

    for (const [idxStr, colMap] of dirtyRowEntries) {
      const rowIdx = Number(idxStr);
      const row = browse.result.rows[rowIdx];
      if (!row) continue;

      const changes: RowCellChange[] = [];
      const setPreviews: string[] = [];
      for (const [colName, val] of Object.entries(colMap)) {
        const colInfo = detail.columns.find((c) => c.name === colName);
        const ty = colInfo?.type ?? "text";
        changes.push({ column: colName, type: ty, value: val });
        setPreviews.push(`${ident(colName)} = ${fmtVal(ty, val)}`);
      }
      if (changes.length === 0) continue;

      let key: RowKey;
      let wherePreview: string;
      if (pkCols.length > 0) {
        key = {
          cols: pkCols.map((c) => {
            const ci = detail.columns.findIndex((x) => x.name === c.name);
            return { column: c.name, type: c.type, value: row[ci] ?? null };
          }),
          ctid: null,
        };
        wherePreview = key.cols
          .map((k) =>
            k.value === null ? `${ident(k.column)} IS NULL` : `${ident(k.column)} = ${fmtVal(k.type, k.value)}`,
          )
          .join(" AND ");
      } else {
        const ctid = browse.hasCtid ? row[row.length - 1] ?? null : null;
        key = { cols: [], ctid };
        wherePreview = `ctid = ${literal(ctid)}`;
      }

      updates.push({ key, changes });
      sqlLines.push(`UPDATE ${tbl} SET ${setPreviews.join(", ")} WHERE ${wherePreview};`);
    }

    if (updates.length === 0) return;
    setConfirmBatch({
      sql: sqlLines.join("\n"),
      rowCount: updates.length,
      cellCount: dirtyCellCount,
      updates,
    });
  };

  const runConfirmedBatch = async () => {
    if (!confirmBatch) return;
    setBatchBusy(true);
    try {
      await api.updateRowsBatch(table.schema, table.name, confirmBatch.updates, sessionId);
      const rowsN = confirmBatch.rowCount;
      setConfirmBatch(null);
      setPendingEdits({});
      onToast(rowsN === 1 ? "1 fila actualizada" : `${rowsN} filas actualizadas`);
      if (detail) await loadRows(detail, filters, sort, page);
    } catch (e) {
      setError(normalizeError(e));
      setConfirmBatch(null);
    } finally {
      setBatchBusy(false);
    }
  };

  const runConfirmedDdl = async () => {
    if (!confirmDdl) return;
    setDdlBusy(true);
    try {
      await api.runTransaction([confirmDdl.sql], sessionId);
      const after = confirmDdl.after;
      setConfirmDdl(null);
      if (after === "dropped") {
        onToast(`Tabla ${table.name} borrada`);
        await onRefreshCatalog();
        onTableDropped();
      } else {
        onToast("Cambio aplicado");
        await onRefreshCatalog();
        await loadAll();
      }
    } catch (e) {
      setError(normalizeError(e));
      setConfirmDdl(null);
    } finally {
      setDdlBusy(false);
    }
  };

  const handleAddColumn = async () => {
    if (!newColName.trim()) return;
    const sql = buildAddColumnSql(table, {
      name: newColName.trim(),
      type: newColType,
      notNull: newColNotNull,
      defaultVal: newColDef.trim(),
      unique: false,
      pk: false,
    });
    setAddingCol(false);
    setNewColName("");
    setNewColDef("");
    setConfirmDdl({
      title: tr("Agregar columna", "Add column"),
      description: tr(`Se agregará la columna «${newColName.trim()}» a ${table.name}.`, `Column "${newColName.trim()}" will be added to ${table.name}.`),
      sql,
      confirmLabel: tr("Agregar columna", "Add column"),
      after: "refresh",
    });
  };

  const openDropColumn = (col: ColumnInfo) => {
    setConfirmDdl({
      title: tr(`Borrar columna «${col.name}»`, `Drop column "${col.name}"`),
      description: tr("Se perderán todos los datos almacenados en esta columna.", "All data stored in this column will be lost."),
      sql: buildDropColumnSql(table, col),
      confirmLabel: tr("Borrar columna", "Drop column"),
      after: "refresh",
    });
  };

  const totalText =
    browse?.totalCount != null
      ? `${browse.totalCount.toLocaleString(lang === "es" ? "es-MX" : "en-US")} ${tr("filas", "rows")}`
      : `~${table.estRows.toLocaleString(lang === "es" ? "es-MX" : "en-US")} ${tr("filas", "rows")}`;

  return (
    <div style={{ display: "flex", flex: 1, minHeight: 0, overflow: "hidden", position: "relative" }}>
      <div style={{ flex: 1, minWidth: 0, display: "flex", flexDirection: "column", overflow: "hidden" }}>
        {/* Toolbar superior */}
        <div className="toolbar">
          <div className="toolbar-group">
            <div className="segmented">
              <button
                type="button"
                className={`segmented-btn ${tab === "data" ? "active" : ""}`}
                onClick={() => setTab("data")}
              >
                {tr("Datos", "Data")}
              </button>
              <button
                type="button"
                className={`segmented-btn ${tab === "structure" ? "active" : ""}`}
                onClick={() => setTab("structure")}
              >
                {tr("Estructura", "Structure")}
              </button>
            </div>
            <span className="pgs-chip pgs-mono">{totalText}</span>
            {table.sizeBytes > 0 && <span className="pgs-chip">{formatBytes(table.sizeBytes)}</span>}
            {browse && <span className="pgs-chip pgs-mono">{browse.result.millis} ms</span>}
          </div>

          <div className="toolbar-group">
            {tab === "data" && (
              <>
                {dirtyCellCount > 0 && (
                  <>
                    <button
                      type="button"
                      className="pgs-btn pgs-btn-sm pgs-btn-ghost"
                      onClick={() => setPendingEdits({})}
                      title={tr("Descartar todos los cambios pendientes en esta página", "Discard all pending changes on this page")}
                    >
                      <RotateCcw size={14} />
                      <span>{tr("Descartar", "Discard")}</span>
                    </button>
                    <button
                      type="button"
                      className="pgs-btn pgs-btn-sm pgs-btn-primary"
                      onClick={openConfirmBatchModal}
                    >
                      <Check size={14} />
                      <span>{tr(`Aplicar cambios (${dirtyCellCount})`, `Apply changes (${dirtyCellCount})`)}</span>
                    </button>
                  </>
                )}
                <button
                  type="button"
                  className={`pgs-btn pgs-btn-sm ${showFilterForm ? "pgs-chip-accent" : ""}`}
                  onClick={() => setShowFilterForm((v) => !v)}
                >
                  <Filter size={14} />
                  <span>{tr("Filtrar", "Filter")}</span>
                </button>
                <button type="button" className="pgs-btn pgs-btn-sm" onClick={handleExportCsv} disabled={!browse}>
                  <Download size={14} />
                  <span>CSV</span>
                </button>
                {editable && (
                  <button
                    type="button"
                    className="pgs-btn pgs-btn-sm pgs-btn-primary"
                    onClick={() => setInspector({ mode: "insert" })}
                  >
                    <Plus size={14} />
                    <span>{tr("Nueva fila", "New row")}</span>
                  </button>
                )}
              </>
            )}
            <button
              type="button"
              className="pgs-btn pgs-btn-icon pgs-btn-sm"
              onClick={() => void loadAll()}
              disabled={loading}
              title={tr("Recargar", "Reload")}
            >
              <RefreshCw size={14} />
            </button>
          </div>
        </div>

        {/* Barra de filtros activos / nuevo filtro */}
        {tab === "data" && (showFilterForm || filters.length > 0) && (
          <div
            style={{
              padding: "8px 16px",
              borderBottom: "1px solid var(--pgs-line)",
              background: "var(--pgs-sunken)",
              display: "flex",
              flexDirection: "column",
              gap: 8,
            }}
          >
            {showFilterForm && detail && (
              <div style={{ display: "flex", flexWrap: "wrap", gap: 8, alignItems: "center" }}>
                <PgsSelect
                  mono
                  style={{ width: 190 }}
                  menuMinWidth={240}
                  value={draftCol}
                  options={detail.columns.map((c) => ({
                    value: c.name,
                    label: c.name,
                    hint: c.type,
                  }))}
                  onChange={setDraftCol}
                />
                <PgsSelect
                  style={{ width: 190 }}
                  menuMinWidth={210}
                  value={draftOp}
                  options={FILTER_OPS.map((o) => ({ value: o.value, label: tr(o.es, o.en) }))}
                  onChange={(v) => setDraftOp(v as FilterOp)}
                />
                {FILTER_OPS.find((o) => o.value === draftOp)?.needsValue && (
                  <input
                    className="pgs-input pgs-mono"
                    style={{ width: 220 }}
                    placeholder={tr("Valor...", "Value...")}
                    value={draftVal}
                    onChange={(e) => setDraftVal(e.target.value)}
                    onKeyDown={(e) => e.key === "Enter" && addFilter()}
                  />
                )}
                <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-primary" onClick={addFilter}>
                  {tr("Aplicar filtro", "Apply filter")}
                </button>
              </div>
            )}

            {filters.length > 0 && (
              <div style={{ display: "flex", flexWrap: "wrap", gap: 6, alignItems: "center" }}>
                {filters.map((f, i) => {
                  const foundOp = FILTER_OPS.find((o) => o.value === f.op);
                  const opLabel = foundOp ? tr(foundOp.es, foundOp.en) : f.op;
                  let displayVal = f.value;
                  if (f.op === "in" && f.value.startsWith("[")) {
                    try {
                      const arr = JSON.parse(f.value);
                      if (Array.isArray(arr)) {
                        displayVal = arr.length > 4
                          ? `(${arr.slice(0, 4).join(", ")}, … +${arr.length - 4})`
                          : `(${arr.join(", ")})`;
                      }
                    } catch {
                      // mantener valor original
                    }
                  }
                  return (
                    <span key={i} className="pgs-chip pgs-chip-accent">
                      <span className="pgs-mono">{f.column}</span>
                      <span>{opLabel}</span>
                      {displayVal && <strong className="pgs-mono">{displayVal}</strong>}
                      <button
                        type="button"
                        onClick={() => removeFilter(i)}
                        style={{ border: "none", background: "transparent", color: "inherit", cursor: "pointer", padding: 0, display: "flex" }}
                        aria-label={tr("Quitar filtro", "Remove filter")}
                      >
                        <X size={13} />
                      </button>
                    </span>
                  );
                })}
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm pgs-btn-ghost"
                  onClick={() => {
                    setFilters([]);
                    setPage(0);
                  }}
                >
                  {tr("Limpiar filtros", "Clear filters")}
                </button>
              </div>
            )}
          </div>
        )}

        {error && (
          <div style={{ padding: 14 }}>
            <ErrorCard error={error} onDismiss={() => setError(null)} />
          </div>
        )}

        {tab === "data" ? (
          <>
            {browse ? (
              <DataGrid
                sessionId={sessionId}
                columns={browse.result.columns}
                rows={browse.result.rows}
                hideLastColumn={browse.hasCtid}
                pkColumns={detail?.columns.filter((c) => c.isPk).map((c) => c.name) ?? []}
                columnDetails={detail?.columns ?? []}
                suggestions={colSuggestions}
                editable={editable && (Boolean(detail?.columns.some((c) => c.isPk)) || browse.hasCtid)}
                pendingEdits={pendingEdits}
                sort={sort}
                selectedIndex={inspector?.mode === "edit" ? inspector.rowIndex : selectedRowIdx}
                onSort={handleSort}
                onInspectPk={(colName) => setRefsModal({ column: colName, value: null })}
                onSelectRow={(idx) => setSelectedRowIdx(idx)}
                onInspectRow={(idx) => {
                  setSelectedRowIdx(idx);
                  setInspector({ mode: "edit", rowIndex: idx });
                }}
                onStageEdit={stageCellEdit}
                onRevertCell={revertCellEdit}
                onCopyCell={(val) => {
                  void navigator.clipboard.writeText(val);
                  onToast(tr("Celda copiada", "Cell copied"));
                }}
              />
            ) : (
              <div style={{ padding: 32, color: "var(--pgs-text-3)" }}>
                {loading ? tr("Cargando filas...", "Loading rows...") : tr("Sin datos", "No data")}
              </div>
            )}

            {/* Pie de paginación */}
            <div
              style={{
                display: "flex",
                alignItems: "center",
                justifyContent: "space-between",
                gap: 10,
                padding: "8px 16px",
                borderTop: "1px solid var(--pgs-line)",
                background: "var(--pgs-card-solid)",
                fontSize: 12.5,
                color: "var(--pgs-text-2)",
              }}
            >
              <span className="pgs-mono">
                {tr(
                  `Página ${page + 1} · ${browse?.result.rows.length ?? 0} filas mostradas`,
                  `Page ${page + 1} · ${browse?.result.rows.length ?? 0} rows shown`,
                )}
              </span>
              <div style={{ display: "flex", gap: 6 }}>
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm"
                  disabled={page === 0 || loading}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  <ChevronLeft size={14} />
                  <span>{tr("Anterior", "Previous")}</span>
                </button>
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm"
                  disabled={!browse?.result.truncated || loading}
                  onClick={() => setPage((p) => p + 1)}
                >
                  <span>{tr("Siguiente", "Next")}</span>
                  <ChevronRight size={14} />
                </button>
              </div>
            </div>
          </>
        ) : (
          <div style={{ flex: 1, overflowY: "auto", padding: 18, display: "flex", flexDirection: "column", gap: 18 }}>
            {/* Columnas */}
            <section className="pgs-card" style={{ overflow: "hidden" }}>
              <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "12px 16px", borderBottom: "1px solid var(--pgs-line)" }}>
                <span style={{ fontWeight: 600 }}>{tr(`Columnas (${detail?.columns.length ?? 0})`, `Columns (${detail?.columns.length ?? 0})`)}</span>
                {editable && (
                  <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-primary" onClick={() => setAddingCol((v) => !v)}>
                    <Plus size={14} />
                    <span>{tr("Agregar columna", "Add column")}</span>
                  </button>
                )}
              </div>

              {addingCol && (
                <div style={{ padding: 14, borderBottom: "1px solid var(--pgs-line)", background: "var(--pgs-sunken)", display: "flex", flexWrap: "wrap", gap: 8, alignItems: "center" }}>
                  <input
                    className="pgs-input pgs-mono"
                    style={{ width: 170 }}
                    placeholder={tr("nombre_columna", "column_name")}
                    value={newColName}
                    onChange={(e) => setNewColName(e.target.value)}
                  />
                  <PgsSelect
                    style={{ width: 210 }}
                    menuMinWidth={240}
                    value={newColType}
                    options={TYPE_OPTIONS.map((o) => ({
                      value: o.sql,
                      label: o.label,
                      hint: o.sql.split(" ")[0],
                    }))}
                    onChange={setNewColType}
                  />
                  <input
                    className="pgs-input pgs-mono"
                    style={{ width: 150 }}
                    placeholder={tr("default (opcional)", "default (optional)")}
                    value={newColDef}
                    onChange={(e) => setNewColDef(e.target.value)}
                  />
                  <label style={{ display: "flex", alignItems: "center", gap: 5, fontSize: 13 }}>
                    <input type="checkbox" checked={newColNotNull} onChange={(e) => setNewColNotNull(e.target.checked)} />
                    <span>NOT NULL</span>
                  </label>
                  <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-primary" onClick={handleAddColumn}>
                    {tr("Ver SQL y agregar", "Preview SQL & add")}
                  </button>
                </div>
              )}

              <div style={{ overflowX: "auto" }}>
                <table className="datagrid-table" style={{ width: "100%" }}>
                  <thead>
                    <tr>
                      <th>{tr("Columna", "Column")}</th>
                      <th>{tr("Tipo", "Type")}</th>
                      <th>{tr("Nulos", "Nullable")}</th>
                      <th>{tr("Por defecto", "Default")}</th>
                      <th>{tr("Referencia", "Reference")}</th>
                      {editable && <th style={{ width: 64 }}></th>}
                    </tr>
                  </thead>
                  <tbody>
                    {detail?.columns.map((c) => (
                      <tr key={c.name} style={{ cursor: "default" }}>
                        <td>
                          <span style={{ display: "inline-flex", alignItems: "center", gap: 6, fontWeight: c.isPk ? 600 : 400 }}>
                            {c.isPk && (
                              <button
                                type="button"
                                onClick={() => setRefsModal({ column: c.name, value: null })}
                                title={tr("Ver qué tablas referencian esta llave", "View tables referencing this key")}
                                style={{
                                  border: "none",
                                  background: "var(--pgs-warn-soft)",
                                  color: "var(--pgs-warn)",
                                  borderRadius: 6,
                                  padding: "2px 5px",
                                  display: "inline-flex",
                                  alignItems: "center",
                                  cursor: "pointer",
                                }}
                              >
                                <KeyRound size={12} />
                              </button>
                            )}
                            {c.name}
                          </span>
                        </td>
                        <td>{c.type}</td>
                        <td>{c.notNull ? "NOT NULL" : "NULL"}</td>
                        <td>{c.default || <span className="datagrid-null">{tr("ninguno", "none")}</span>}</td>
                        <td>{c.fk ? `${c.fk.table}.${c.fk.column}` : "—"}</td>
                        {editable && (
                          <td>
                            <button
                              type="button"
                              className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                              onClick={() => openDropColumn(c)}
                              title={tr(`Borrar columna ${c.name}`, `Drop column ${c.name}`)}
                            >
                              <Trash2 size={14} color="var(--pgs-danger)" />
                            </button>
                          </td>
                        )}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </section>

            {/* Índices y restricciones */}
            <div style={{ display: "grid", gridTemplateColumns: "repeat(auto-fit, minmax(300px, 1fr))", gap: 16 }}>
              <section className="pgs-card" style={{ padding: 14, display: "flex", flexDirection: "column", gap: 10 }}>
                <span style={{ fontWeight: 600 }}>{tr(`Índices (${detail?.indexes.length ?? 0})`, `Indexes (${detail?.indexes.length ?? 0})`)}</span>
                {detail?.indexes.length ? (
                  detail.indexes.map((ix) => (
                    <div key={ix.name} style={{ padding: 10, borderRadius: 10, background: "var(--pgs-field)", border: "1px solid var(--pgs-line)" }}>
                      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, marginBottom: 4 }}>
                        <span className="pgs-mono" style={{ fontWeight: 600, fontSize: 12.5 }}>{ix.name}</span>
                        <span className="pgs-chip">{formatBytes(ix.sizeBytes)}</span>
                      </div>
                      <div className="pgs-mono" style={{ fontSize: 11.5, color: "var(--pgs-text-2)", wordBreak: "break-word" }}>
                        {ix.definition}
                      </div>
                    </div>
                  ))
                ) : (
                  <span style={{ color: "var(--pgs-text-3)", fontSize: 13 }}>{tr("Sin índices.", "No indexes.")}</span>
                )}
              </section>

              <section className="pgs-card" style={{ padding: 14, display: "flex", flexDirection: "column", gap: 10 }}>
                <span style={{ fontWeight: 600 }}>{tr(`Restricciones (${detail?.constraints.length ?? 0})`, `Constraints (${detail?.constraints.length ?? 0})`)}</span>
                {detail?.constraints.length ? (
                  detail.constraints.map((co) => (
                    <div key={co.name} style={{ padding: 10, borderRadius: 10, background: "var(--pgs-field)", border: "1px solid var(--pgs-line)" }}>
                      <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, marginBottom: 4 }}>
                        <span className="pgs-mono" style={{ fontWeight: 600, fontSize: 12.5 }}>{co.name}</span>
                        <span className="pgs-chip">{co.typeLabel}</span>
                      </div>
                      <div className="pgs-mono" style={{ fontSize: 11.5, color: "var(--pgs-text-2)", wordBreak: "break-word" }}>
                        {co.definition}
                      </div>
                    </div>
                  ))
                ) : (
                  <span style={{ color: "var(--pgs-text-3)", fontSize: 13 }}>{tr("Sin restricciones.", "No constraints.")}</span>
                )}
              </section>
            </div>

            {/* Particiones (comprimidas por defecto) */}
            {table.partitions && table.partitions.length > 0 && (
              <section className="pgs-card" style={{ overflow: "hidden" }}>
                <button
                  type="button"
                  onClick={() => setPartitionsOpen((v) => !v)}
                  style={{
                    width: "100%",
                    display: "flex",
                    alignItems: "center",
                    justifyContent: "space-between",
                    padding: "12px 16px",
                    border: "none",
                    background: "transparent",
                    color: "var(--pgs-text)",
                    cursor: "pointer",
                    fontFamily: "var(--font-sans)",
                    fontSize: 14,
                    fontWeight: 600,
                  }}
                >
                  <span style={{ display: "inline-flex", alignItems: "center", gap: 8 }}>
                    {partitionsOpen ? <ChevronDown size={15} /> : <ChevronRight size={15} />}
                    <Layers size={15} color="var(--pgs-accent-text)" />
                    <span>{tr(`Particiones (${table.partitions.length})`, `Partitions (${table.partitions.length})`)}</span>
                  </span>
                  <span className="pgs-chip">
                    {partitionsOpen ? tr("Ocultar", "Hide") : tr("Desplegar", "Expand")}
                  </span>
                </button>
                {partitionsOpen && (
                  <div style={{ borderTop: "1px solid var(--pgs-line)", maxHeight: 320, overflowY: "auto" }}>
                    <table className="datagrid-table" style={{ width: "100%" }}>
                      <thead>
                        <tr>
                          <th>{tr("Partición", "Partition")}</th>
                          <th>{tr("Rango / condición", "Range / bound")}</th>
                          <th>{tr("Filas est.", "Est. rows")}</th>
                          <th>{tr("Tamaño", "Size")}</th>
                          <th style={{ width: 84 }}></th>
                        </tr>
                      </thead>
                      <tbody>
                        {table.partitions.map((p) => (
                          <tr key={`${p.schema}.${p.name}`} style={{ cursor: "default" }}>
                            <td>{p.name}</td>
                            <td style={{ color: "var(--pgs-text-2)" }}>{p.bound || "—"}</td>
                            <td>{p.estRows.toLocaleString("es-MX")}</td>
                            <td>{formatBytes(p.sizeBytes)}</td>
                            <td>
                              <button
                                type="button"
                                className="pgs-btn pgs-btn-sm"
                                onClick={() => onJumpToTable(p.schema, p.name)}
                              >
                                {tr("Abrir", "Open")}
                              </button>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </section>
            )}

            {/* Zona destructiva */}
            {editable && (
              <section className="pgs-card" style={{ padding: 14, display: "flex", flexWrap: "wrap", alignItems: "center", justifyContent: "space-between", gap: 10 }}>
                <div>
                  <div style={{ fontWeight: 600, color: "var(--pgs-danger)" }}>{tr("Acciones destructivas", "Destructive actions")}</div>
                  <div style={{ fontSize: 12.5, color: "var(--pgs-text-2)" }}>
                    {tr("Siempre muestran el SQL antes de ejecutarse.", "Always shows the SQL before executing.")}
                  </div>
                </div>
                <div style={{ display: "flex", gap: 8 }}>
                  <button
                    type="button"
                    className="pgs-btn pgs-btn-sm pgs-btn-danger"
                    onClick={() =>
                      setConfirmDdl({
                        title: tr(`Vaciar tabla «${table.name}»`, `Truncate table "${table.name}"`),
                        description: tr("Se borrarán todas las filas de la tabla manteniendo su estructura.", "All rows in this table will be deleted while keeping its structure."),
                        sql: buildTruncateSql(table),
                        confirmLabel: tr("Vaciar tabla", "Truncate table"),
                        after: "refresh",
                      })
                    }
                  >
                    {tr("Vaciar (TRUNCATE)", "Truncate")}
                  </button>
                  <button
                    type="button"
                    className="pgs-btn pgs-btn-sm pgs-btn-danger"
                    onClick={() =>
                      setConfirmDdl({
                        title: tr(`Borrar tabla «${table.name}»`, `Drop table "${table.name}"`),
                        description: tr("Esta acción elimina la tabla completa y todos sus datos.", "This permanently removes the table and all its data."),
                        sql: buildDropTableSql(table),
                        confirmLabel: tr("Borrar tabla", "Drop table"),
                        after: "dropped",
                      })
                    }
                  >
                    {tr("Borrar tabla (DROP)", "Drop table")}
                  </button>
                </div>
              </section>
            )}
          </div>
        )}
      </div>

      {/* Inspector lateral de fila */}
      {inspector && detail && (
        <RowInspector
          detail={detail}
          mode={inspector.mode}
          row={inspector.mode === "edit" && browse ? browse.result.rows[inspector.rowIndex] ?? null : null}
          hasCtid={browse?.hasCtid ?? false}
          suggestions={colSuggestions}
          onClose={() => setInspector(null)}
          onSaveEdit={handleSaveEdit}
          onSaveInsert={handleSaveInsert}
          onDelete={handleDeleteRow}
          onInspectReferences={(colName, val) => setRefsModal({ column: colName, value: val })}
          onJumpToTable={onJumpToTable}
        />
      )}

      {refsModal && (
        <ReferencesModal
          sessionId={sessionId}
          schema={table.schema}
          table={table.name}
          refColumn={refsModal.column}
          refValue={refsModal.value}
          onJump={onJumpToTable}
          onClose={() => setRefsModal(null)}
        />
      )}

      {confirmDdl && (
        <ConfirmSqlModal
          title={confirmDdl.title}
          description={confirmDdl.description}
          sql={confirmDdl.sql}
          confirmLabel={confirmDdl.confirmLabel}
          busy={ddlBusy}
          onConfirm={() => void runConfirmedDdl()}
          onCancel={() => setConfirmDdl(null)}
        />
      )}

      {confirmBatch && (
        <ConfirmSqlModal
          title={tr(`Aplicar cambios en «${table.name}»`, `Apply changes to "${table.name}"`)}
          description={tr(
            `Se aplicarán ${confirmBatch.cellCount} cambio(s) en ${confirmBatch.rowCount} fila(s) dentro de una transacción.`,
            `${confirmBatch.cellCount} change(s) across ${confirmBatch.rowCount} row(s) will be applied in a single transaction.`,
          )}
          sql={confirmBatch.sql}
          confirmLabel={tr("Confirmar y aplicar", "Confirm & apply")}
          danger={false}
          busy={batchBusy}
          onConfirm={() => void runConfirmedBatch()}
          onCancel={() => setConfirmBatch(null)}
        />
      )}
    </div>
  );
}
