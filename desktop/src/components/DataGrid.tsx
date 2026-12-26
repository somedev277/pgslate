import { useRef, useState } from "react";
import { ArrowDown, ArrowUp, KeyRound } from "lucide-react";
import type { ColumnInfo, ResultColumn, RowSort } from "../types";
import { useI18n } from "../i18n";
import { CellEditorPopover, type CellAnchorRect } from "./CellEditorPopover";

interface Props {
  sessionId?: string | null;
  columns: ResultColumn[];
  rows: (string | null)[][];
  hideLastColumn?: boolean;
  pkColumns?: string[];
  columnDetails?: ColumnInfo[];
  suggestions?: Record<string, string[]>;
  editable?: boolean;
  pendingEdits?: Record<number, Record<string, string | null>>;
  sort?: RowSort | null;
  selectedIndex?: number | null;
  onSort?: (column: string) => void;
  onInspectPk?: (column: string) => void;
  onSelectRow?: (index: number) => void;
  onInspectRow?: (index: number) => void;
  onStageEdit?: (rowIndex: number, colName: string, value: string | null) => void;
  onRevertCell?: (rowIndex: number, colName: string) => void;
  onCopyCell?: (value: string) => void;
}

export function DataGrid({
  sessionId = null,
  columns,
  rows,
  hideLastColumn = false,
  pkColumns = [],
  columnDetails = [],
  suggestions = {},
  editable = false,
  pendingEdits = {},
  sort,
  selectedIndex = null,
  onSort,
  onInspectPk,
  onSelectRow,
  onInspectRow,
  onStageEdit,
  onRevertCell,
  onCopyCell,
}: Props) {
  const { tr } = useI18n();
  const visibleCols = hideLastColumn ? columns.slice(0, -1) : columns;
  const holdTimerRef = useRef<number | null>(null);
  const holdTriggeredRef = useRef(false);
  const rowHoldTimerRef = useRef<number | null>(null);
  const rowHoldTriggeredRef = useRef(false);
  const rowStartPosRef = useRef<{ x: number; y: number } | null>(null);

  const [editingCell, setEditingCell] = useState<{
    rowIdx: number;
    colIdx: number;
    colName: string;
    rect: CellAnchorRect;
  } | null>(null);

  const wrapRef = useRef<HTMLDivElement>(null);
  const clearHold = () => {
    if (holdTimerRef.current !== null) {
      window.clearTimeout(holdTimerRef.current);
      holdTimerRef.current = null;
    }
  };

  const clearRowHold = () => {
    if (rowHoldTimerRef.current !== null) {
      window.clearTimeout(rowHoldTimerRef.current);
      rowHoldTimerRef.current = null;
    }
    rowStartPosRef.current = null;
  };

  if (visibleCols.length === 0) {
    return (
      <div style={{ padding: 32, color: "var(--pgs-text-3)", textAlign: "center" }}>
        {tr("Sin columnas que mostrar.", "No columns to display.")}
      </div>
    );
  }

  const colMetaMap = new Map<string, ColumnInfo>(columnDetails.map((c) => [c.name, c]));

  const editingColInfo: ColumnInfo | null = editingCell
    ? colMetaMap.get(editingCell.colName) ?? {
        name: editingCell.colName,
        type: visibleCols[editingCell.colIdx]?.type || "text",
        baseType: visibleCols[editingCell.colIdx]?.type || "text",
        notNull: false,
        default: null,
        position: editingCell.colIdx + 1,
        identity: false,
        generated: false,
        comment: null,
        isPk: pkColumns.includes(editingCell.colName),
        fk: null,
      }
    : null;

  return (
    <div ref={wrapRef} className="datagrid-wrap">
      <table className="datagrid-table">
        <thead>
          <tr>
            <th style={{ width: 44, textAlign: "right", color: "var(--pgs-text-3)" }}>#</th>
            {visibleCols.map((col) => {
              const isSorted = sort?.column === col.name;
              const isPk = pkColumns.includes(col.name);
              const canInspectPk = isPk && Boolean(onInspectPk);
              return (
                <th
                  key={col.name}
                  className={onSort || canInspectPk ? "sortable" : undefined}
                  onPointerDown={(e) => {
                    if (!canInspectPk || e.button !== 0) return;
                    clearHold();
                    holdTriggeredRef.current = false;
                    holdTimerRef.current = window.setTimeout(() => {
                      holdTimerRef.current = null;
                      holdTriggeredRef.current = true;
                      onInspectPk?.(col.name);
                    }, 420);
                  }}
                  onPointerUp={clearHold}
                  onPointerLeave={clearHold}
                  onPointerCancel={clearHold}
                  onContextMenu={(e) => {
                    if (!canInspectPk) return;
                    e.preventDefault();
                    clearHold();
                    onInspectPk?.(col.name);
                  }}
                  onClick={() => {
                    if (holdTriggeredRef.current) {
                      holdTriggeredRef.current = false;
                      return;
                    }
                    onSort?.(col.name);
                  }}
                  title={
                    canInspectPk
                      ? tr(
                          `Clic: ordenar · Mantener presionado: relaciones de ${col.name}`,
                          `Click: sort · Hold or right-click: relationships for ${col.name}`,
                        )
                      : onSort
                        ? tr(`Ordenar por ${col.name}`, `Sort by ${col.name}`)
                        : col.name
                  }
                >
                  <div style={{ display: "flex", alignItems: "center", gap: 6 }}>
                    {isPk && (
                      <span
                        style={{
                          background: "var(--pgs-warn-soft)",
                          color: "var(--pgs-warn)",
                          borderRadius: 5,
                          padding: "2px 4px",
                          display: "inline-flex",
                          alignItems: "center",
                        }}
                      >
                        <KeyRound size={12} />
                      </span>
                    )}
                    <span>{col.name}</span>
                    {isSorted &&
                      (sort.asc ? (
                        <ArrowUp size={13} color="var(--pgs-accent-text)" />
                      ) : (
                        <ArrowDown size={13} color="var(--pgs-accent-text)" />
                      ))}
                  </div>
                  {col.type && <span className="datagrid-col-type">{col.type}</span>}
                </th>
              );
            })}
          </tr>
        </thead>
        <tbody>
          {rows.length === 0 ? (
            <tr>
              <td
                colSpan={visibleCols.length + 1}
                style={{
                  textAlign: "center",
                  padding: 36,
                  color: "var(--pgs-text-3)",
                  fontFamily: "var(--font-sans)",
                }}
              >
                {tr("No hay filas que coincidan.", "No matching rows.")}
              </td>
            </tr>
          ) : (
            rows.map((row, rowIdx) => {
              const rowEdits = pendingEdits[rowIdx];
              return (
                <tr
                  key={rowIdx}
                  className={selectedIndex === rowIdx ? "selected" : undefined}
                  onPointerDown={(e) => {
                    if (!onInspectRow || e.button !== 0) return;
                    clearRowHold();
                    rowHoldTriggeredRef.current = false;
                    rowStartPosRef.current = { x: e.clientX, y: e.clientY };
                    rowHoldTimerRef.current = window.setTimeout(() => {
                      rowHoldTimerRef.current = null;
                      rowHoldTriggeredRef.current = true;
                      setEditingCell(null);
                      onSelectRow?.(rowIdx);
                      onInspectRow(rowIdx);
                    }, 420);
                  }}
                  onPointerMove={(e) => {
                    if (!rowStartPosRef.current || rowHoldTimerRef.current === null) return;
                    if (
                      Math.abs(e.clientX - rowStartPosRef.current.x) > 8 ||
                      Math.abs(e.clientY - rowStartPosRef.current.y) > 8
                    ) {
                      clearRowHold();
                    }
                  }}
                  onPointerUp={clearRowHold}
                  onPointerLeave={clearRowHold}
                  onPointerCancel={clearRowHold}
                  onContextMenu={(e) => {
                    if (!onInspectRow) return;
                    e.preventDefault();
                    clearRowHold();
                    setEditingCell(null);
                    onSelectRow?.(rowIdx);
                    onInspectRow(rowIdx);
                  }}
                  onClick={() => {
                    if (rowHoldTriggeredRef.current) {
                      rowHoldTriggeredRef.current = false;
                      return;
                    }
                    onSelectRow?.(rowIdx);
                  }}
                >
                  <td
                    style={{ textAlign: "right", color: "var(--pgs-text-3)", width: 44 }}
                    title={
                      onInspectRow
                        ? tr(
                            "Mantener presionado o clic derecho: abrir detalle de fila",
                            "Hold or right-click: open row details",
                          )
                        : undefined
                    }
                  >
                    {rowIdx + 1}
                  </td>
                  {visibleCols.map((col, colIdx) => {
                    const originalVal = row[colIdx] ?? null;
                    const hasEdit = Boolean(rowEdits && Object.prototype.hasOwnProperty.call(rowEdits, col.name));
                    const val = hasEdit ? rowEdits![col.name] : originalVal;
                    const colInfo = colMetaMap.get(col.name);
                    const cellEditable = Boolean(editable && onStageEdit && !colInfo?.generated);
                    const isEditingThis = editingCell?.rowIdx === rowIdx && editingCell?.colName === col.name;

                    return (
                      <td
                        key={col.name}
                        data-cell={`${rowIdx}:${colIdx}`}
                        className={[
                          cellEditable ? "datagrid-cell-editable" : "",
                          hasEdit ? "datagrid-cell-dirty" : "",
                          isEditingThis ? "datagrid-cell-editing" : "",
                        ]
                          .filter(Boolean)
                          .join(" ")}
                        title={
                          cellEditable
                            ? tr(
                                `${val ?? "NULL"} · Doble clic: editar · Mantener pulsado en la fila: detalle`,
                                `${val ?? "NULL"} · Double-click: edit · Hold row: details`,
                              )
                            : val ?? "NULL"
                        }
                        onDoubleClick={(e) => {
                          e.stopPropagation();
                          clearRowHold();
                          window.getSelection()?.removeAllRanges();
                          if (cellEditable) {
                            const r = e.currentTarget.getBoundingClientRect();
                            setEditingCell({
                              rowIdx,
                              colIdx,
                              colName: col.name,
                              rect: {
                                top: r.top,
                                left: r.left,
                                bottom: r.bottom,
                                width: r.width,
                              },
                            });
                          } else if (val !== null && onCopyCell) {
                            onCopyCell(val);
                          }
                        }}
                      >
                        {val === null ? <span className="datagrid-null">NULL</span> : val}
                      </td>
                    );
                  })}
                </tr>
              );
            })
          )}
        </tbody>
      </table>

      {editingCell && editingColInfo && onStageEdit && (
        <CellEditorPopover
          key={`${editingCell.rowIdx}:${editingCell.colName}`}
          sessionId={sessionId}
          col={editingColInfo}
          initialValue={
            pendingEdits[editingCell.rowIdx] &&
            Object.prototype.hasOwnProperty.call(pendingEdits[editingCell.rowIdx], editingCell.colName)
              ? pendingEdits[editingCell.rowIdx][editingCell.colName]
              : rows[editingCell.rowIdx]?.[editingCell.colIdx] ?? null
          }
          originalValue={rows[editingCell.rowIdx]?.[editingCell.colIdx] ?? null}
          isDirty={Boolean(
            pendingEdits[editingCell.rowIdx] &&
              Object.prototype.hasOwnProperty.call(pendingEdits[editingCell.rowIdx], editingCell.colName),
          )}
          suggestions={suggestions[editingCell.colName] ?? []}
          rect={editingCell.rect}
          onApply={(nextVal, moveStep = 0) => {
            onStageEdit(editingCell.rowIdx, editingCell.colName, nextVal);
            if (!moveStep) {
              setEditingCell(null);
              return;
            }
            const totalCols = visibleCols.length;
            let r = editingCell.rowIdx;
            let c = editingCell.colIdx;
            for (let tries = 0; tries < rows.length * totalCols; tries++) {
              c += moveStep;
              if (c >= totalCols) {
                c = 0;
                r += 1;
              } else if (c < 0) {
                c = totalCols - 1;
                r -= 1;
              }
              if (r < 0 || r >= rows.length) {
                setEditingCell(null);
                return;
              }
              const nextCol = visibleCols[c];
              const meta = colMetaMap.get(nextCol.name);
              if (!meta?.generated) {
                const td = wrapRef.current?.querySelector<HTMLElement>(`[data-cell="${r}:${c}"]`);
                if (td) {
                  td.scrollIntoView({ block: "nearest", inline: "nearest" });
                  const nr = td.getBoundingClientRect();
                  onSelectRow?.(r);
                  setEditingCell({
                    rowIdx: r,
                    colIdx: c,
                    colName: nextCol.name,
                    rect: { top: nr.top, left: nr.left, bottom: nr.bottom, width: nr.width },
                  });
                  return;
                }
              }
            }
            setEditingCell(null);
          }}
          onRevert={() => {
            onRevertCell?.(editingCell.rowIdx, editingCell.colName);
            setEditingCell(null);
          }}
          onCancel={() => setEditingCell(null)}
        />
      )}
    </div>
  );
}
