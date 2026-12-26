import { useEffect, useMemo, useRef, useState } from "react";
import {
  Activity,
  Check,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  Copy,
  Database,
  Download,
  FileUp,
  Folder,
  FolderInput,
  FolderOpen,
  GripVertical,
  KeyRound,
  LayoutGrid,
  Link2,
  List,
  Lock,
  LogOut,
  MoreVertical,
  Pencil,
  Plug,
  Plus,
  Search,
  Server,
  ShieldCheck,
  Trash2,
  Upload,
  X,
} from "lucide-react";
import type { ConnectionProfile, ConnectionsLayout, ExplainedError, OpenSession } from "../types";
import { api, normalizeError } from "../api";
import {
  buildConnectionsExport,
  decryptConnectionsBundle,
  findExistingMatch,
  inspectImportText,
  prepareImportedConnections,
} from "../utils/connectionsTransfer";
import { parsePostgresUrl } from "../utils/sql";
import { ErrorCard } from "../components/ErrorCard";
import { useI18n } from "../i18n";

interface Props {
  connections: ConnectionProfile[];
  layout: ConnectionsLayout;
  openSessions: OpenSession[];
  connectingId: string | null;
  error: ExplainedError | null;
  onClearError: () => void;
  onConnect: (profile: ConnectionProfile, forceNew?: boolean) => void;
  onFocusSession: (sessionId: string) => void;
  onDisconnectProfile: (profileId: string) => Promise<void>;
  onSave: (profile: ConnectionProfile) => Promise<void>;
  onImportBatch: (profiles: ConnectionProfile[], summary: string) => Promise<void>;
  onReorder: (ids: string[]) => Promise<void>;
  onSaveLayout: (layout: ConnectionsLayout) => Promise<void>;
  onDelete: (id: string) => Promise<void>;
  onToast: (msg: string) => void;
  openNewTrigger?: number;
}

const EMPTY_PROFILE = (group = ""): ConnectionProfile => ({
  id: crypto.randomUUID(),
  name: "",
  host: "localhost",
  port: 5432,
  database: "",
  user: "postgres",
  password: "",
  ssl: false,
  lastUsed: Date.now(),
  group,
});

type DragState =
  | { kind: "conn"; id: string; startX: number; startY: number; active: boolean }
  | { kind: "group"; name: string; startX: number; startY: number; active: boolean };

export function ConnectionsView({
  connections,
  layout,
  openSessions,
  connectingId,
  error,
  onClearError,
  onConnect,
  onFocusSession,
  onDisconnectProfile,
  onSave,
  onImportBatch,
  onReorder,
  onSaveLayout,
  onDelete,
  onToast,
}: Props) {
  const { tr } = useI18n();
  const [editing, setEditing] = useState<ConnectionProfile | null>(null);
  const [urlInput, setUrlInput] = useState("");
  const [testing, setTesting] = useState(false);
  const [testOk, setTestOk] = useState<string | null>(null);
  const [formErr, setFormErr] = useState<ExplainedError | null>(null);

  // Gestión de carpetas / grupos
  const [moving, setMoving] = useState<ConnectionProfile | null>(null);
  const [moveGroupInput, setMoveGroupInput] = useState("");
  const [renamingGroup, setRenamingGroup] = useState<string | null>(null);
  const [renameGroupInput, setRenameGroupInput] = useState("");

  // Arrastre por puntero (conexiones y carpetas)
  const [drag, setDrag] = useState<DragState | null>(null);
  const [dropTarget, setDropTarget] = useState<
    { kind: "conn"; id: string } | { kind: "group"; name: string } | null
  >(null);
  const dragRef = useRef<DragState | null>(null);
  const dropRef = useRef<typeof dropTarget>(null);
  dragRef.current = drag;
  dropRef.current = dropTarget;

  // Exportar conexiones
  const [exportOpen, setExportOpen] = useState(false);
  const [exportSelected, setExportSelected] = useState<Record<string, boolean>>({});
  const [exportPasswords, setExportPasswords] = useState(true);
  const [exportPassphrase, setExportPassphrase] = useState("");
  const [exportBusy, setExportBusy] = useState(false);
  const [exportErr, setExportErr] = useState<ExplainedError | null>(null);

  // Importar conexiones
  const [importOpen, setImportOpen] = useState(false);
  const [importRaw, setImportRaw] = useState("");
  const [importPassphrase, setImportPassphrase] = useState("");
  const [decryptedList, setDecryptedList] = useState<ConnectionProfile[] | null>(null);
  const [importOverwrite, setImportOverwrite] = useState(false);
  const [importBusy, setImportBusy] = useState(false);
  const [importErr, setImportErr] = useState<ExplainedError | null>(null);

  // Vista, búsqueda y menú contextual
  const [search, setSearch] = useState("");
  const [viewMode, setViewMode] = useState<"grid" | "list">(() => {
    try {
      return localStorage.getItem("pgs-conn-view") === "list" ? "list" : "grid";
    } catch {
      return "grid";
    }
  });
  const [probeMap, setProbeMap] = useState<
    Record<string, { status: "testing" | "ok" | "err"; label: string }>
  >({});
  const [cardMenu, setCardMenu] = useState<{
    profile: ConnectionProfile;
    left: number;
    top: number;
  } | null>(null);

  const changeViewMode = (mode: "grid" | "list") => {
    setViewMode(mode);
    try {
      localStorage.setItem("pgs-conn-view", mode);
    } catch {
      // ignorar
    }
  };

  useEffect(() => {
    if (!cardMenu) return;
    const close = () => setCardMenu(null);
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") close();
    };
    window.addEventListener("pointerdown", close);
    window.addEventListener("keydown", onKey);
    return () => {
      window.removeEventListener("pointerdown", close);
      window.removeEventListener("keydown", onKey);
    };
  }, [cardMenu]);

  const openCardMenuAt = (profile: ConnectionProfile, x: number, y: number) => {
    const left = Math.max(12, Math.min(x, window.innerWidth - 220));
    const top = Math.max(12, Math.min(y, window.innerHeight - 270));
    setCardMenu({ profile, left, top });
  };

  const probeServer = async (c: ConnectionProfile) => {
    setProbeMap((prev) => ({ ...prev, [c.id]: { status: "testing", label: "Probando..." } }));
    const t0 = performance.now();
    try {
      const ver = await api.testConnection(c);
      const ms = Math.max(1, Math.round(performance.now() - t0));
      setProbeMap((prev) => ({
        ...prev,
        [c.id]: { status: "ok", label: `${ms} ms · PG ${ver.split(" ")[0]}` },
      }));
    } catch {
      setProbeMap((prev) => ({
        ...prev,
        [c.id]: { status: "err", label: "Sin respuesta" },
      }));
    }
  };

  const parsedImport = useMemo(() => inspectImportText(importRaw), [importRaw]);
  const readyImportList = useMemo(() => {
    if (decryptedList) return decryptedList;
    if (parsedImport.kind === "ready") return parsedImport.connections;
    return null;
  }, [decryptedList, parsedImport]);

  const q = search.trim().toLowerCase();
  const filteredConnections = useMemo(() => {
    if (!q) return connections;
    return connections.filter(
      (c) =>
        c.name.toLowerCase().includes(q) ||
        c.host.toLowerCase().includes(q) ||
        c.database.toLowerCase().includes(q) ||
        c.user.toLowerCase().includes(q) ||
        c.group.toLowerCase().includes(q),
    );
  }, [connections, q]);

  const groups = useMemo(() => {
    const present = Array.from(
      new Set(connections.map((c) => c.group.trim()).filter((g) => g.length > 0)),
    );
    const ordered = layout.groupOrder.filter((g) => present.includes(g));
    const extras = present
      .filter((g) => !ordered.includes(g))
      .sort((a, b) => a.localeCompare(b, "es"));
    return [...ordered, ...extras];
  }, [connections, layout.groupOrder]);

  const looseConnections = useMemo(
    () => filteredConnections.filter((c) => !c.group.trim()),
    [filteredConnections],
  );

  const isCollapsed = (g: string) => layout.collapsedGroups.includes(g);

  const toggleGroup = (g: string) => {
    const nextCollapsed = isCollapsed(g)
      ? layout.collapsedGroups.filter((x) => x !== g)
      : [...layout.collapsedGroups, g];
    void onSaveLayout({ ...layout, collapsedGroups: nextCollapsed });
  };

  const moveConnectionToGroup = async (p: ConnectionProfile, targetGroup: string) => {
    const clean = targetGroup.trim();
    if (p.group.trim() === clean) return;
    await onSave({ ...p, group: clean });
    if (clean && isCollapsed(clean)) {
      await onSaveLayout({
        ...layout,
        collapsedGroups: layout.collapsedGroups.filter((x) => x !== clean),
      });
    }
    onToast(clean ? `Movida a «${clean}»` : "Quitada del grupo");
  };

  const handleRenameGroup = async (from: string, to: string) => {
    const clean = to.trim();
    const affected = connections.filter((c) => c.group.trim() === from);
    if (affected.length > 0) {
      await api.saveConnectionsBatch(affected.map((c) => ({ ...c, group: clean })));
      // Refrescar lista manteniendo orden vía onImportBatch o reordenando
      const updated = connections.map((c) =>
        c.group.trim() === from ? { ...c, group: clean } : c,
      );
      await onReorder(updated.map((c) => c.id));
    }
    const nextOrder = layout.groupOrder
      .map((g) => (g === from ? clean : g))
      .filter((g, idx, arr) => g.length > 0 && arr.indexOf(g) === idx);
    const nextCollapsed = layout.collapsedGroups
      .map((g) => (g === from ? clean : g))
      .filter((g, idx, arr) => g.length > 0 && arr.indexOf(g) === idx);
    await onSaveLayout({ groupOrder: nextOrder, collapsedGroups: nextCollapsed });
    onToast(clean ? `Grupo renombrado a «${clean}»` : "Grupo deshecho");
  };

  const handleDropAction = async (activeDrag: DragState, target: NonNullable<typeof dropTarget>) => {
    if (activeDrag.kind === "group" && target.kind === "group") {
      if (activeDrag.name === target.name || target.name === "") return;
      const list = [...groups];
      const fromIdx = list.indexOf(activeDrag.name);
      const toIdx = list.indexOf(target.name);
      if (fromIdx < 0 || toIdx < 0) return;
      const [moved] = list.splice(fromIdx, 1);
      list.splice(toIdx, 0, moved);
      await onSaveLayout({ ...layout, groupOrder: list });
      return;
    }

    if (activeDrag.kind === "conn") {
      const dragged = connections.find((c) => c.id === activeDrag.id);
      if (!dragged) return;

      if (target.kind === "group") {
        await moveConnectionToGroup(dragged, target.name);
        return;
      }

      if (target.kind === "conn" && target.id !== dragged.id) {
        const targetConn = connections.find((c) => c.id === target.id);
        if (!targetConn) return;
        const targetGroup = targetConn.group.trim();
        if (dragged.group.trim() !== targetGroup) {
          await onSave({ ...dragged, group: targetGroup });
        }
        const ids = connections.map((c) => c.id).filter((id) => id !== dragged.id);
        const targetPos = ids.indexOf(targetConn.id);
        const origFrom = connections.findIndex((c) => c.id === dragged.id);
        const origTo = connections.findIndex((c) => c.id === targetConn.id);
        const insertAt = origFrom < origTo ? targetPos + 1 : targetPos;
        ids.splice(insertAt, 0, dragged.id);
        await onReorder(ids);
      }
    }
  };

  useEffect(() => {
    if (!drag) return;
    const onMove = (e: PointerEvent) => {
      const cur = dragRef.current;
      if (!cur) return;
      if (!cur.active) {
        const dist = Math.hypot(e.clientX - cur.startX, e.clientY - cur.startY);
        if (dist < 6) return;
        setDrag({ ...cur, active: true });
      }
      const el = document.elementFromPoint(e.clientX, e.clientY) as HTMLElement | null;
      if (!el) {
        setDropTarget(null);
        return;
      }
      if (cur.kind === "conn") {
        const cardEl = el.closest("[data-conn-id]") as HTMLElement | null;
        if (cardEl && cardEl.dataset.connId && cardEl.dataset.connId !== cur.id) {
          setDropTarget({ kind: "conn", id: cardEl.dataset.connId });
          return;
        }
      }
      const grpEl = el.closest("[data-group-drop]") as HTMLElement | null;
      if (grpEl && grpEl.dataset.groupDrop !== undefined) {
        if (cur.kind === "group" && grpEl.dataset.groupDrop === cur.name) {
          setDropTarget(null);
        } else {
          setDropTarget({ kind: "group", name: grpEl.dataset.groupDrop });
        }
        return;
      }
      setDropTarget(null);
    };

    const onUp = () => {
      const cur = dragRef.current;
      const target = dropRef.current;
      setDrag(null);
      setDropTarget(null);
      if (cur?.active && target) {
        void handleDropAction(cur, target);
      }
    };

    window.addEventListener("pointermove", onMove);
    window.addEventListener("pointerup", onUp);
    window.addEventListener("pointercancel", onUp);
    return () => {
      window.removeEventListener("pointermove", onMove);
      window.removeEventListener("pointerup", onUp);
      window.removeEventListener("pointercancel", onUp);
    };
  });

  const openNew = (group = "") => {
    setEditing(EMPTY_PROFILE(group));
    setUrlInput("");
    setTestOk(null);
    setFormErr(null);
  };

  const openEdit = (p: ConnectionProfile) => {
    setEditing({ ...p });
    setUrlInput("");
    setTestOk(null);
    setFormErr(null);
  };

  const applyUrl = (raw: string) => {
    setUrlInput(raw);
    const parsed = parsePostgresUrl(raw);
    if (parsed && editing) {
      setEditing({
        ...editing,
        host: parsed.host ?? editing.host,
        port: parsed.port ?? editing.port,
        database: parsed.database ?? editing.database,
        user: parsed.user ?? editing.user,
        password: parsed.password ?? editing.password,
        ssl: parsed.ssl ?? editing.ssl,
        sslMode: parsed.sslMode ?? editing.sslMode ?? (editing.ssl ? "require" : "disable"),
      });
    }
  };

  const handleTest = async () => {
    if (!editing) return;
    setTesting(true);
    setTestOk(null);
    setFormErr(null);
    try {
      const ver = await api.testConnection(editing);
      setTestOk(`Conexión exitosa · PostgreSQL ${ver}`);
    } catch (e) {
      setFormErr(normalizeError(e));
    } finally {
      setTesting(false);
    }
  };

  const handleSave = async (andConnect: boolean) => {
    if (!editing) return;
    if (!editing.host.trim()) {
      setFormErr(normalizeError("Escribe el host o dirección IP del servidor."));
      return;
    }
    const clean: ConnectionProfile = {
      ...editing,
      name: editing.name.trim(),
      host: editing.host.trim(),
      database: editing.database.trim(),
      user: editing.user.trim() || "postgres",
      group: editing.group.trim(),
    };
    await onSave(clean);
    setEditing(null);
    if (andConnect) onConnect(clean);
  };

  const openExport = () => {
    const map: Record<string, boolean> = {};
    for (const c of connections) map[c.id] = true;
    setExportSelected(map);
    setExportPasswords(true);
    setExportPassphrase("");
    setExportErr(null);
    setExportOpen(true);
  };

  const chosenForExport = connections.filter((c) => exportSelected[c.id]);

  const handleExportAction = async (mode: "file" | "copy") => {
    if (chosenForExport.length === 0) {
      setExportErr(normalizeError("Selecciona al menos una conexión para exportar."));
      return;
    }
    setExportBusy(true);
    setExportErr(null);
    try {
      const json = await buildConnectionsExport(chosenForExport, {
        includePasswords: exportPasswords,
        passphrase: exportPassphrase,
      });
      if (mode === "copy") {
        await navigator.clipboard.writeText(json);
        onToast(
          chosenForExport.length === 1
            ? "Conexión copiada al portapapeles"
            : `${chosenForExport.length} conexiones copiadas al portapapeles`,
        );
        setExportOpen(false);
      } else {
        const stamp = new Date().toISOString().slice(0, 10);
        const saved = await api.exportConnectionsFile(`pgslate-connections-${stamp}.pgslate`, json);
        if (saved) {
          onToast(
            chosenForExport.length === 1
              ? "Archivo de conexión guardado"
              : `${chosenForExport.length} conexiones exportadas`,
          );
          setExportOpen(false);
        }
      }
    } catch (e) {
      setExportErr(normalizeError(e));
    } finally {
      setExportBusy(false);
    }
  };

  const openImport = () => {
    setImportRaw("");
    setImportPassphrase("");
    setDecryptedList(null);
    setImportOverwrite(false);
    setImportErr(null);
    setImportOpen(true);
  };

  const handlePickImportFile = async () => {
    setImportErr(null);
    try {
      const content = await api.importConnectionsFile();
      if (content !== null) {
        setImportRaw(content);
        setDecryptedList(null);
        setImportPassphrase("");
      }
    } catch (e) {
      setImportErr(normalizeError(e));
    }
  };

  const handleDecrypt = async () => {
    if (parsedImport.kind !== "encrypted") return;
    setImportBusy(true);
    setImportErr(null);
    try {
      const list = await decryptConnectionsBundle(parsedImport.bundle, importPassphrase);
      setDecryptedList(list);
    } catch (e) {
      setImportErr(normalizeError(e));
    } finally {
      setImportBusy(false);
    }
  };

  const handleConfirmImport = async () => {
    if (!readyImportList || readyImportList.length === 0) return;
    setImportBusy(true);
    setImportErr(null);
    try {
      const { toSave, added, updated, skipped } = prepareImportedConnections(
        connections,
        readyImportList,
        importOverwrite,
      );
      if (toSave.length === 0) {
        onToast(
          skipped === 1
            ? "La conexión ya existía (sin cambios)"
            : `Las ${skipped} conexiones ya existían (sin cambios)`,
        );
        setImportOpen(false);
        return;
      }
      const parts: string[] = [];
      if (added > 0) parts.push(`${added} ${added === 1 ? "agregada" : "agregadas"}`);
      if (updated > 0) parts.push(`${updated} ${updated === 1 ? "actualizada" : "actualizadas"}`);
      if (skipped > 0) parts.push(`${skipped} omitida${skipped === 1 ? "" : "s"}`);
      await onImportBatch(toSave, parts.join(" · "));
      setImportOpen(false);
    } catch (e) {
      setImportErr(normalizeError(e));
    } finally {
      setImportBusy(false);
    }
  };

  const renderConnectionCard = (c: ConnectionProfile) => {
    const activeSessions = openSessions.filter((s) => s.profile.id === c.id);
    const isActive = activeSessions.length > 0;
    const isConnecting = c.id === connectingId;
    const label = c.name || (c.database ? `${c.database} en ${c.host}` : c.host);
    const isDragging = drag?.kind === "conn" && drag.active && drag.id === c.id;
    const isDropOver = dropTarget?.kind === "conn" && dropTarget.id === c.id;
    const probe = probeMap[c.id];

    return (
      <div
        key={c.id}
        data-conn-id={c.id}
        className={`conn-card ${isActive ? "active" : ""} ${isDragging ? "dragging" : ""} ${isDropOver ? "drag-over" : ""}`}
        onDoubleClick={(e) => {
          if ((e.target as HTMLElement).closest("button")) return;
          if (isActive) onFocusSession(activeSessions[0].sessionId);
          else onConnect(c);
        }}
        onContextMenu={(e) => {
          e.preventDefault();
          openCardMenuAt(c, e.clientX, e.clientY);
        }}
        title={tr(
          "Doble clic: conectar o explorar · Clic derecho: más acciones",
          "Double-click: connect or browse · Right-click: more actions",
        )}
      >
        <div style={{ display: "flex", alignItems: "flex-start", justifyContent: "space-between", gap: 8 }}>
          <div style={{ display: "flex", alignItems: "center", gap: 10, minWidth: 0, flex: 1 }}>
            <span
              className="conn-drag-handle"
              onPointerDown={(e) => {
                if (e.button !== 0) return;
                e.preventDefault();
                setDrag({ kind: "conn", id: c.id, startX: e.clientX, startY: e.clientY, active: false });
              }}
              title={tr(
                "Arrastra para reordenar o mover a otra carpeta",
                "Drag to reorder or move to another folder",
              )}
              style={{ marginLeft: -6, flexShrink: 0 }}
            >
              <GripVertical size={15} />
            </span>
            <div className={`conn-icon-tile ${isActive ? "active" : ""}`}>
              <Server size={16} />
            </div>
            <div style={{ minWidth: 0, flex: 1 }}>
              <div style={{ fontWeight: 600, fontSize: 15, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                {label}
              </div>
              <div className="conn-meta">
                {c.user} · {c.ssl ? "TLS/SSL" : "TCP"}
              </div>
            </div>
          </div>
          <div style={{ display: "flex", alignItems: "center", gap: 4, flexShrink: 0 }}>
            {probe && (
              <span
                className={`pgs-chip ${probe.status === "ok" ? "pgs-chip-accent" : probe.status === "err" ? "pgs-chip-danger" : ""}`}
                style={{ fontSize: 11 }}
              >
                {probe.label}
              </span>
            )}
            {isActive && (
              <span className="pgs-chip pgs-chip-accent">
                <CheckCircle2 size={12} />
                <span>
                  {activeSessions.length > 1
                    ? tr(`${activeSessions.length} activas`, `${activeSessions.length} active`)
                    : tr("Activa", "Active")}
                </span>
              </span>
            )}
          </div>
        </div>

        <div className="conn-endpoint-box">
          <div className="conn-endpoint-row" title={`${c.host}:${c.port}`}>
            <Link2 size={12} style={{ color: "var(--pgs-text-3)", flexShrink: 0 }} />
            <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", flex: 1 }}>
              {c.host}:{c.port}
            </span>
            {c.ssl && (
              <span className="pgs-chip pgs-chip-info" style={{ fontSize: 10.5, padding: "1px 6px" }}>
                <ShieldCheck size={11} />
                <span>SSL</span>
              </span>
            )}
          </div>

          <div className="conn-endpoint-row" style={{ flexWrap: "wrap", gap: 5 }}>
            <Database size={12} style={{ color: isActive ? "var(--pgs-accent-text)" : "var(--pgs-text-3)", flexShrink: 0 }} />
            {isActive ? (
              activeSessions.map((s) => (
                <button
                  key={s.sessionId}
                  type="button"
                  onClick={() => onFocusSession(s.sessionId)}
                  className="pgs-chip pgs-chip-accent pgs-mono"
                  style={{ cursor: "pointer", border: "1px solid rgba(0, 196, 140, 0.35)", fontSize: 11.5 }}
                  title={tr(`Explorar ${s.currentDb}`, `Browse ${s.currentDb}`)}
                >
                  {s.currentDb}
                </button>
              ))
            ) : (
              <span
                style={{
                  color: c.database ? "var(--pgs-text)" : "var(--pgs-text-3)",
                  overflow: "hidden",
                  textOverflow: "ellipsis",
                  whiteSpace: "nowrap",
                  fontSize: 12,
                }}
                title={c.database || tr("Todas las bases", "All databases")}
              >
                {c.database || tr("Todas las bases", "All databases")}
              </span>
            )}
          </div>
        </div>

        <div className="conn-card-footer">
          <div style={{ display: "flex", alignItems: "center", gap: 2 }}>
            <button
              type="button"
              className="pgs-btn pgs-btn-sm pgs-btn-ghost"
              onClick={() => openEdit(c)}
              title={tr("Editar conexión", "Edit connection")}
            >
              <Pencil size={13} />
              <span>{tr("Editar", "Edit")}</span>
            </button>
            <button
              type="button"
              className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
              onClick={() => void probeServer(c)}
              title={tr("Probar conectividad y latencia", "Test connectivity & latency")}
            >
              <Activity size={14} />
            </button>
            <button
              type="button"
              className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
              onPointerDown={(e) => e.stopPropagation()}
              onClick={(e) => {
                e.stopPropagation();
                const r = e.currentTarget.getBoundingClientRect();
                openCardMenuAt(c, r.left, r.bottom + 6);
              }}
              title={tr("Más opciones", "More options")}
            >
              <MoreVertical size={14} />
            </button>
          </div>

          <div style={{ display: "flex", alignItems: "center", gap: 5 }}>
            {isActive && (
              <>
                <button
                  type="button"
                  className="pgs-btn pgs-btn-icon pgs-btn-sm"
                  onClick={() => onConnect(c, true)}
                  disabled={isConnecting}
                  title={tr("Abrir otra sesión simultánea a este servidor", "Open another session on this server")}
                >
                  <Plus size={14} />
                </button>
                <button
                  type="button"
                  className="pgs-btn pgs-btn-icon pgs-btn-sm"
                  onClick={() => void onDisconnectProfile(c.id)}
                  title={tr("Desconectar este servidor", "Disconnect this server")}
                >
                  <LogOut size={14} />
                </button>
              </>
            )}
            <button
              type="button"
              className={`pgs-btn pgs-btn-sm ${isActive ? "" : "pgs-btn-primary"}`}
              onClick={() => {
                if (isActive) onFocusSession(activeSessions[0].sessionId);
                else onConnect(c);
              }}
              disabled={isConnecting}
            >
              <Plug size={14} />
              <span>{isConnecting ? tr("Conectando...", "Connecting...") : isActive ? tr("Explorar", "Browse") : tr("Conectar", "Connect")}</span>
            </button>
          </div>
        </div>
      </div>
    );
  };

  const renderConnectionListRow = (c: ConnectionProfile) => {
    const activeSessions = openSessions.filter((s) => s.profile.id === c.id);
    const isActive = activeSessions.length > 0;
    const isConnecting = c.id === connectingId;
    const label = c.name || (c.database ? `${c.database} en ${c.host}` : c.host);
    const isDragging = drag?.kind === "conn" && drag.active && drag.id === c.id;
    const isDropOver = dropTarget?.kind === "conn" && dropTarget.id === c.id;
    const probe = probeMap[c.id];

    return (
      <div
        key={c.id}
        data-conn-id={c.id}
        className={`conn-list-row ${isActive ? "active" : ""} ${isDragging ? "dragging" : ""} ${isDropOver ? "drag-over" : ""}`}
        onDoubleClick={(e) => {
          if ((e.target as HTMLElement).closest("button")) return;
          if (isActive) onFocusSession(activeSessions[0].sessionId);
          else onConnect(c);
        }}
        onContextMenu={(e) => {
          e.preventDefault();
          openCardMenuAt(c, e.clientX, e.clientY);
        }}
      >
        <span
          className="conn-drag-handle"
          onPointerDown={(e) => {
            if (e.button !== 0) return;
            e.preventDefault();
            setDrag({ kind: "conn", id: c.id, startX: e.clientX, startY: e.clientY, active: false });
          }}
          title={tr("Arrastra para reordenar", "Drag to reorder")}
        >
          <GripVertical size={14} />
        </span>
        <div className={`conn-icon-tile ${isActive ? "active" : ""}`} style={{ width: 30, height: 30 }}>
          <Server size={14} />
        </div>
        <div style={{ minWidth: 160, flex: "1.2 1 180px", overflow: "hidden" }}>
          <div style={{ fontWeight: 600, fontSize: 13.5, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
            {label}
          </div>
          <div className="conn-meta" style={{ fontSize: 11.5 }}>
            {c.user}{c.ssl ? " · SSL" : ""}
          </div>
        </div>

        <div className="pgs-mono" style={{ flex: "1 1 170px", fontSize: 12, color: "var(--pgs-text-2)", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
          {c.host}:{c.port}
        </div>

        <div style={{ flex: "1.3 1 200px", minWidth: 140, display: "flex", flexWrap: "wrap", gap: 4, alignItems: "center" }}>
          {isActive ? (
            activeSessions.map((s) => (
              <button
                key={s.sessionId}
                type="button"
                onClick={() => onFocusSession(s.sessionId)}
                className="pgs-chip pgs-chip-accent pgs-mono"
                style={{ cursor: "pointer", border: "1px solid rgba(0, 196, 140, 0.35)", fontSize: 11 }}
              >
                {s.currentDb}
              </button>
            ))
          ) : (
            <span className="pgs-mono" style={{ fontSize: 12, color: c.database ? "var(--pgs-text)" : "var(--pgs-text-3)", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
              {c.database || tr("Todas las bases", "All databases")}
            </span>
          )}
          {probe && (
            <span className={`pgs-chip ${probe.status === "ok" ? "pgs-chip-accent" : probe.status === "err" ? "pgs-chip-danger" : ""}`} style={{ fontSize: 10.5 }}>
              {probe.label}
            </span>
          )}
        </div>

        <div style={{ display: "flex", alignItems: "center", gap: 4, flexShrink: 0 }}>
          {isActive && (
            <button
              type="button"
              className="pgs-btn pgs-btn-icon pgs-btn-sm"
              onClick={() => void onDisconnectProfile(c.id)}
              title={tr("Desconectar", "Disconnect")}
            >
              <LogOut size={13} />
            </button>
          )}
          <button
            type="button"
            className={`pgs-btn pgs-btn-sm ${isActive ? "" : "pgs-btn-primary"}`}
            onClick={() => {
              if (isActive) onFocusSession(activeSessions[0].sessionId);
              else onConnect(c);
            }}
            disabled={isConnecting}
          >
            <Plug size={13} />
            <span>{isConnecting ? tr("Conectando...", "Connecting...") : isActive ? tr("Explorar", "Browse") : tr("Conectar", "Connect")}</span>
          </button>
          <button
            type="button"
            className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
            onPointerDown={(e) => e.stopPropagation()}
            onClick={(e) => {
              e.stopPropagation();
              const r = e.currentTarget.getBoundingClientRect();
              openCardMenuAt(c, r.left, r.bottom + 6);
            }}
            title={tr("Más opciones", "More options")}
          >
            <MoreVertical size={14} />
          </button>
        </div>
      </div>
    );
  };

  return (
    <div style={{ padding: "22px 26px", display: "flex", flexDirection: "column", gap: 16, maxWidth: 1320, width: "100%", margin: "0 auto", userSelect: drag?.active ? "none" : undefined }}>
      <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", justifyContent: "space-between", gap: 12 }}>
        <div style={{ display: "flex", flexDirection: "column", gap: 6 }}>
          <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", gap: 10 }}>
            <h1 style={{ margin: 0, fontSize: 22, fontWeight: 600 }}>{tr("Conexiones", "Connections")}</h1>
            {connections.length > 0 && (
              <div style={{ display: "flex", flexWrap: "wrap", gap: 6 }}>
                <span className="pgs-chip pgs-mono">{connections.length} {connections.length === 1 ? tr("servidor", "server") : tr("servidores", "servers")}</span>
                {groups.length > 0 && (
                  <span className="pgs-chip pgs-mono">{groups.length} {groups.length === 1 ? tr("carpeta", "folder") : tr("carpetas", "folders")}</span>
                )}
                {openSessions.length > 0 && (
                  <span className="pgs-chip pgs-chip-accent pgs-mono">
                    {openSessions.length} {openSessions.length === 1 ? tr("activa", "active") : tr("activas", "active")}
                  </span>
                )}
              </div>
            )}
          </div>
          <p style={{ margin: 0, color: "var(--pgs-text-3)", fontSize: 12.5 }}>
            {tr(
              "Doble clic en una tarjeta para abrir · Arrastra el tirador para reordenar · Contraseñas seguras en Windows.",
              "Double-click a card to open · Drag the handle to reorder · Secure OS credential storage.",
            )}
          </p>
        </div>
        <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", gap: 8 }}>
          <button type="button" className="pgs-btn" onClick={openImport}>
            <Download size={15} />
            <span>{tr("Importar", "Import")}</span>
          </button>
          <button
            type="button"
            className="pgs-btn"
            onClick={openExport}
            disabled={connections.length === 0}
            title={connections.length === 0 ? tr("No hay conexiones para exportar", "No connections to export") : tr("Exportar conexiones para otro dispositivo", "Export connections for another device")}
          >
            <Upload size={15} />
            <span>{tr("Exportar", "Export")}</span>
          </button>
          <button type="button" className="pgs-btn pgs-btn-primary" onClick={() => openNew()}>
            <Plus size={16} />
            <span>{tr("Nueva conexión", "New connection")}</span>
          </button>
        </div>
      </div>

      {connections.length > 0 && (
        <div style={{ display: "flex", flexWrap: "wrap", alignItems: "center", justifyContent: "space-between", gap: 10 }}>
          <div style={{ position: "relative", flex: "1 1 280px", maxWidth: 420, display: "flex", alignItems: "center" }}>
            <Search size={14} style={{ position: "absolute", left: 11, color: "var(--pgs-text-3)", pointerEvents: "none" }} />
            <input
              className="pgs-input"
              style={{ width: "100%", paddingLeft: 32, paddingRight: search ? 30 : 12, height: 34, fontSize: 13 }}
              placeholder={tr("Buscar servidor, host, base o usuario...", "Search server, host, database or user...")}
              value={search}
              onChange={(e) => setSearch(e.target.value)}
            />
            {search && (
              <button
                type="button"
                onClick={() => setSearch("")}
                style={{ position: "absolute", right: 8, border: "none", background: "transparent", color: "var(--pgs-text-3)", cursor: "pointer", display: "grid", placeItems: "center" }}
                aria-label={tr("Limpiar búsqueda", "Clear search")}
              >
                <X size={14} />
              </button>
            )}
          </div>

          <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
            <div className="segmented">
              <button
                type="button"
                className={`segmented-btn ${viewMode === "grid" ? "active" : ""}`}
                onClick={() => changeViewMode("grid")}
                title={tr("Vista en tarjetas", "Grid view")}
              >
                <span style={{ display: "inline-flex", alignItems: "center", gap: 5 }}>
                  <LayoutGrid size={13} />
                  <span>{tr("Tarjetas", "Cards")}</span>
                </span>
              </button>
              <button
                type="button"
                className={`segmented-btn ${viewMode === "list" ? "active" : ""}`}
                onClick={() => changeViewMode("list")}
                title={tr("Vista en lista compacta", "Compact list view")}
              >
                <span style={{ display: "inline-flex", alignItems: "center", gap: 5 }}>
                  <List size={13} />
                  <span>{tr("Lista", "List")}</span>
                </span>
              </button>
            </div>
          </div>
        </div>
      )}

      {error && <ErrorCard error={error} onDismiss={onClearError} />}

      {connections.length === 0 ? (
        <div className="pgs-card" style={{ padding: "40px 36px", textAlign: "center", display: "flex", flexDirection: "column", alignItems: "center", gap: 12 }}>
          <Server size={28} color="var(--pgs-accent-text)" />
          <div style={{ fontSize: 16, fontWeight: 600 }}>{tr("Aún no tienes conexiones guardadas", "No saved connections yet")}</div>
          <p style={{ margin: 0, color: "var(--pgs-text-2)", maxWidth: 420 }}>
            {tr("Agrega tu primer servidor PostgreSQL escribiendo host y usuario, o pegando una URL ", "Add your first PostgreSQL server by entering host and user, or pasting a ")}
            <span className="pgs-mono">postgres://</span>
            {tr(".", " URL.")}
          </p>
          <div style={{ display: "flex", flexWrap: "wrap", gap: 10, justifyContent: "center", alignItems: "center", marginTop: 6, width: "100%", maxWidth: 448 }}>
            <button type="button" className="pgs-btn" style={{ flex: "1 1 200px" }} onClick={openImport}>
              <Download size={15} />
              <span>{tr("Importar conexiones", "Import connections")}</span>
            </button>
            <button type="button" className="pgs-btn pgs-btn-primary" style={{ flex: "1 1 200px" }} onClick={() => openNew()}>
              <Plus size={15} strokeWidth={2.3} />
              <span>{tr("Crear primera conexión", "Add first connection")}</span>
            </button>
          </div>
        </div>
      ) : filteredConnections.length === 0 ? (
        <div className="pgs-card" style={{ padding: 28, textAlign: "center", display: "flex", flexDirection: "column", alignItems: "center", gap: 10 }}>
          <Search size={22} color="var(--pgs-text-3)" />
          <div style={{ fontSize: 14.5, fontWeight: 600 }}>{tr(`Ninguna conexión coincide con «${search}»`, `No connections match "${search}"`)}</div>
          <button type="button" className="pgs-btn pgs-btn-sm" onClick={() => setSearch("")}>
            {tr("Limpiar búsqueda", "Clear search")}
          </button>
        </div>
      ) : (
        <div className="conn-groups">
          {(looseConnections.length > 0 || (drag?.kind === "conn" && drag.active && groups.length > 0)) && (
            <div className="conn-group-section">
              {groups.length > 0 && (
                <div
                  data-group-drop=""
                  className={`conn-group-header ${dropTarget?.kind === "group" && dropTarget.name === "" ? "drag-over" : ""}`}
                >
                  <div className="conn-group-toggle" style={{ cursor: "default" }}>
                    <Server size={16} color="var(--pgs-text-3)" />
                    <span>Sin carpeta</span>
                    <span className="conn-group-count">{looseConnections.length}</span>
                  </div>
                </div>
              )}
              {looseConnections.length > 0 && (
                viewMode === "grid" ? (
                  <div className="conn-grid">{looseConnections.map(renderConnectionCard)}</div>
                ) : (
                  <div className="conn-list">{looseConnections.map(renderConnectionListRow)}</div>
                )
              )}
            </div>
          )}

          {groups.map((g) => {
            const members = filteredConnections.filter((c) => c.group.trim() === g);
            if (q && members.length === 0) return null;
            const open = q ? true : !isCollapsed(g);
            const isDropOver = dropTarget?.kind === "group" && dropTarget.name === g;
            return (
              <div key={g} className="conn-group-section">
                <div
                  data-group-drop={g}
                  className={`conn-group-header ${isDropOver ? "drag-over" : ""}`}
                >
                  <button
                    type="button"
                    className="conn-group-toggle"
                    onClick={() => toggleGroup(g)}
                    title={open ? tr("Plegar carpeta", "Collapse folder") : tr("Abrir carpeta", "Expand folder")}
                  >
                    {open ? (
                      <ChevronDown size={15} color="var(--pgs-text-3)" />
                    ) : (
                      <ChevronRight size={15} color="var(--pgs-text-3)" />
                    )}
                    {open ? (
                      <FolderOpen size={17} color="var(--pgs-accent-text)" />
                    ) : (
                      <Folder size={17} color="var(--pgs-accent-text)" />
                    )}
                    <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                      {g}
                    </span>
                    <span className="conn-group-count">{members.length}</span>
                  </button>

                  <div className="conn-group-actions">
                    <button
                      type="button"
                      className="pgs-btn pgs-btn-sm pgs-btn-ghost"
                      onClick={() => openNew(g)}
                      title={tr(`Nueva conexión en ${g}`, `New connection in ${g}`)}
                    >
                      <Plus size={13} />
                      <span>{tr("Agregar", "Add")}</span>
                    </button>
                    <button
                      type="button"
                      className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                      onClick={() => {
                        setRenamingGroup(g);
                        setRenameGroupInput(g);
                      }}
                      title={tr(`Editar carpeta ${g}`, `Edit folder ${g}`)}
                    >
                      <Pencil size={13} />
                    </button>
                    {groups.length > 1 && (
                      <span
                        className="conn-drag-handle"
                        onPointerDown={(e) => {
                          if (e.button !== 0) return;
                          e.preventDefault();
                          setDrag({
                            kind: "group",
                            name: g,
                            startX: e.clientX,
                            startY: e.clientY,
                            active: false,
                          });
                        }}
                        title={tr("Arrastra para reordenar carpeta", "Drag to reorder folder")}
                      >
                        <GripVertical size={15} />
                      </span>
                    )}
                  </div>
                </div>

                {open && (
                  viewMode === "grid" ? (
                    <div className="conn-grid">{members.map(renderConnectionCard)}</div>
                  ) : (
                    <div className="conn-list">{members.map(renderConnectionListRow)}</div>
                  )
                )}
              </div>
            );
          })}
        </div>
      )}

      {cardMenu && (
        <div
          className="conn-menu-popover"
          style={{
            position: "fixed",
            left: cardMenu.left,
            top: cardMenu.top,
            bottom: "auto",
            right: "auto",
          }}
          onPointerDown={(e) => e.stopPropagation()}
        >
          {(() => {
            const p = cardMenu.profile;
            const active = openSessions.some((s) => s.profile.id === p.id);
            const name = p.name || p.host;
            return (
              <>
                <button
                  type="button"
                  className="conn-menu-item"
                  onClick={() => {
                    setCardMenu(null);
                    onConnect(p, active);
                  }}
                >
                  <Plug size={14} />
                  <span>{active ? tr("Abrir otra sesión simultánea", "Open another session") : tr("Conectar", "Connect")}</span>
                </button>
                <button
                  type="button"
                  className="conn-menu-item"
                  onClick={() => {
                    setCardMenu(null);
                    void probeServer(p);
                  }}
                >
                  <Activity size={14} />
                  <span>{tr("Probar latencia", "Test latency")}</span>
                </button>
                <button
                  type="button"
                  className="conn-menu-item"
                  onClick={() => {
                    setCardMenu(null);
                    openEdit(p);
                  }}
                >
                  <Pencil size={14} />
                  <span>{tr("Editar conexión", "Edit connection")}</span>
                </button>
                <button
                  type="button"
                  className="conn-menu-item"
                  onClick={() => {
                    setCardMenu(null);
                    setMoving(p);
                    setMoveGroupInput("");
                  }}
                >
                  <FolderInput size={14} />
                  <span>{tr("Mover a carpeta…", "Move to folder…")}</span>
                </button>
                <button
                  type="button"
                  className="conn-menu-item"
                  onClick={() => {
                    setCardMenu(null);
                    openEdit({
                      ...p,
                      id: crypto.randomUUID(),
                      name: `${name} (copia)`,
                    });
                  }}
                >
                  <Copy size={14} />
                  <span>Duplicar</span>
                </button>
                {active && (
                  <button
                    type="button"
                    className="conn-menu-item"
                    onClick={() => {
                      setCardMenu(null);
                      void onDisconnectProfile(p.id);
                    }}
                  >
                    <LogOut size={14} />
                    <span>Desconectar</span>
                  </button>
                )}
                <button
                  type="button"
                  className="conn-menu-item danger"
                  onClick={() => {
                    setCardMenu(null);
                    void onDelete(p.id);
                  }}
                >
                  <Trash2 size={14} />
                  <span>Eliminar</span>
                </button>
              </>
            );
          })()}
        </div>
      )}

      {editing && (
        <div className="modal-backdrop" onClick={() => setEditing(null)}>
          <div className="modal-card" onClick={(e) => e.stopPropagation()}>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "14px 18px", borderBottom: "1px solid var(--pgs-line)" }}>
              <span style={{ fontWeight: 600, fontSize: 15 }}>
                {connections.some((x) => x.id === editing.id) ? tr("Editar conexión", "Edit connection") : tr("Nueva conexión", "New connection")}
              </span>
              <button type="button" className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost" onClick={() => setEditing(null)}>
                <X size={16} />
              </button>
            </div>

            <div style={{ padding: 18, display: "flex", flexDirection: "column", gap: 12, overflowY: "auto" }}>
              {formErr && <ErrorCard error={formErr} onDismiss={() => setFormErr(null)} />}
              {testOk && (
                <div className="pgs-chip pgs-chip-accent" style={{ padding: "8px 12px" }}>
                  <CheckCircle2 size={15} />
                  <span>{testOk}</span>
                </div>
              )}

              <div className="pgs-field-group">
                <div className="pgs-label-row">
                  <span className="pgs-label" style={{ display: "flex", alignItems: "center", gap: 5 }}>
                    <Link2 size={13} />
                    <span>{tr("Pegar URL de conexión (opcional)", "Paste connection URL (optional)")}</span>
                  </span>
                </div>
                <input
                  className="pgs-input pgs-mono"
                  placeholder={tr("postgres://usuario:clave@host:5432/base", "postgres://user:password@host:5432/database")}
                  value={urlInput}
                  onChange={(e) => applyUrl(e.target.value)}
                />
              </div>

              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
                <div className="pgs-field-group">
                  <span className="pgs-label">{tr("Nombre", "Name")}</span>
                  <input
                    className="pgs-input"
                    placeholder={tr("Ej. Producción VPS", "e.g. Production Server")}
                    value={editing.name}
                    onChange={(e) => setEditing({ ...editing, name: e.target.value })}
                  />
                </div>
                <div className="pgs-field-group">
                  <span className="pgs-label">{tr("Grupo (opcional)", "Group (optional)")}</span>
                  <input
                    className="pgs-input"
                    placeholder={tr("Ej. Producción", "e.g. Production")}
                    value={editing.group}
                    onChange={(e) => setEditing({ ...editing, group: e.target.value })}
                  />
                </div>
              </div>

              <div style={{ display: "grid", gridTemplateColumns: "1fr 110px", gap: 10 }}>
                <div className="pgs-field-group">
                  <span className="pgs-label">{tr("Host o IP", "Host or IP")}</span>
                  <input
                    className="pgs-input pgs-mono"
                    placeholder="127.0.0.1"
                    value={editing.host}
                    onChange={(e) => setEditing({ ...editing, host: e.target.value })}
                  />
                </div>
                <div className="pgs-field-group">
                  <span className="pgs-label">{tr("Puerto", "Port")}</span>
                  <input
                    className="pgs-input pgs-mono"
                    type="number"
                    value={editing.port}
                    onChange={(e) => setEditing({ ...editing, port: Number(e.target.value) || 5432 })}
                  />
                </div>
              </div>

              <div className="pgs-field-group">
                <div className="pgs-label-row">
                  <span className="pgs-label">{tr("Base de datos", "Database")}</span>
                  <span className="pgs-hint">{tr("Vacío para explorar todas", "Empty to browse all")}</span>
                </div>
                <input
                  className="pgs-input pgs-mono"
                  placeholder="postgres"
                  value={editing.database}
                  onChange={(e) => setEditing({ ...editing, database: e.target.value })}
                />
              </div>

              <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
                <div className="pgs-field-group">
                  <span className="pgs-label">{tr("Usuario", "User")}</span>
                  <input
                    className="pgs-input pgs-mono"
                    value={editing.user}
                    onChange={(e) => setEditing({ ...editing, user: e.target.value })}
                  />
                </div>
                <div className="pgs-field-group">
                  <span className="pgs-label">{tr("Contraseña", "Password")}</span>
                  <input
                    className="pgs-input pgs-mono"
                    type="password"
                    value={editing.password}
                    onChange={(e) => setEditing({ ...editing, password: e.target.value })}
                  />
                </div>
              </div>

              <div className="pgs-field-group" style={{ marginTop: 4 }}>
                <label className="pgs-label">SSL / TLS</label>
                <div style={{ display: "flex", gap: 6, flexWrap: "wrap" }}>
                  {(
                    [
                      { value: "disable", label: tr("Desactivado", "Disabled") },
                      { value: "require", label: tr("SSL sin verificar", "Require (unverified)") },
                      { value: "verify-full", label: tr("Verificar certificado", "Verify full") },
                    ] as const
                  ).map((opt) => {
                    const currentMode = editing.sslMode ?? (editing.ssl ? "require" : "disable");
                    const active = currentMode === opt.value;
                    return (
                      <button
                        key={opt.value}
                        type="button"
                        className={`pgs-btn pgs-btn-sm ${active ? "pgs-btn-primary" : ""}`}
                        onClick={() =>
                          setEditing({
                            ...editing,
                            ssl: opt.value !== "disable",
                            sslMode: opt.value,
                          })
                        }
                      >
                        {opt.label}
                      </button>
                    );
                  })}
                </div>
                {(editing.sslMode ?? (editing.ssl ? "require" : "disable")) === "require" && (
                  <div style={{ fontSize: 12, color: "var(--pgs-warn)", marginTop: 4 }}>
                    {tr(
                      "Cifra la conexión pero no verifica el certificado del servidor. Úsalo solo si confías en la red o usas certificado autofirmado.",
                      "Encrypts traffic without verifying the server certificate. Only use on trusted networks or with self-signed certificates.",
                    )}
                  </div>
                )}
                {(editing.sslMode ?? (editing.ssl ? "require" : "disable")) === "verify-full" && (
                  <div className="pgs-field-group" style={{ marginTop: 6 }}>
                    <label className="pgs-label">{tr("Certificado raíz CA (.pem)", "CA root certificate (.pem)")}</label>
                    <input
                      className="pgs-input pgs-mono"
                      placeholder="/path/to/ca-certificate.pem"
                      value={editing.sslRootCert ?? ""}
                      onChange={(e) => setEditing({ ...editing, sslRootCert: e.target.value })}
                    />
                  </div>
                )}
              </div>
            </div>

            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, padding: "12px 18px", borderTop: "1px solid var(--pgs-line)" }}>
              <button type="button" className="pgs-btn pgs-btn-sm" onClick={handleTest} disabled={testing}>
                {testing ? tr("Probando...", "Testing...") : tr("Probar conexión", "Test connection")}
              </button>
              <div style={{ display: "flex", gap: 8 }}>
                <button type="button" className="pgs-btn pgs-btn-sm" onClick={() => handleSave(false)}>
                  {tr("Guardar", "Save")}
                </button>
                <button type="button" className="pgs-btn pgs-btn-sm pgs-btn-primary" onClick={() => handleSave(true)}>
                  {tr("Guardar y conectar", "Save & connect")}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
      {exportOpen && (
        <div className="modal-backdrop" onClick={() => setExportOpen(false)}>
          <div className="modal-card" onClick={(e) => e.stopPropagation()}>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "14px 18px", borderBottom: "1px solid var(--pgs-line)" }}>
              <span style={{ fontWeight: 600, fontSize: 15 }}>{tr("Exportar conexiones", "Export connections")}</span>
              <button type="button" className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost" onClick={() => setExportOpen(false)}>
                <X size={16} />
              </button>
            </div>

            <div style={{ padding: 18, display: "flex", flexDirection: "column", gap: 14, overflowY: "auto" }}>
              {exportErr && <ErrorCard error={exportErr} onDismiss={() => setExportErr(null)} />}
              <p style={{ margin: 0, fontSize: 13, color: "var(--pgs-text-2)" }}>
                {tr(
                  "Genera un archivo compatible con PgSlate en Android y escritorio para mover tus servidores fácilmente.",
                  "Creates a PgSlate bundle compatible with both Desktop and Android to move your servers easily.",
                )}
              </p>

              <div className="pgs-field-group">
                <div className="pgs-label-row">
                  <span className="pgs-label">{tr(`Conexiones (${chosenForExport.length} de ${connections.length})`, `Connections (${chosenForExport.length} of ${connections.length})`)}</span>
                  <button
                    type="button"
                    className="pgs-btn pgs-btn-sm pgs-btn-ghost"
                    style={{ height: 24, padding: "0 8px", fontSize: 12 }}
                    onClick={() => {
                      const allSelected = chosenForExport.length === connections.length;
                      const next: Record<string, boolean> = {};
                      for (const c of connections) next[c.id] = !allSelected;
                      setExportSelected(next);
                    }}
                  >
                    {chosenForExport.length === connections.length ? tr("Ninguna", "None") : tr("Todas", "All")}
                  </button>
                </div>
                <div style={{ display: "flex", flexDirection: "column", gap: 6, maxHeight: 190, overflowY: "auto", padding: 8, borderRadius: "var(--radius-md)", background: "var(--pgs-sunken)", border: "1px solid var(--pgs-line)" }}>
                  {connections.map((c) => {
                    const label = c.name || (c.database ? `${c.database} en ${c.host}` : c.host);
                    return (
                      <label key={c.id} style={{ display: "flex", alignItems: "center", gap: 10, padding: "4px 6px", cursor: "pointer", fontSize: 13 }}>
                        <input
                          type="checkbox"
                          checked={Boolean(exportSelected[c.id])}
                          onChange={(e) => setExportSelected({ ...exportSelected, [c.id]: e.target.checked })}
                        />
                        <div style={{ minWidth: 0, flex: 1 }}>
                          <div style={{ fontWeight: 600, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>{label}</div>
                          <div className="pgs-mono" style={{ fontSize: 11.5, color: "var(--pgs-text-3)", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                            {c.user}@{c.host}:{c.port}/{c.database || "postgres"}
                          </div>
                        </div>
                        {c.group && <span className="pgs-chip">{c.group}</span>}
                      </label>
                    );
                  })}
                </div>
              </div>

              <label style={{ display: "flex", alignItems: "center", gap: 8, cursor: "pointer", fontSize: 13.5 }}>
                <input
                  type="checkbox"
                  checked={exportPasswords}
                  onChange={(e) => setExportPasswords(e.target.checked)}
                />
                <span>{tr("Incluir contraseñas en la exportación", "Include passwords in export")}</span>
              </label>

              <div className="pgs-field-group">
                <div className="pgs-label-row">
                  <span className="pgs-label" style={{ display: "flex", alignItems: "center", gap: 5 }}>
                    <Lock size={13} />
                    <span>{tr("Clave para cifrar el archivo (opcional)", "Passphrase to encrypt file (optional)")}</span>
                  </span>
                </div>
                <input
                  className="pgs-input pgs-mono"
                  type="password"
                  placeholder={tr("Déjalo vacío para JSON sin cifrar", "Leave empty for unencrypted JSON")}
                  value={exportPassphrase}
                  onChange={(e) => setExportPassphrase(e.target.value)}
                />
                <span className="pgs-hint">
                  {exportPassphrase.trim()
                    ? tr("Se cifrará con AES-256-GCM. Necesitarás esta clave al importar.", "Encrypted with AES-256-GCM. You will need this passphrase to import.")
                    : exportPasswords
                      ? tr("Sin clave, las contraseñas quedarán visibles dentro del archivo.", "Without a passphrase, passwords will be visible inside the file.")
                      : tr("Se exportarán los servidores sin contraseñas.", "Servers will be exported without passwords.")}
                </span>
              </div>
            </div>

            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, padding: "12px 18px", borderTop: "1px solid var(--pgs-line)" }}>
              <button
                type="button"
                className="pgs-btn pgs-btn-sm"
                onClick={() => void handleExportAction("copy")}
                disabled={exportBusy || chosenForExport.length === 0}
              >
                <Copy size={14} />
                <span>{tr("Copiar JSON", "Copy JSON")}</span>
              </button>
              <button
                type="button"
                className="pgs-btn pgs-btn-sm pgs-btn-primary"
                onClick={() => void handleExportAction("file")}
                disabled={exportBusy || chosenForExport.length === 0}
              >
                <Upload size={14} />
                <span>{tr("Guardar archivo (.pgslate)", "Save file (.pgslate)")}</span>
              </button>
            </div>
          </div>
        </div>
      )}

      {importOpen && (
        <div className="modal-backdrop" onClick={() => setImportOpen(false)}>
          <div className="modal-card" onClick={(e) => e.stopPropagation()}>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "14px 18px", borderBottom: "1px solid var(--pgs-line)" }}>
              <span style={{ fontWeight: 600, fontSize: 15 }}>{tr("Importar conexiones", "Import connections")}</span>
              <button type="button" className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost" onClick={() => setImportOpen(false)}>
                <X size={16} />
              </button>
            </div>

            <div style={{ padding: 18, display: "flex", flexDirection: "column", gap: 14, overflowY: "auto" }}>
              {importErr && <ErrorCard error={importErr} onDismiss={() => setImportErr(null)} />}

              <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 10 }}>
                <span style={{ fontSize: 13, color: "var(--pgs-text-2)" }}>
                  {tr("Abre el archivo exportado desde tu dispositivo o pega el JSON / URLs ", "Open an exported file or paste JSON / ")}
                  <span className="pgs-mono">postgres://</span>
                  {tr(".", " URLs.")}
                </span>
                <button type="button" className="pgs-btn pgs-btn-sm" onClick={() => void handlePickImportFile()} style={{ flexShrink: 0 }}>
                  <FileUp size={14} />
                  <span>{tr("Elegir archivo", "Choose file")}</span>
                </button>
              </div>

              <div className="pgs-field-group">
                <span className="pgs-label">{tr("Contenido a importar", "Content to import")}</span>
                <textarea
                  className="pgs-input pgs-mono"
                  style={{ minHeight: 110, padding: "10px 12px", resize: "vertical", fontSize: 12 }}
                  placeholder={tr(
                    '{"format": "pgslate-connections", ...} o postgres://usuario:clave@host:5432/base',
                    '{"format": "pgslate-connections", ...} or postgres://user:password@host:5432/database',
                  )}
                  value={importRaw}
                  onChange={(e) => {
                    setImportRaw(e.target.value);
                    setDecryptedList(null);
                    setImportErr(null);
                  }}
                />
              </div>

              {parsedImport.kind === "error" && (
                <div className="pgs-chip" style={{ color: "var(--pgs-danger)", borderColor: "var(--pgs-danger-border)", background: "var(--pgs-danger-soft)", padding: "8px 12px" }}>
                  <span>{parsedImport.message}</span>
                </div>
              )}

              {parsedImport.kind === "encrypted" && !decryptedList && (
                <div style={{ display: "flex", flexDirection: "column", gap: 10, padding: 12, borderRadius: "var(--radius-md)", background: "var(--pgs-sunken)", border: "1px solid var(--pgs-line)" }}>
                  <div style={{ display: "flex", alignItems: "center", gap: 8, fontSize: 13, fontWeight: 600 }}>
                    <Lock size={14} color="var(--pgs-accent-text)" />
                    <span>{tr("Este archivo está protegido con clave", "This file is passphrase-protected")}</span>
                  </div>
                  <div style={{ display: "flex", gap: 8 }}>
                    <input
                      className="pgs-input pgs-mono"
                      type="password"
                      placeholder={tr("Escribe la clave de cifrado", "Enter decryption passphrase")}
                      value={importPassphrase}
                      onChange={(e) => setImportPassphrase(e.target.value)}
                      onKeyDown={(e) => {
                        if (e.key === "Enter") void handleDecrypt();
                      }}
                    />
                    <button
                      type="button"
                      className="pgs-btn pgs-btn-sm pgs-btn-primary"
                      onClick={() => void handleDecrypt()}
                      disabled={importBusy || !importPassphrase}
                    >
                      <KeyRound size={14} />
                      <span>{tr("Descifrar", "Decrypt")}</span>
                    </button>
                  </div>
                </div>
              )}

              {readyImportList && readyImportList.length > 0 && (
                <div style={{ display: "flex", flexDirection: "column", gap: 10 }}>
                  <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8 }}>
                    <span className="pgs-label">
                      {tr(`Listas para importar (${readyImportList.length})`, `Ready to import (${readyImportList.length})`)}
                    </span>
                  </div>
                  <div style={{ display: "flex", flexDirection: "column", gap: 6, maxHeight: 170, overflowY: "auto", padding: 8, borderRadius: "var(--radius-md)", background: "var(--pgs-sunken)", border: "1px solid var(--pgs-line)" }}>
                    {readyImportList.map((c, idx) => {
                      const label = c.name || (c.database ? `${c.database} en ${c.host}` : c.host);
                      const exists = Boolean(findExistingMatch(connections, c));
                      return (
                        <div key={`${c.id}-${idx}`} style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, padding: "4px 6px", fontSize: 12.5 }}>
                          <div style={{ minWidth: 0 }}>
                            <div style={{ fontWeight: 600, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>{label}</div>
                            <div className="pgs-mono" style={{ fontSize: 11.5, color: "var(--pgs-text-3)", overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                              {c.user}@{c.host}:{c.port}/{c.database || "postgres"}
                            </div>
                          </div>
                          <div style={{ display: "flex", gap: 4, flexShrink: 0 }}>
                            {c.password ? (
                              <span className="pgs-chip" title={tr("Incluye contraseña", "Includes password")}>
                                <KeyRound size={11} />
                              </span>
                            ) : null}
                            <span className={`pgs-chip ${exists ? "" : "pgs-chip-accent"}`}>
                              {exists ? tr("Ya existe", "Exists") : tr("Nueva", "New")}
                            </span>
                          </div>
                        </div>
                      );
                    })}
                  </div>

                  <label style={{ display: "flex", alignItems: "center", gap: 8, cursor: "pointer", fontSize: 13 }}>
                    <input
                      type="checkbox"
                      checked={importOverwrite}
                      onChange={(e) => setImportOverwrite(e.target.checked)}
                    />
                    <span>{tr("Actualizar las conexiones que ya existen", "Update existing matching connections")}</span>
                  </label>
                </div>
              )}
            </div>

            <div style={{ display: "flex", alignItems: "center", justifyContent: "flex-end", gap: 8, padding: "12px 18px", borderTop: "1px solid var(--pgs-line)" }}>
              <button type="button" className="pgs-btn pgs-btn-sm" onClick={() => setImportOpen(false)}>
                {tr("Cancelar", "Cancel")}
              </button>
              <button
                type="button"
                className="pgs-btn pgs-btn-sm pgs-btn-primary"
                onClick={() => void handleConfirmImport()}
                disabled={importBusy || !readyImportList || readyImportList.length === 0}
              >
                <Download size={14} />
                <span>
                  {readyImportList && readyImportList.length > 0
                    ? tr(`Importar (${readyImportList.length})`, `Import (${readyImportList.length})`)
                    : tr("Importar", "Import")}
                </span>
              </button>
            </div>
          </div>
        </div>
      )}

      {moving && (
        <div className="modal-backdrop" onClick={() => setMoving(null)}>
          <div className="modal-card" style={{ width: "min(440px, 100%)" }} onClick={(e) => e.stopPropagation()}>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "14px 18px", borderBottom: "1px solid var(--pgs-line)" }}>
              <div>
                <div style={{ fontWeight: 600, fontSize: 15 }}>{tr("Mover a grupo", "Move to group")}</div>
                <div style={{ fontSize: 12.5, color: "var(--pgs-text-3)" }}>
                  {moving.name || moving.host}
                </div>
              </div>
              <button type="button" className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost" onClick={() => setMoving(null)}>
                <X size={16} />
              </button>
            </div>
            <div style={{ padding: 18, display: "flex", flexDirection: "column", gap: 14 }}>
              {groups.length > 0 && (
                <div className="pgs-field-group">
                  <span className="pgs-label">{tr("Carpetas existentes", "Existing folders")}</span>
                  <div style={{ display: "flex", flexWrap: "wrap", gap: 6 }}>
                    {groups.map((g) => (
                      <button
                        key={g}
                        type="button"
                        className={`pgs-chip ${moving.group.trim() === g ? "pgs-chip-accent" : ""}`}
                        style={{ cursor: "pointer" }}
                        onClick={() => {
                          void moveConnectionToGroup(moving, g);
                          setMoving(null);
                        }}
                      >
                        <Folder size={12} />
                        <span>{g}</span>
                      </button>
                    ))}
                  </div>
                </div>
              )}
              <div className="pgs-field-group">
                <span className="pgs-label">{tr("Grupo nuevo", "New group")}</span>
                <input
                  className="pgs-input"
                  placeholder={tr("Clientes, Producción...", "Clients, Production...")}
                  value={moveGroupInput}
                  onChange={(e) => setMoveGroupInput(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Enter" && moveGroupInput.trim()) {
                      void moveConnectionToGroup(moving, moveGroupInput);
                      setMoving(null);
                    }
                  }}
                />
              </div>
            </div>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, padding: "12px 18px", borderTop: "1px solid var(--pgs-line)" }}>
              {moving.group.trim() ? (
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm pgs-btn-ghost"
                  onClick={() => {
                    void moveConnectionToGroup(moving, "");
                    setMoving(null);
                  }}
                >
                  Sacar del grupo
                </button>
              ) : (
                <span />
              )}
              <button
                type="button"
                className="pgs-btn pgs-btn-sm pgs-btn-primary"
                disabled={!moveGroupInput.trim()}
                onClick={() => {
                  void moveConnectionToGroup(moving, moveGroupInput);
                  setMoving(null);
                }}
              >
                <FolderInput size={14} />
                <span>Mover</span>
              </button>
            </div>
          </div>
        </div>
      )}

      {renamingGroup && (
        <div className="modal-backdrop" onClick={() => setRenamingGroup(null)}>
          <div className="modal-card" style={{ width: "min(440px, 100%)" }} onClick={(e) => e.stopPropagation()}>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "14px 18px", borderBottom: "1px solid var(--pgs-line)" }}>
              <span style={{ fontWeight: 600, fontSize: 15 }}>Grupo «{renamingGroup}»</span>
              <button type="button" className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost" onClick={() => setRenamingGroup(null)}>
                <X size={16} />
              </button>
            </div>
            <div style={{ padding: 18, display: "flex", flexDirection: "column", gap: 10 }}>
              <div className="pgs-field-group">
                <span className="pgs-label">Nombre</span>
                <input
                  className="pgs-input"
                  autoFocus
                  value={renameGroupInput}
                  onChange={(e) => setRenameGroupInput(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Enter" && renameGroupInput.trim() && renameGroupInput.trim() !== renamingGroup) {
                      void handleRenameGroup(renamingGroup, renameGroupInput);
                      setRenamingGroup(null);
                    }
                  }}
                />
              </div>
              <span className="pgs-hint">
                Al deshacer el grupo, sus conexiones se quedan, solo salen de la carpeta.
              </span>
            </div>
            <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", gap: 8, padding: "12px 18px", borderTop: "1px solid var(--pgs-line)" }}>
              <button
                type="button"
                className="pgs-btn pgs-btn-sm"
                onClick={() => {
                  void handleRenameGroup(renamingGroup, "");
                  setRenamingGroup(null);
                }}
              >
                Deshacer grupo
              </button>
              <button
                type="button"
                className="pgs-btn pgs-btn-sm pgs-btn-primary"
                disabled={!renameGroupInput.trim() || renameGroupInput.trim() === renamingGroup}
                onClick={() => {
                  void handleRenameGroup(renamingGroup, renameGroupInput);
                  setRenamingGroup(null);
                }}
              >
                <Check size={14} />
                <span>Renombrar</span>
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
