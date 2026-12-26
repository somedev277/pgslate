import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import {
  ChevronDown,
  ChevronRight,
  Copy,
  Database,
  Eye,
  Globe,
  History,
  Layers,
  LogOut,
  Menu,
  Moon,
  Plus,
  RefreshCw,
  Search,
  Server,
  Sun,
  Table2,
  Terminal,
  X,
} from "lucide-react";
import { api, normalizeError, type CompletionsResponse } from "./api";
import { useTheme } from "./hooks/useTheme";
import { useI18n } from "./i18n";
import type {
  ConnectionProfile,
  ConnectionsLayout,
  ExplainedError,
  HistoryItem,
  OpenSession,
  RowFilter,
  SavedQuery,
  SavedSqlTab,
  SavedSqlTabs,
  SavedTableTab,
  SavedTableTabs,
  TableInfo,
} from "./types";
import { formatRows } from "./utils/sql";
import { ConnectionsView } from "./screens/ConnectionsView";
import { TableView } from "./screens/TableView";
import { SqlEditorView } from "./screens/SqlEditorView";
import { HistoryView } from "./screens/HistoryView";
import { CreateTableModal } from "./screens/CreateTableModal";
import { handleWindowDragMouseDown, WindowControls } from "./components/TitleBar";
import { TabStrip } from "./components/TabStrip";
import { PgsSelect } from "./components/PgsSelect";
import { PgSlateMark } from "./components/PgSlateMark";

type Section = "connections" | "tables" | "sql" | "history";

const NAV_ITEMS: { id: Section; es: string; en: string; shortEs: string; shortEn: string; icon: typeof Database }[] = [
  { id: "connections", es: "Conexiones", en: "Connections", shortEs: "Conex.", shortEn: "Conn.", icon: Server },
  { id: "tables", es: "Tablas", en: "Tables", shortEs: "Tablas", shortEn: "Tables", icon: Table2 },
  { id: "sql", es: "Editor SQL", en: "SQL Editor", shortEs: "SQL", shortEn: "SQL", icon: Terminal },
  { id: "history", es: "Historial", en: "History", shortEs: "Hist.", shortEn: "Hist.", icon: History },
];

const DEFAULT_SQL_TAB = (): SavedSqlTab => ({
  id: crypto.randomUUID(),
  title: "Query 1",
  sql: "SELECT now() AS server_time;",
});

export default function App() {
  const { mode, cycleTheme } = useTheme();
  const { lang, toggleLang, tr } = useI18n();
  const [section, setSection] = useState<Section>("connections");
  const [drawerOpen, setDrawerOpen] = useState(false);

  const [connections, setConnections] = useState<ConnectionProfile[]>([]);
  const [connectionsLayout, setConnectionsLayout] = useState<ConnectionsLayout>({
    groupOrder: [],
    collapsedGroups: [],
  });
  const [openSessions, setOpenSessions] = useState<OpenSession[]>([]);
  const [activeSessionId, setActiveSessionId] = useState<string | null>(null);
  const [collapsedServers, setCollapsedServers] = useState<Record<string, boolean>>({});
  const [collapsedSessions, setCollapsedSessions] = useState<Record<string, boolean>>({});
  const [connectingId, setConnectingId] = useState<string | null>(null);
  const [connError, setConnError] = useState<ExplainedError | null>(null);

  const [tableTabs, setTableTabs] = useState<SavedTableTab[]>([]);
  const [activeTableTab, setActiveTableTab] = useState(0);
  const [treeSearch, setTreeSearch] = useState("");
  const [expandedSchemas, setExpandedSchemas] = useState<Record<string, boolean>>({});
  const [expandedPartitions, setExpandedPartitions] = useState<Record<string, boolean>>({});
  const [addDbServerId, setAddDbServerId] = useState<string | null>(null);
  const [addDbSearch, setAddDbSearch] = useState("");
  const [createTableOpen, setCreateTableOpen] = useState(false);
  const [tableRefreshSeq, setTableRefreshSeq] = useState(0);
  const [sqlRunSeq, setSqlRunSeq] = useState(0);
  const [sidebarPulseKey, setSidebarPulseKey] = useState<string | null>(null);
  const scrollAnimRef = useRef<number | null>(null);
  const pulseTimerRef = useRef<number | null>(null);

  const [sqlTabs, setSqlTabs] = useState<SavedSqlTab[]>(() => [DEFAULT_SQL_TAB()]);
  const [activeSqlTab, setActiveSqlTab] = useState(0);
  const [completionsBySession, setCompletionsBySession] = useState<Record<string, CompletionsResponse>>({});
  const [history, setHistory] = useState<HistoryItem[]>([]);
  const [savedQueries, setSavedQueries] = useState<SavedQuery[]>([]);

  const savedSqlMapRef = useRef<Record<string, SavedSqlTabs>>({});
  const savedTableMapRef = useRef<Record<string, SavedTableTabs>>({});
  const tabsReadyRef = useRef(false);
  const workspaceReadyRef = useRef(false);
  const bootDoneRef = useRef(false);

  const [quickJumpOpen, setQuickJumpOpen] = useState(false);
  const [quickJumpQuery, setQuickJumpQuery] = useState("");
  const [toast, setToast] = useState<string | null>(null);

  const session = useMemo(
    () => openSessions.find((s) => s.sessionId === activeSessionId) ?? openSessions[0] ?? null,
    [openSessions, activeSessionId],
  );
  const groupedServerSessions = useMemo(() => {
    const groups: { profile: ConnectionProfile; sessions: OpenSession[]; databases: string[] }[] = [];
    const byId = new Map<string, number>();
    for (const s of openSessions) {
      const idx = byId.get(s.profile.id);
      if (idx === undefined) {
        byId.set(s.profile.id, groups.length);
        groups.push({ profile: s.profile, sessions: [s], databases: s.databases });
      } else {
        groups[idx].sessions.push(s);
      }
    }
    return groups;
  }, [openSessions]);
  const distinctOpenServerCount = groupedServerSessions.length;
  const activeProfile = session?.profile ?? null;
  const selectedTableTab = tableTabs[activeTableTab] ?? null;
  const selectedTable = selectedTableTab?.table ?? null;

  const triggerSidebarPulse = useCallback((key: string) => {
    setSidebarPulseKey(key);
    if (pulseTimerRef.current !== null) window.clearTimeout(pulseTimerRef.current);
    pulseTimerRef.current = window.setTimeout(() => {
      setSidebarPulseKey((cur) => (cur === key ? null : cur));
    }, 820);
  }, []);

  const scrollSidebarTo = useCallback(
    (attrName: "data-sidebar-session" | "data-sidebar-table", attrVal: string, align: "top" | "center" = "top") => {
      triggerSidebarPulse(attrVal);
      if (scrollAnimRef.current !== null) {
        cancelAnimationFrame(scrollAnimRef.current);
        scrollAnimRef.current = null;
      }
      requestAnimationFrame(() => {
        requestAnimationFrame(() => {
          const trees = Array.from(document.querySelectorAll<HTMLElement>(".sidebar-tree"));
          const container = trees.find((el) => el.offsetParent !== null) ?? trees[0];
          if (!container) return;
          const escaped = typeof CSS !== "undefined" && CSS.escape ? CSS.escape(attrVal) : attrVal.replace(/"/g, '\\"');
          const target = container.querySelector<HTMLElement>(`[${attrName}="${escaped}"]`);
          if (!target) return;

          const cRect = container.getBoundingClientRect();
          const tRect = target.getBoundingClientRect();
          const currentScroll = container.scrollTop;
          const relTop = tRect.top - cRect.top + currentScroll;
          const desired =
            align === "center"
              ? relTop - container.clientHeight / 2 + target.offsetHeight / 2
              : relTop - 8;
          const maxScroll = Math.max(0, container.scrollHeight - container.clientHeight);
          const to = Math.max(0, Math.min(desired, maxScroll));
          const delta = to - currentScroll;
          if (Math.abs(delta) < 2) return;

          const duration = 220;
          const start = performance.now();
          const step = (now: number) => {
            const elapsed = now - start;
            const p = Math.min(1, elapsed / duration);
            const eased = 1 - Math.pow(1 - p, 3);
            container.scrollTop = currentScroll + delta * eased;
            if (p < 1) {
              scrollAnimRef.current = requestAnimationFrame(step);
            } else {
              scrollAnimRef.current = null;
            }
          };
          scrollAnimRef.current = requestAnimationFrame(step);
        });
      });
    },
    [triggerSidebarPulse],
  );

  const showToast = useCallback((msg: string) => {
    setToast(msg);
  }, []);

  useEffect(() => {
    if (!toast) return;
    const t = setTimeout(() => setToast(null), 2600);
    return () => clearTimeout(t);
  }, [toast]);

  const loadStores = useCallback(async () => {
    try {
      const [c, layout, h, s, sqlMap, tableMap] = await Promise.all([
        api.loadConnections(),
        api.loadConnectionsLayout(),
        api.loadHistory(),
        api.loadSavedQueries(),
        api.loadSqlTabs(),
        api.loadTableTabs(),
      ]);
      setConnections(c);
      setConnectionsLayout(layout);
      setHistory(h);
      setSavedQueries(s);
      savedSqlMapRef.current = sqlMap;
      savedTableMapRef.current = tableMap;
      tabsReadyRef.current = true;
      return c;
    } catch {
      return [] as ConnectionProfile[];
    }
  }, []);

  const keyStateRef = useRef({
    section,
    hasSession: Boolean(session),
    sessionId: session?.sessionId ?? null,
    hasActiveTableTab: Boolean(tableTabs[activeTableTab]),
  });
  keyStateRef.current = {
    section,
    hasSession: Boolean(session),
    sessionId: session?.sessionId ?? null,
    hasActiveTableTab: Boolean(tableTabs[activeTableTab]),
  };

  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const keyLow = e.key.toLowerCase();
      const isReloadKey = e.key === "F5" || ((e.ctrlKey || e.metaKey) && keyLow === "r");
      if (isReloadKey) {
        e.preventDefault();
        const st = keyStateRef.current;
        if (st.section === "tables") {
          if (st.hasActiveTableTab) {
            setTableRefreshSeq((n) => n + 1);
            showToast("Tabla actualizada");
          } else if (st.sessionId) {
            void handleRefreshCatalog(st.sessionId);
            showToast(tr("Catálogo actualizado", "Catalog refreshed"));
          }
        } else if (st.section === "sql") {
          setSqlRunSeq((n) => n + 1);
        } else if (st.section === "connections") {
          void loadStores();
          showToast(tr("Conexiones actualizadas", "Connections refreshed"));
        } else if (st.section === "history") {
          void loadStores();
          showToast(tr("Historial actualizado", "History refreshed"));
        }
        return;
      }
      if ((e.ctrlKey || e.metaKey) && keyLow === "k") {
        e.preventDefault();
        if (keyStateRef.current.hasSession) {
          setQuickJumpQuery("");
          setQuickJumpOpen((v) => !v);
        }
      } else if (e.key === "Escape") {
        setQuickJumpOpen(false);
        setDrawerOpen(false);
      }
    };
    window.addEventListener("keydown", onKeyDown, true);
    return () => window.removeEventListener("keydown", onKeyDown, true);
  }, [loadStores, showToast]);

  const loadCompletions = useCallback(async (sessionId: string) => {
    try {
      const c = await api.completions(sessionId);
      setCompletionsBySession((prev) => ({ ...prev, [sessionId]: c }));
    } catch {
      // optional
    }
  }, []);

  const restoreSqlTabsFor = useCallback((profileId: string, sessionId: string) => {
    const saved = savedSqlMapRef.current[profileId];
    setSqlTabs((prev) => {
      const hasAnyContent = prev.some((t) => t.sessionId && (t.sql.trim() || prev.length > 1));
      if (hasAnyContent) {
        return prev.map((t) => (t.sessionId ? t : { ...t, sessionId }));
      }
      if (saved && saved.tabs.length > 0) {
        const mapped = saved.tabs.map((t) => ({ ...t, sessionId }));
        setActiveSqlTab(Math.min(saved.active, mapped.length - 1));
        return mapped;
      }
      return [{ ...DEFAULT_SQL_TAB(), sessionId }];
    });
  }, []);

  useEffect(() => {
    if (bootDoneRef.current) return;
    bootDoneRef.current = true;
    let alive = true;
    (async () => {
      try {
        const [loadedConns, ws] = await Promise.all([loadStores(), api.loadWorkspace()]);
        if (!alive) return;
        const connById = new Map(loadedConns.map((c) => [c.id, c]));
        const items = ws.sessions.filter((item) => connById.has(item.profileId));
        if (items.length === 0) return;

        showToast(items.length === 1 ? tr("Reconectando conexión previa…", "Reconnecting previous session…") : tr("Reconectando conexiones previas…", "Reconnecting previous sessions…"));
        const settled = await Promise.allSettled(
          items.map((item) => {
            const profile = connById.get(item.profileId)!;
            return api.connectProfile(profile, item.database || null, null);
          }),
        );
        if (!alive) return;

        const restored: OpenSession[] = [];
        let activeRestoredId: string | null = null;
        let failedCount = 0;

        settled.forEach((res, idx) => {
          const item = items[idx];
          const profile = connById.get(item.profileId)!;
          if (res.status === "fulfilled") {
            const r = res.value;
            const sessObj: OpenSession = {
              sessionId: r.sessionId,
              profile,
              serverVersion: r.serverVersion,
              currentDb: r.currentDb,
              databases: r.databases,
              schemas: r.schemas,
              tables: r.tables,
            };
            restored.push(sessObj);
            if (item.isActive) activeRestoredId = r.sessionId;
          } else {
            failedCount++;
          }
        });

        if (restored.length === 0) {
          if (failedCount > 0) showToast("No se pudieron reconectar las sesiones anteriores");
          return;
        }

        const chosenActiveId = activeRestoredId ?? restored[0].sessionId;
        const chosenActive = restored.find((s) => s.sessionId === chosenActiveId) ?? restored[0];

        setOpenSessions(restored);
        setActiveSessionId(chosenActive.sessionId);
        void api.setActiveSession(chosenActive.sessionId);
        restoreSqlTabsFor(chosenActive.profile.id, chosenActive.sessionId);

        const mergedTabs: SavedTableTab[] = [];
        const seenTabKeys = new Set<string>();
        restored.forEach((s, i) => {
          const key = `${s.profile.id}|${s.currentDb}`;
          const saved = savedTableMapRef.current[key];
          let incoming: SavedTableTab[] = [];
          if (saved && saved.tabs.length > 0) {
            incoming = saved.tabs.map((tab) => {
              const fresh = s.tables.find(
                (t) => t.schema === tab.table.schema && t.name === tab.table.name,
              );
              return fresh ? { ...tab, table: fresh, sessionId: s.sessionId } : { ...tab, sessionId: s.sessionId };
            });
          } else if (i === 0 && s.tables.length > 0) {
            const first = s.tables[0];
            incoming = [
              {
                id: crypto.randomUUID(),
                title: first.name,
                table: first,
                filters: [],
                sort: null,
                page: 0,
                subtab: "data",
                sessionId: s.sessionId,
              },
            ];
          }
          for (const t of incoming) {
            const tk = `${t.sessionId}|${t.table.schema}|${t.table.name}`;
            if (!seenTabKeys.has(tk)) {
              seenTabKeys.add(tk);
              mergedTabs.push(t);
            }
          }
        });

        if (mergedTabs.length > 0) {
          setTableTabs(mergedTabs);
          const wantedTabIdx = ws.activeTabIndex ?? 0;
          setActiveTableTab(Math.max(0, Math.min(wantedTabIdx, mergedTabs.length - 1)));
        }

        const savedSec = ws.activeSection;
        const nextSec: Section =
          savedSec === "connections" || savedSec === "tables" || savedSec === "sql" || savedSec === "history"
            ? savedSec
            : "tables";
        setSection(nextSec);

        restored.forEach((s) => void loadCompletions(s.sessionId));
        scrollSidebarTo("data-sidebar-session", chosenActive.sessionId, "top");

        if (failedCount > 0) {
          showToast(
            `${restored.length} conectada(s) · ${failedCount} servidor(es) no respondieron`,
          );
        } else {
          showToast(
            restored.length === 1
              ? `Reconectado a ${chosenActive.profile.name || chosenActive.profile.host} (${chosenActive.currentDb})`
              : `${restored.length} conexiones restauradas`,
          );
        }
      } finally {
        workspaceReadyRef.current = true;
      }
    })();
    return () => {
      alive = false;
    };
  }, [loadStores, loadCompletions, restoreSqlTabsFor, scrollSidebarTo, showToast]);

  const restoreTableTabsFor = useCallback(
    (profileId: string, dbName: string, catalogTables: TableInfo[], sessionId: string, append: boolean) => {
      const key = `${profileId}|${dbName}`;
      const saved = savedTableMapRef.current[key];
      let incoming: SavedTableTab[] = [];
      let savedActive = 0;
      if (saved && saved.tabs.length > 0) {
        incoming = saved.tabs.map((tab) => {
          const fresh = catalogTables.find(
            (t) => t.schema === tab.table.schema && t.name === tab.table.name,
          );
          return fresh ? { ...tab, table: fresh, sessionId } : { ...tab, sessionId };
        });
        savedActive = Math.min(saved.active, incoming.length - 1);
      } else if (!append && catalogTables.length > 0) {
        const first = catalogTables[0];
        incoming = [
          {
            id: crypto.randomUUID(),
            title: first.name,
            table: first,
            filters: [],
            sort: null,
            page: 0,
            subtab: "data",
            sessionId,
          },
        ];
      }

      if (incoming.length === 0) return;

      setTableTabs((prev) => {
        if (!append || prev.length === 0) {
          setActiveTableTab(savedActive);
          return incoming;
        }
        const existingKeys = new Set(
          prev.map((t) => `${t.sessionId}|${t.table.schema}|${t.table.name}`),
        );
        const added = incoming.filter(
          (t) => !existingKeys.has(`${t.sessionId}|${t.table.schema}|${t.table.name}`),
        );
        if (added.length === 0) return prev;
        const merged = [...prev, ...added];
        setActiveTableTab(prev.length);
        return merged;
      });
    },
    [],
  );

  // Persiste pestañas SQL por conexión
  useEffect(() => {
    if (!tabsReadyRef.current || !activeProfile) return;
    const t = setTimeout(() => {
      const id = activeProfile.id;
      const profileTabs = sqlTabs.filter(
        (tab) => !tab.sessionId || openSessions.find((s) => s.sessionId === tab.sessionId)?.profile.id === id,
      );
      if (profileTabs.length === 0) return;
      const isDefaultEmpty =
        profileTabs.length === 1 &&
        !profileTabs[0].sql.trim() &&
        (profileTabs[0].title === "Consulta 1" || profileTabs[0].title === "Query 1");
      const nextMap = { ...savedSqlMapRef.current };
      if (isDefaultEmpty) {
        delete nextMap[id];
      } else {
        nextMap[id] = {
          active: Math.min(activeSqlTab, profileTabs.length - 1),
          tabs: profileTabs.map(({ id: tid, title, sql }) => ({ id: tid, title, sql })),
        };
      }
      savedSqlMapRef.current = nextMap;
      void api.saveSqlTabs(nextMap);
    }, 500);
    return () => clearTimeout(t);
  }, [activeProfile, openSessions, sqlTabs, activeSqlTab]);

  // Persiste pestañas de tablas por cada sesión abierta (conexión + base de datos)
  useEffect(() => {
    if (!tabsReadyRef.current || openSessions.length === 0) return;
    const t = setTimeout(() => {
      const nextMap = { ...savedTableMapRef.current };
      const activeTabId = tableTabs[activeTableTab]?.id;
      for (const s of openSessions) {
        const key = `${s.profile.id}|${s.currentDb}`;
        const tabsForSession = tableTabs.filter((tab) => tab.sessionId === s.sessionId);
        if (tabsForSession.length === 0) {
          delete nextMap[key];
        } else {
          const activeIdx = Math.max(
            0,
            tabsForSession.findIndex((tab) => tab.id === activeTabId),
          );
          nextMap[key] = {
            active: activeIdx,
            tabs: tabsForSession.map(({ id, title, table, filters, sort, page, subtab }) => ({
              id,
              title,
              table,
              filters,
              sort,
              page,
              subtab,
            })),
          };
        }
      }
      savedTableMapRef.current = nextMap;
      void api.saveTableTabs(nextMap);
    }, 500);
    return () => clearTimeout(t);
  }, [openSessions, tableTabs, activeTableTab]);

  // Persiste qué conexiones/bases están abiertas para restaurarlas al volver a abrir la app
  useEffect(() => {
    if (!workspaceReadyRef.current) return;
    const t = setTimeout(() => {
      const curId = activeSessionId ?? openSessions[0]?.sessionId ?? null;
      const sessions = openSessions.map((s) => ({
        profileId: s.profile.id,
        database: s.currentDb,
        isActive: s.sessionId === curId,
      }));
      void api.saveWorkspace({
        sessions,
        activeSection: section,
        activeTabIndex: activeTableTab,
      });
    }, 350);
    return () => clearTimeout(t);
  }, [openSessions, activeSessionId, section, activeTableTab]);

  const handleConnect = async (
    profile: ConnectionProfile,
    forceNew = false,
    dbOverride?: string,
  ) => {
    if (!forceNew && !dbOverride) {
      const existing = openSessions.find((s) => s.profile.id === profile.id);
      if (existing) {
        setActiveSessionId(existing.sessionId);
        void api.setActiveSession(existing.sessionId);
        setCollapsedServers((prev) => ({ ...prev, [profile.id]: false }));
        setCollapsedSessions((prev) => ({ ...prev, [existing.sessionId]: false }));
        setSection("tables");
        scrollSidebarTo("data-sidebar-session", existing.sessionId, "top");
        return;
      }
    }
    setConnectingId(profile.id);
    setConnError(null);
    try {
      const res = await api.connectProfile(profile, dbOverride ?? null, null);
      const newSession: OpenSession = {
        sessionId: res.sessionId,
        profile,
        serverVersion: res.serverVersion,
        currentDb: res.currentDb,
        databases: res.databases,
        schemas: res.schemas,
        tables: res.tables,
      };
      const wasEmpty = openSessions.length === 0;
      setOpenSessions((prev) => [...prev, newSession]);
      setActiveSessionId(res.sessionId);
      setCollapsedServers((prev) => ({ ...prev, [profile.id]: false }));
      setCollapsedSessions((prev) => ({ ...prev, [res.sessionId]: false }));
      restoreSqlTabsFor(profile.id, res.sessionId);
      restoreTableTabsFor(profile.id, res.currentDb, res.tables, res.sessionId, !wasEmpty);
      setSection("tables");
      scrollSidebarTo("data-sidebar-session", res.sessionId, "top");
      showToast(`Conectado a ${profile.name || profile.host} (${res.currentDb})`);
      const list = await api.loadConnections();
      setConnections(list);
      void loadCompletions(res.sessionId);
    } catch (e) {
      setConnError(normalizeError(e));
    } finally {
      setConnectingId(null);
    }
  };

  const handleSwitchDb = async (sessionId: string, db: string) => {
    try {
      const res = await api.switchDatabase(db, sessionId);
      setOpenSessions((prev) =>
        prev.map((s) =>
          s.sessionId === sessionId
            ? {
                ...s,
                serverVersion: res.serverVersion,
                currentDb: res.currentDb,
                databases: res.databases,
                schemas: res.schemas,
                tables: res.tables,
              }
            : s,
        ),
      );
      setTableTabs((prev) => prev.filter((t) => t.sessionId !== sessionId));
      const targetSession = openSessions.find((s) => s.sessionId === sessionId);
      if (targetSession) {
        setCollapsedServers((prev) => ({ ...prev, [targetSession.profile.id]: false }));
        setCollapsedSessions((prev) => ({ ...prev, [sessionId]: false }));
        restoreTableTabsFor(targetSession.profile.id, res.currentDb, res.tables, sessionId, true);
      }
      scrollSidebarTo("data-sidebar-session", sessionId, "top");
      showToast(`Base cambiada a ${res.currentDb}`);
      void loadCompletions(sessionId);
    } catch (e) {
      setConnError(normalizeError(e));
    }
  };

  const handleDisconnectSession = async (sessionId?: string) => {
    if (!sessionId) {
      await api.disconnect(null);
      setOpenSessions([]);
      setActiveSessionId(null);
      setTableTabs([]);
      setActiveTableTab(0);
      setSqlTabs([DEFAULT_SQL_TAB()]);
      setActiveSqlTab(0);
      setCompletionsBySession({});
      setSection("connections");
      showToast(tr("Todas las sesiones desconectadas", "All sessions disconnected"));
      return;
    }

    await api.disconnect(sessionId);
    const remaining = openSessions.filter((s) => s.sessionId !== sessionId);
    setOpenSessions(remaining);
    setCompletionsBySession((prev) => {
      const next = { ...prev };
      delete next[sessionId];
      return next;
    });
    setTableTabs((prev) => {
      const next = prev.filter((t) => t.sessionId !== sessionId);
      setActiveTableTab((cur) => Math.min(cur, Math.max(0, next.length - 1)));
      return next;
    });
    const fallbackSid = remaining[0]?.sessionId ?? null;
    setSqlTabs((prev) =>
      prev.map((t) => (t.sessionId === sessionId ? { ...t, sessionId: fallbackSid } : t)),
    );
    if (activeSessionId === sessionId) {
      setActiveSessionId(fallbackSid);
      if (fallbackSid) void api.setActiveSession(fallbackSid);
      else setSection("connections");
    }
    showToast(tr("Sesión desconectada", "Session disconnected"));
  };

  const handleDisconnectProfile = async (profileId: string) => {
    const matching = openSessions.filter((s) => s.profile.id === profileId);
    for (const s of matching) {
      await handleDisconnectSession(s.sessionId);
    }
  };

  const handleRefreshCatalog = async (sessionId?: string) => {
    const sid = sessionId ?? activeSessionId;
    if (!sid) return;
    try {
      const res = await api.refreshCatalog(sid);
      setOpenSessions((prev) =>
        prev.map((s) =>
          s.sessionId === sid
            ? {
                ...s,
                serverVersion: res.serverVersion,
                currentDb: res.currentDb,
                databases: res.databases,
                schemas: res.schemas,
                tables: res.tables,
              }
            : s,
        ),
      );
      void loadCompletions(sid);
    } catch (e) {
      showToast(normalizeError(e).title);
    }
  };

  const quickJumpItems = useMemo(() => {
    const q = quickJumpQuery.trim().toLowerCase();
    const out: { session: OpenSession; table: TableInfo }[] = [];
    for (const s of openSessions) {
      for (const t of s.tables) {
        const label = `${s.profile.name || s.profile.host} ${s.currentDb} ${t.schema}.${t.name}`.toLowerCase();
        if (!q || label.includes(q)) {
          out.push({ session: s, table: t });
          if (out.length >= 20) return out;
        }
      }
    }
    return out;
  }, [openSessions, quickJumpQuery]);

  const selectTable = (
    t: TableInfo,
    initialFilter?: RowFilter,
    forceNewTab = false,
    sessionIdOverride?: string,
    revealInSidebar = false,
  ) => {
    const sid = sessionIdOverride ?? session?.sessionId ?? null;
    if (!sid) return;
    setActiveSessionId(sid);
    void api.setActiveSession(sid);

    if (revealInSidebar) {
      const owner = openSessions.find((s) => s.sessionId === sid);
      if (owner) setCollapsedServers((prev) => ({ ...prev, [owner.profile.id]: false }));
      setCollapsedSessions((prev) => ({ ...prev, [sid]: false }));
      setExpandedSchemas((prev) => ({ ...prev, [`${sid}:${t.schema}`]: true }));
      scrollSidebarTo("data-sidebar-table", `${sid}:${t.schema}.${t.name}`, "center");
    }

    if (!initialFilter && !forceNewTab) {
      const existingIdx = tableTabs.findIndex(
        (tab) => tab.sessionId === sid && tab.table.schema === t.schema && tab.table.name === t.name,
      );
      if (existingIdx >= 0) {
        setActiveTableTab(existingIdx);
        setSection("tables");
        setDrawerOpen(false);
        setQuickJumpOpen(false);
        return;
      }
    }
    const nextTab: SavedTableTab = {
      id: crypto.randomUUID(),
      title: t.name,
      table: t,
      filters: initialFilter ? [initialFilter] : [],
      sort: null,
      page: 0,
      subtab: "data",
      sessionId: sid,
    };
    setTableTabs((prev) => {
      const updated = [...prev, nextTab];
      setActiveTableTab(updated.length - 1);
      return updated;
    });
    setSection("tables");
    setDrawerOpen(false);
    setQuickJumpOpen(false);
  };

  const duplicateActiveTableTab = () => {
    const cur = tableTabs[activeTableTab];
    if (!cur) return;
    const copy: SavedTableTab = {
      ...cur,
      id: crypto.randomUUID(),
      title: `${cur.title} (2)`,
      filters: [...cur.filters],
      sort: cur.sort ? { ...cur.sort } : null,
    };
    setTableTabs((prev) => {
      const updated = [...prev.slice(0, activeTableTab + 1), copy, ...prev.slice(activeTableTab + 1)];
      setActiveTableTab(activeTableTab + 1);
      return updated;
    });
  };

  const closeTableTab = (id: string) => {
    setTableTabs((prev) => {
      const idx = prev.findIndex((t) => t.id === id);
      if (idx < 0) return prev;
      const next = prev.filter((t) => t.id !== id);
      setActiveTableTab((cur) => {
        if (next.length === 0) return 0;
        if (idx < cur) return cur - 1;
        if (idx === cur) return Math.min(Math.max(idx - 1, 0), next.length - 1);
        return Math.min(cur, next.length - 1);
      });
      return next;
    });
  };

  const renameTableTab = (id: string, title: string) => {
    setTableTabs((prev) => prev.map((t) => (t.id === id ? { ...t, title } : t)));
  };

  const newSqlTab = (initialSql = "") => {
    setSqlTabs((prev) => {
      const maxN = prev.reduce((acc, t) => {
        const m = /^(?:Consulta|Query) (\d+)$/.exec(t.title);
        return m ? Math.max(acc, Number(m[1])) : acc;
      }, 0);
      const next: SavedSqlTab = {
        id: crypto.randomUUID(),
        title: tr(`Consulta ${maxN + 1}`, `Query ${maxN + 1}`),
        sql: initialSql,
        sessionId: activeSessionId,
      };
      const updated = [...prev, next];
      setActiveSqlTab(updated.length - 1);
      return updated;
    });
  };

  const closeSqlTab = (id: string) => {
    setSqlTabs((prev) => {
      const idx = prev.findIndex((t) => t.id === id);
      if (idx < 0) return prev;
      const next = prev.filter((t) => t.id !== id);
      if (next.length === 0) {
        setActiveSqlTab(0);
        return [DEFAULT_SQL_TAB()];
      }
      setActiveSqlTab((cur) => {
        if (idx < cur) return cur - 1;
        if (idx === cur) return Math.min(Math.max(idx - 1, 0), next.length - 1);
        return Math.min(cur, next.length - 1);
      });
      return next;
    });
  };

  const renameSqlTab = (id: string, title: string) => {
    setSqlTabs((prev) => prev.map((t) => (t.id === id ? { ...t, title } : t)));
  };

  const openSqlInEditor = (sql: string) => {
    const cur = sqlTabs[activeSqlTab];
    if (cur && (!cur.sql.trim() || cur.sql.trim() === sql.trim())) {
      setSqlTabs((prev) => prev.map((t) => (t.id === cur.id ? { ...t, sql } : t)));
    } else {
      newSqlTab(sql);
    }
    setSection("sql");
  };

  const jumpToTable = (
    schema: string,
    tableName: string,
    initialFilter?: RowFilter,
    sessionIdOverride?: string,
  ) => {
    const targetSession =
      openSessions.find((s) => s.sessionId === (sessionIdOverride ?? activeSessionId)) ?? session;
    if (!targetSession) return;
    const sid = targetSession.sessionId;
    const found = targetSession.tables.find((t) => t.schema === schema && t.name === tableName);
    if (found) {
      selectTable(found, initialFilter, false, sid, true);
      return;
    }
    for (const parent of targetSession.tables) {
      const part = parent.partitions?.find((p) => p.schema === schema && p.name === tableName);
      if (part) {
        selectTable(
          {
            schema: part.schema,
            name: part.name,
            kind: "table",
            estRows: part.estRows,
            sizeBytes: part.sizeBytes,
            comment: part.bound,
            partitions: [],
          },
          initialFilter,
          false,
          sid,
          true,
        );
        return;
      }
    }
    selectTable(
      {
        schema,
        name: tableName,
        kind: "table",
        estRows: 0,
        sizeBytes: 0,
        comment: null,
        partitions: [],
      },
      initialFilter,
      false,
      sid,
    );
  };

  const themeLabel =
    mode === "dark" ? tr("Oscuro", "Dark") : mode === "light" ? tr("Claro", "Light") : tr("Sistema", "System");

  const renderBrand = () => (
    <div className="brand-lockup">
      <div className="brand-badge">
        <PgSlateMark size={26} />
      </div>
      <span className="brand-name">
        <span className="brand-o">Pg</span>Slate
      </span>
    </div>
  );

  const renderSidebarContent = (onNavigate?: () => void) => (
    <>
      <nav className="nav-section" aria-label={tr("Navegación principal", "Primary navigation")}>
        {NAV_ITEMS.map((item) => {
          const Icon = item.icon;
          return (
            <button
              key={item.id}
              type="button"
              className={`nav-item ${section === item.id ? "active" : ""}`}
              onClick={() => {
                setSection(item.id);
                if (item.id === "history") void loadStores();
                onNavigate?.();
              }}
            >
              <Icon size={17} />
              <span>{tr(item.es, item.en)}</span>
              {item.id === "tables" && openSessions.length > 0 && (
                <span className="nav-count">
                  {openSessions.reduce((acc, s) => acc + s.tables.length, 0)}
                </span>
              )}
            </button>
          );
        })}
      </nav>

      <div className="sidebar-divider" />

      {openSessions.length > 0 ? (
        <>
          <div style={{ padding: "6px 10px 4px", display: "flex", flexDirection: "column", gap: 6 }}>
            <div style={{ position: "relative" }}>
              <input
                className="pgs-input"
                style={{ height: 30, fontSize: 12.5, paddingLeft: 28 }}
                placeholder={tr("Filtrar tablas...", "Filter tables...")}
                value={treeSearch}
                onChange={(e) => setTreeSearch(e.target.value)}
              />
              <Search
                size={13}
                style={{
                  position: "absolute",
                  left: 9,
                  top: "50%",
                  transform: "translateY(-50%)",
                  color: "var(--pgs-text-3)",
                  pointerEvents: "none",
                }}
              />
            </div>
          </div>

          <div className="sidebar-tree">
            {groupedServerSessions.map((grp) => {
              const serverName = grp.profile.name || grp.profile.host;
              const srvCollapsed = !!collapsedServers[grp.profile.id];
              const isCurrentServer = grp.sessions.some((s) => s.sessionId === session?.sessionId);
              const multiDb = grp.sessions.length > 1;
              const q = treeSearch.trim().toLowerCase();

              return (
                <div key={grp.profile.id} style={{ marginBottom: 10 }}>
                  <div
                    style={{
                      display: "flex",
                      alignItems: "center",
                      gap: 4,
                      padding: "5px 6px",
                      borderRadius: "var(--radius-sm)",
                      background: isCurrentServer ? "var(--pgs-accent-soft)" : "var(--pgs-card)",
                      border: `1px solid ${isCurrentServer ? "rgba(0,196,140,0.35)" : "var(--pgs-line)"}`,
                    }}
                  >
                    <button
                      type="button"
                      onClick={() => {
                        setCollapsedServers((prev) => ({
                          ...prev,
                          [grp.profile.id]: !prev[grp.profile.id],
                        }));
                      }}
                      style={{
                        display: "flex",
                        alignItems: "center",
                        gap: 6,
                        flex: 1,
                        minWidth: 0,
                        border: "none",
                        background: "transparent",
                        color: isCurrentServer ? "var(--pgs-accent-text)" : "var(--pgs-text)",
                        fontSize: 12.5,
                        fontWeight: 600,
                        cursor: "pointer",
                        padding: 0,
                        textAlign: "left",
                      }}
                      title={`${serverName} (${grp.sessions.length} ${
                        grp.sessions.length === 1
                          ? tr("base abierta", "open database")
                          : tr("bases abiertas", "open databases")
                      })`}
                    >
                      {srvCollapsed ? <ChevronRight size={13} /> : <ChevronDown size={13} />}
                      <Server size={12} style={{ flexShrink: 0 }} />
                      <span style={{ overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }}>
                        {serverName}
                      </span>
                      {multiDb && (
                        <span
                          className="pgs-chip pgs-mono"
                          style={{ padding: "0 5px", fontSize: 10, lineHeight: "15px", flexShrink: 0 }}
                        >
                          {grp.sessions.length}
                        </span>
                      )}
                    </button>

                    {grp.databases.length > 1 && (
                      <button
                        type="button"
                        className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                        style={{ width: 22, height: 22 }}
                        onClick={() => {
                          setAddDbSearch("");
                          setAddDbServerId(grp.profile.id);
                        }}
                        title={tr("Abrir otra base de este servidor en paralelo", "Open another database on this server in parallel")}
                      >
                        <Plus size={12} />
                      </button>
                    )}

                    {!multiDb && (
                      <button
                        type="button"
                        className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                        style={{ width: 22, height: 22 }}
                        onClick={() => void handleRefreshCatalog(grp.sessions[0].sessionId)}
                        title={tr("Actualizar catálogo", "Refresh catalog")}
                      >
                        <RefreshCw size={11} />
                      </button>
                    )}

                    <button
                      type="button"
                      className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                      style={{ width: 22, height: 22 }}
                      onClick={() => void handleDisconnectProfile(grp.profile.id)}
                      title={multiDb ? tr("Desconectar todas las bases de este servidor", "Disconnect all databases on this server") : tr("Desconectar servidor", "Disconnect server")}
                    >
                      <X size={12} />
                    </button>
                  </div>

                  {!srvCollapsed && (
                    <div style={{ paddingLeft: 6, paddingTop: 6, display: "flex", flexDirection: "column", gap: 6 }}>
                      {grp.sessions.map((s) => {
                        const sCollapsed = multiDb ? !!collapsedSessions[s.sessionId] : false;
                        const isCurrentSession = s.sessionId === session?.sessionId;
                        const schemaMap = new Map<string, TableInfo[]>();
                        for (const sc of s.schemas) schemaMap.set(sc, []);
                        for (const t of s.tables) {
                          if (q && !t.name.toLowerCase().includes(q) && !t.schema.toLowerCase().includes(q)) continue;
                          if (!schemaMap.has(t.schema)) schemaMap.set(t.schema, []);
                          schemaMap.get(t.schema)!.push(t);
                        }
                        const sGrouped = Array.from(schemaMap.entries()).filter(([, list]) => list.length > 0 || !q);

                        return (
                          <div
                            key={s.sessionId}
                            data-sidebar-session={s.sessionId}
                            style={{ display: "flex", flexDirection: "column", gap: 2 }}
                          >
                            {multiDb ? (
                              <div
                                className={sidebarPulseKey === s.sessionId ? "sidebar-focus-pulse" : undefined}
                                style={{
                                  display: "flex",
                                  alignItems: "center",
                                  gap: 4,
                                  padding: "4px 6px",
                                  borderRadius: "var(--radius-sm)",
                                  background: isCurrentSession ? "rgba(0,196,140,0.09)" : "var(--pgs-sunken)",
                                  border: `1px solid ${isCurrentSession ? "rgba(0,196,140,0.32)" : "var(--pgs-line)"}`,
                                }}
                              >
                                <button
                                  type="button"
                                  onClick={() => {
                                    setActiveSessionId(s.sessionId);
                                    void api.setActiveSession(s.sessionId);
                                    setCollapsedSessions((prev) => ({
                                      ...prev,
                                      [s.sessionId]: !prev[s.sessionId],
                                    }));
                                  }}
                                  style={{
                                    display: "flex",
                                    alignItems: "center",
                                    gap: 5,
                                    flex: 1,
                                    minWidth: 0,
                                    border: "none",
                                    background: "transparent",
                                    color: isCurrentSession ? "var(--pgs-accent-text)" : "var(--pgs-text-2)",
                                    fontSize: 11.5,
                                    lineHeight: 1.25,
                                    fontWeight: isCurrentSession ? 600 : 500,
                                    cursor: "pointer",
                                    padding: 0,
                                    textAlign: "left",
                                  }}
                                  className="pgs-mono"
                                  title={s.currentDb}
                                >
                                  {sCollapsed ? <ChevronRight size={12} style={{ flexShrink: 0 }} /> : <ChevronDown size={12} style={{ flexShrink: 0 }} />}
                                  <Database size={11} style={{ flexShrink: 0 }} />
                                  <span style={{ overflowWrap: "anywhere", wordBreak: "break-word" }}>
                                    {s.currentDb}
                                  </span>
                                </button>
                                <button
                                  type="button"
                                  className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                                  style={{ width: 20, height: 20 }}
                                  onClick={() => void handleRefreshCatalog(s.sessionId)}
                                  title={tr("Actualizar catálogo", "Refresh catalog")}
                                >
                                  <RefreshCw size={10} />
                                </button>
                                <button
                                  type="button"
                                  className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                                  style={{ width: 20, height: 20 }}
                                  onClick={() => void handleDisconnectSession(s.sessionId)}
                                  title={tr(`Cerrar conexión a ${s.currentDb}`, `Close connection to ${s.currentDb}`)}
                                >
                                  <X size={11} />
                                </button>
                              </div>
                            ) : (
                              <div style={{ display: "flex", alignItems: "center", gap: 4, paddingRight: 2, marginBottom: 2 }}>
                                <PgsSelect
                                  mono
                                  style={{ height: 28, fontSize: 12, flex: 1, minWidth: 0 }}
                                  value={s.currentDb}
                                  options={s.databases.map((db) => ({ value: db, label: db }))}
                                  onChange={(db) => void handleSwitchDb(s.sessionId, db)}
                                  title={tr("Cambiar base de datos en esta sesión", "Switch database in this session")}
                                  menuMinWidth={210}
                                />
                              </div>
                            )}

                            {!sCollapsed &&
                              sGrouped.map(([schemaName, list]) => {
                                const scKey = `${s.sessionId}:${schemaName}`;
                                const expanded = Boolean(q) || !!expandedSchemas[scKey];
                                return (
                                  <div key={scKey}>
                                    <button
                                      type="button"
                                      className="tree-schema-header"
                                      onClick={() =>
                                        setExpandedSchemas((prev) => ({ ...prev, [scKey]: !prev[scKey] }))
                                      }
                                    >
                                      {expanded ? <ChevronDown size={13} /> : <ChevronRight size={13} />}
                                      <span className="pgs-mono">{schemaName}</span>
                                      <span style={{ marginLeft: "auto", opacity: 0.7 }}>{list.length}</span>
                                    </button>
                                    {expanded &&
                                      list.map((t) => {
                                        const active =
                                          section === "tables" &&
                                          selectedTableTab?.sessionId === s.sessionId &&
                                          selectedTable?.schema === t.schema &&
                                          selectedTable?.name === t.name;
                                        const partKey = `${s.sessionId}:${t.schema}.${t.name}`;
                                        const parts = t.partitions ?? [];
                                        const hasParts = parts.length > 0;
                                        const partsOpen = !!expandedPartitions[partKey];
                                        return (
                                          <div key={partKey}>
                                            <div style={{ display: "flex", alignItems: "center" }}>
                                              {hasParts && (
                                                <button
                                                  type="button"
                                                  onClick={() =>
                                                    setExpandedPartitions((prev) => ({
                                                      ...prev,
                                                      [partKey]: !prev[partKey],
                                                    }))
                                                  }
                                                  title={
                                                    partsOpen
                                                      ? tr("Comprimir particiones", "Collapse partitions")
                                                      : tr(
                                                          `Desplegar ${parts.length} particiones`,
                                                          `Expand ${parts.length} partitions`,
                                                        )
                                                  }
                                                  style={{
                                                    border: "none",
                                                    background: "transparent",
                                                    color: "var(--pgs-text-3)",
                                                    cursor: "pointer",
                                                    padding: "4px 2px 4px 8px",
                                                    display: "inline-flex",
                                                    alignItems: "center",
                                                  }}
                                                >
                                                  {partsOpen ? <ChevronDown size={12} /> : <ChevronRight size={12} />}
                                                </button>
                                              )}
                                              <button
                                                type="button"
                                                data-sidebar-table={partKey}
                                                className={`tree-table-btn ${active ? "active" : ""} ${sidebarPulseKey === partKey ? "sidebar-focus-pulse" : ""}`}
                                                style={hasParts ? { paddingLeft: 4 } : undefined}
                                                onClick={() => selectTable(t, undefined, false, s.sessionId)}
                                                title={
                                                  hasParts
                                                    ? tr(
                                                        `${t.schema}.${t.name} (${parts.length} particiones)`,
                                                        `${t.schema}.${t.name} (${parts.length} partitions)`,
                                                      )
                                                    : `${t.schema}.${t.name}`
                                                }
                                              >
                                                {hasParts ? (
                                                  <Layers size={13} style={{ flexShrink: 0, color: "var(--pgs-accent-text)" }} />
                                                ) : t.kind === "view" || t.kind === "matview" ? (
                                                  <Eye size={13} style={{ flexShrink: 0, opacity: 0.8 }} />
                                                ) : (
                                                  <Table2 size={13} style={{ flexShrink: 0, opacity: 0.8 }} />
                                                )}
                                                <span className="tree-table-name">{t.name}</span>
                                                {hasParts ? (
                                                  <span
                                                    className="pgs-chip pgs-mono"
                                                    style={{ padding: "0 5px", fontSize: 10.5, lineHeight: "16px" }}
                                                  >
                                                    {parts.length}p
                                                  </span>
                                                ) : (
                                                  t.estRows > 0 && (
                                                    <span className="tree-table-rows">{formatRows(t.estRows)}</span>
                                                  )
                                                )}
                                              </button>
                                            </div>

                                            {hasParts && partsOpen && (
                                              <div style={{ paddingLeft: 18 }}>
                                                {parts.map((p) => {
                                                  const pActive =
                                                    section === "tables" &&
                                                    selectedTableTab?.sessionId === s.sessionId &&
                                                    selectedTable?.schema === p.schema &&
                                                    selectedTable?.name === p.name;
                                                  return (
                                                    <button
                                                      key={`${s.sessionId}:${p.schema}.${p.name}`}
                                                      type="button"
                                                      className={`tree-table-btn ${pActive ? "active" : ""}`}
                                                      style={{ height: 27, fontSize: 12 }}
                                                      onClick={() => jumpToTable(p.schema, p.name, undefined, s.sessionId)}
                                                      title={p.bound ? `${p.name} · ${p.bound}` : p.name}
                                                    >
                                                      <Table2 size={11} style={{ flexShrink: 0, opacity: 0.65 }} />
                                                      <span className="tree-table-name">{p.name}</span>
                                                      {p.estRows > 0 && (
                                                        <span className="tree-table-rows">{formatRows(p.estRows)}</span>
                                                      )}
                                                    </button>
                                                  );
                                                })}
                                              </div>
                                            )}
                                          </div>
                                        );
                                      })}
                                  </div>
                                );
                              })}
                          </div>
                        );
                      })}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </>
      ) : (
        <div className="sidebar-tree">
          <div style={{ padding: "8px 10px", color: "var(--pgs-text-3)", fontSize: 12.5 }}>
            {tr("Elige o crea una conexión para explorar esquemas y tablas.", "Select or create a connection to browse schemas and tables.")}
          </div>
        </div>
      )}

      <div className="sidebar-footer">
        <button
          type="button"
          className="pgs-btn pgs-btn-sm pgs-btn-ghost"
          onClick={cycleTheme}
          title={tr("Cambiar tema", "Switch theme")}
        >
          {mode === "light" ? <Sun size={15} /> : <Moon size={15} />}
          <span>{themeLabel}</span>
        </button>
        <div style={{ display: "flex", alignItems: "center", gap: 2 }}>
          <button
            type="button"
            className="pgs-btn pgs-btn-sm pgs-btn-ghost pgs-mono"
            onClick={toggleLang}
            title={tr("Switch language to English", "Cambiar idioma a español")}
            style={{ padding: "0 7px", fontSize: 11.5 }}
          >
            <Globe size={13} />
            <span>{lang.toUpperCase()}</span>
          </button>
          {openSessions.length > 0 && (
            <button
              type="button"
              className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
              onClick={() => void handleDisconnectSession()}
              title={tr("Desconectar todas las sesiones", "Disconnect all sessions")}
            >
              <LogOut size={15} />
            </button>
          )}
        </div>
      </div>
    </>
  );

  return (
    <div className="app-shell">
      {/* Barra lateral completa (>= 1000px) */}
      <aside className="app-sidebar">
        <div
          className="app-sidebar-header"
          data-tauri-drag-region
          onMouseDown={handleWindowDragMouseDown}
        >
          {renderBrand()}
        </div>
        {renderSidebarContent()}
      </aside>

      {/* Riel de íconos (700px - 999px) */}
      <aside className="app-rail" aria-label={tr("Riel de navegación", "Navigation rail")}>
        <button
          type="button"
          className="brand-badge"
          style={{ marginBottom: 6, cursor: "pointer" }}
          onClick={() => setDrawerOpen(true)}
          title={tr("Abrir árbol de tablas", "Open table explorer")}
        >
          <PgSlateMark size={26} />
        </button>
        {NAV_ITEMS.map((item) => {
          const Icon = item.icon;
          return (
            <button
              key={item.id}
              type="button"
              className={`rail-item ${section === item.id ? "active" : ""}`}
              title={tr(item.es, item.en)}
              onClick={() => {
                setSection(item.id);
                if (item.id === "history") void loadStores();
              }}
            >
              <Icon size={18} />
              <span>{tr(item.shortEs, item.shortEn)}</span>
            </button>
          );
        })}
        <div style={{ marginTop: "auto", display: "flex", flexDirection: "column", gap: 6, alignItems: "center" }}>
          <button
            type="button"
            className="pgs-btn pgs-btn-sm pgs-btn-ghost pgs-mono"
            onClick={toggleLang}
            title={tr("Switch language to English", "Cambiar idioma a español")}
            style={{ width: 40, padding: 0, fontSize: 11 }}
          >
            {lang.toUpperCase()}
          </button>
          <button
            type="button"
            className="pgs-btn pgs-btn-icon pgs-btn-ghost"
            onClick={cycleTheme}
            title={tr(`Tema: ${themeLabel}`, `Theme: ${themeLabel}`)}
          >
            {mode === "light" ? <Sun size={16} /> : <Moon size={16} />}
          </button>
        </div>
      </aside>

      {/* Cajón deslizable (< 1000px cuando se abre) */}
      {drawerOpen && (
        <div className="drawer-backdrop" onClick={() => setDrawerOpen(false)}>
          <div className="drawer-panel" onClick={(e) => e.stopPropagation()}>
            <div className="app-sidebar-header">
              {renderBrand()}
              <button
                type="button"
                className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost"
                onClick={() => setDrawerOpen(false)}
                aria-label={tr("Cerrar menú", "Close menu")}
              >
                <X size={17} />
              </button>
            </div>
            {renderSidebarContent(() => setDrawerOpen(false))}
          </div>
        </div>
      )}

      {/* Área principal */}
      <main className="app-main">
        <header
          className="app-topbar"
          data-tauri-drag-region
          onMouseDown={handleWindowDragMouseDown}
        >
          <div className="topbar-left" data-tauri-drag-region>
            <button
              type="button"
              className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost mobile-menu-btn"
              onClick={() => setDrawerOpen(true)}
              aria-label={tr("Abrir menú", "Open menu")}
            >
              <Menu size={18} />
            </button>
            <Database size={16} color="var(--pgs-accent-text)" style={{ flexShrink: 0 }} />
            <span className="topbar-title" data-tauri-drag-region>
              {section === "tables" && selectedTable
                ? `${selectedTable.schema}.${selectedTable.name}`
                : (() => {
                    const found = NAV_ITEMS.find((i) => i.id === section);
                    return found ? tr(found.es, found.en) : "";
                  })()}
            </span>
          </div>

          <div className="topbar-right" data-tauri-drag-region>
            {session ? (
              <>
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm"
                  onClick={() => {
                    setQuickJumpQuery("");
                    setQuickJumpOpen(true);
                  }}
                  title={tr("Ir a tabla (Ctrl+K)", "Go to table (Ctrl+K)")}
                >
                  <Search size={14} />
                  <span>{tr("Ir a tabla", "Go to table")}</span>
                  <span className="pgs-kbd">Ctrl+K</span>
                </button>
                <button
                  type="button"
                  className="pgs-btn pgs-btn-sm"
                  onClick={() => setCreateTableOpen(true)}
                >
                  <Plus size={14} />
                  <span>{tr("Nueva tabla", "New table")}</span>
                </button>
                <span className="pgs-chip pgs-chip-accent pgs-mono" title={`PostgreSQL ${session.serverVersion}`}>
                  {session.profile.name || session.profile.host} · {session.currentDb}
                </span>
                {openSessions.length > 1 && (
                  <span className="pgs-chip">{openSessions.length} {tr("activas", "active")}</span>
                )}
              </>
            ) : (
              <span className="pgs-chip">{tr("Sin conexión", "Disconnected")}</span>
            )}
            <WindowControls />
          </div>
        </header>

        <div className="app-workspace">
          {section === "connections" && (
            <div className="app-content">
              <ConnectionsView
                connections={connections}
                layout={connectionsLayout}
                openSessions={openSessions}
                connectingId={connectingId}
                error={connError}
                onClearError={() => setConnError(null)}
                onConnect={(p, forceNew) => void handleConnect(p, forceNew)}
                onFocusSession={(sid) => {
                  const owner = openSessions.find((s) => s.sessionId === sid);
                  if (owner) setCollapsedServers((prev) => ({ ...prev, [owner.profile.id]: false }));
                  setCollapsedSessions((prev) => ({ ...prev, [sid]: false }));
                  setActiveSessionId(sid);
                  void api.setActiveSession(sid);
                  setSection("tables");
                  scrollSidebarTo("data-sidebar-session", sid, "top");
                }}
                onDisconnectProfile={handleDisconnectProfile}
                onSave={async (p) => {
                  const list = await api.saveConnection(p);
                  setConnections(list);
                  showToast(tr("Conexión guardada", "Connection saved"));
                }}
                onImportBatch={async (profiles, summary) => {
                  const list = await api.saveConnectionsBatch(profiles);
                  setConnections(list);
                  showToast(summary);
                }}
                onReorder={async (ids) => {
                  const list = await api.reorderConnections(ids);
                  setConnections(list);
                }}
                onSaveLayout={async (nextLayout) => {
                  setConnectionsLayout(nextLayout);
                  await api.saveConnectionsLayout(nextLayout);
                }}
                onToast={showToast}
                onDelete={async (id) => {
                  const list = await api.deleteConnection(id);
                  setConnections(list);
                  await handleDisconnectProfile(id);
                  showToast(tr("Conexión borrada", "Connection deleted"));
                }}
              />
            </div>
          )}

          {section === "tables" && (
            <div className="app-content" style={{ overflow: "hidden" }}>
              {session && tableTabs.length > 0 ? (
                <div style={{ display: "flex", flexDirection: "column", flex: 1, minHeight: 0 }}>
                  <TabStrip
                    items={tableTabs.map((t) => {
                      const tabSess = openSessions.find((s) => s.sessionId === t.sessionId);
                      const sessLabel = tabSess ? `${tabSess.profile.name || tabSess.profile.host}` : "";
                      const sameServerCount = tabSess
                        ? openSessions.filter((s) => s.profile.id === tabSess.profile.id).length
                        : 0;
                      const filterBadge = t.filters.length > 0 ? `(${t.filters.length})` : "";
                      const connBadge =
                        !tabSess || openSessions.length <= 1
                          ? ""
                          : sameServerCount > 1
                            ? distinctOpenServerCount === 1
                              ? tabSess.currentDb
                              : `${sessLabel}·${tabSess.currentDb}`
                            : sessLabel;
                      const badge =
                        connBadge
                          ? `${connBadge}${filterBadge ? ` ${filterBadge}` : ""}`
                          : filterBadge || undefined;
                      return {
                        id: t.id,
                        title: t.title,
                        badge,
                      };
                    })}
                    activeId={tableTabs[activeTableTab]?.id ?? ""}
                    onSelect={(id) => {
                      const idx = tableTabs.findIndex((t) => t.id === id);
                      if (idx >= 0) {
                        setActiveTableTab(idx);
                        const sid = tableTabs[idx]?.sessionId;
                        if (sid) {
                          setActiveSessionId(sid);
                          void api.setActiveSession(sid);
                        }
                      }
                    }}
                    onClose={closeTableTab}
                    onRename={renameTableTab}
                    onAdd={() => {
                      setQuickJumpQuery("");
                      setQuickJumpOpen(true);
                    }}
                    addTitle={tr("Abrir tabla en nueva pestaña (Ctrl+K)", "Open table in new tab (Ctrl+K)")}
                    extraAction={
                      <button
                        type="button"
                        className="tabstrip-add"
                        style={{ borderStyle: "solid", marginLeft: 2 }}
                        onClick={duplicateActiveTableTab}
                        title={tr("Duplicar pestaña actual", "Duplicate active tab")}
                        aria-label={tr("Duplicar pestaña actual", "Duplicate active tab")}
                      >
                        <Copy size={12} />
                      </button>
                    }
                  />
                  {tableTabs.map((tab, idx) => {
                    const isActive = idx === activeTableTab;
                    const tabSid = tab.sessionId ?? activeSessionId;
                    return (
                      <div
                        key={tab.id}
                        style={{
                          display: isActive ? "flex" : "none",
                          flex: 1,
                          minHeight: 0,
                          flexDirection: "column",
                        }}
                      >
                        <TableView
                          sessionId={tabSid}
                          table={tab.table}
                          initialFilters={tab.filters}
                          initialSort={tab.sort}
                          initialPage={tab.page}
                          initialSubtab={tab.subtab}
                          refreshSignal={isActive ? tableRefreshSeq : 0}
                          onTabStateChange={(state) => {
                            setTableTabs((prev) =>
                              prev.map((item) =>
                                item.id === tab.id &&
                                (item.filters !== state.filters ||
                                  item.sort !== state.sort ||
                                  item.page !== state.page ||
                                  item.subtab !== state.subtab)
                                  ? { ...item, ...state }
                                  : item,
                              ),
                            );
                          }}
                          onJumpToTable={(sc, tb, f) => jumpToTable(sc, tb, f, tabSid ?? undefined)}
                          onRefreshCatalog={() => handleRefreshCatalog(tabSid ?? undefined)}
                          onTableDropped={() => {
                            setTableTabs((prev) =>
                              prev.filter(
                                (item) =>
                                  !(
                                    item.sessionId === tab.sessionId &&
                                    item.table.schema === tab.table.schema &&
                                    item.table.name === tab.table.name
                                  ),
                              ),
                            );
                            setActiveTableTab(0);
                          }}
                          onToast={showToast}
                        />
                      </div>
                    );
                  })}
                </div>
              ) : session ? (
                <div style={{ padding: 28, color: "var(--pgs-text-2)", display: "flex", flexDirection: "column", gap: 12, maxWidth: 520 }}>
                  <div style={{ fontSize: 16, fontWeight: 600, color: "var(--pgs-text)" }}>
                    {tr("Elige una tabla del árbol lateral", "Choose a table from the sidebar")}
                  </div>
                  <p style={{ margin: 0 }}>
                    {tr("También puedes pulsar ", "You can also press ")}
                    <span className="pgs-kbd">Ctrl+K</span>
                    {tr(" para saltar a cualquier tabla o crear una nueva.", " to jump to any table or create a new one.")}
                  </p>
                  <div>
                    <button type="button" className="pgs-btn pgs-btn-primary" onClick={() => setCreateTableOpen(true)}>
                      <Plus size={15} />
                      <span>{tr("Nueva tabla", "New table")}</span>
                    </button>
                  </div>
                </div>
              ) : (
                <div style={{ padding: 28, color: "var(--pgs-text-2)" }}>
                  {tr("Conéctate primero desde la pestaña Conexiones.", "Connect first from the Connections tab.")}
                </div>
              )}
            </div>
          )}

          {section === "sql" && (
            <div className="app-content" style={{ overflow: "hidden" }}>
              <TabStrip
                items={sqlTabs.map((t) => ({ id: t.id, title: t.title }))}
                activeId={sqlTabs[activeSqlTab]?.id ?? ""}
                onSelect={(id) => {
                  const idx = sqlTabs.findIndex((t) => t.id === id);
                  if (idx >= 0) setActiveSqlTab(idx);
                }}
                onClose={closeSqlTab}
                onRename={renameSqlTab}
                onAdd={() => newSqlTab("")}
                addTitle={tr("Nueva pestaña SQL", "New SQL tab")}
              />
              {sqlTabs.map((tab, idx) => {
                const isActive = idx === activeSqlTab;
                const tabSid =
                  tab.sessionId && openSessions.some((s) => s.sessionId === tab.sessionId)
                    ? tab.sessionId
                    : activeSessionId;
                return (
                  <div
                    key={tab.id}
                    style={{
                      display: isActive ? "flex" : "none",
                      flex: 1,
                      minHeight: 0,
                      flexDirection: "column",
                    }}
                  >
                    <SqlEditorView
                      sql={tab.sql}
                      onChangeSql={(nextSql) =>
                        setSqlTabs((prev) =>
                          prev.map((item) => (item.id === tab.id ? { ...item, sql: nextSql } : item)),
                        )
                      }
                      sessions={openSessions}
                      selectedSessionId={tabSid}
                      onSelectSession={(sid) =>
                        setSqlTabs((prev) =>
                          prev.map((item) => (item.id === tab.id ? { ...item, sessionId: sid } : item)),
                        )
                      }
                      completions={tabSid ? completionsBySession[tabSid] ?? null : null}
                      runSignal={isActive ? sqlRunSeq : 0}
                      onSaveQuery={async (name, sql) => {
                        const list = await api.saveQuery({
                          id: crypto.randomUUID(),
                          name,
                          sql,
                          createdAt: Date.now(),
                        });
                        setSavedQueries(list);
                      }}
                      onToast={showToast}
                    />
                  </div>
                );
              })}
            </div>
          )}

          {section === "history" && (
            <div className="app-content">
              <HistoryView
                history={history}
                saved={savedQueries}
                onOpenSql={(sql) => {
                  openSqlInEditor(sql);
                }}
                onDeleteSaved={async (id) => {
                  const list = await api.deleteSavedQuery(id);
                  setSavedQueries(list);
                  showToast(tr("Consulta borrada", "Query deleted"));
                }}
                onClearHistory={async () => {
                  await api.clearHistory();
                  setHistory([]);
                  showToast(tr("Historial limpio", "History cleared"));
                }}
                onToast={showToast}
              />
            </div>
          )}
        </div>
      </main>

      {/* Modal crear tabla */}
      {createTableOpen && session && (
        <CreateTableModal
          schemas={session.schemas}
          onExecute={async (sql) => {
            await api.runTransaction([sql], session.sessionId);
            await handleRefreshCatalog(session.sessionId);
            showToast(tr("Tabla creada", "Table created"));
          }}
          onClose={() => setCreateTableOpen(false)}
        />
      )}

      {/* Selector rápido de base adicional dentro del mismo servidor */}
      {addDbServerId && (() => {
        const grp = groupedServerSessions.find((g) => g.profile.id === addDbServerId);
        if (!grp) return null;
        const srvName = grp.profile.name || grp.profile.host;
        const dbQuery = addDbSearch.trim().toLowerCase();
        const dbList = grp.databases.filter((d) => !dbQuery || d.toLowerCase().includes(dbQuery));
        return (
          <div className="modal-backdrop" onClick={() => setAddDbServerId(null)}>
            <div className="modal-card" style={{ width: "min(440px, 100%)" }} onClick={(e) => e.stopPropagation()}>
              <div style={{ display: "flex", alignItems: "center", justifyContent: "space-between", padding: "14px 18px", borderBottom: "1px solid var(--pgs-line)" }}>
                <div>
                  <div style={{ fontWeight: 600, fontSize: 15 }}>{tr(`Conectar base en «${srvName}»`, `Connect database on "${srvName}"`)}</div>
                  <div className="pgs-hint">{tr("Abre varias bases en paralelo dentro del mismo servidor.", "Open multiple databases in parallel on the same server.")}</div>
                </div>
                <button type="button" className="pgs-btn pgs-btn-icon pgs-btn-sm pgs-btn-ghost" onClick={() => setAddDbServerId(null)}>
                  <X size={16} />
                </button>
              </div>
              <div style={{ padding: 12, borderBottom: "1px solid var(--pgs-line)" }}>
                <input
                  className="pgs-input pgs-mono"
                  autoFocus
                  placeholder={tr("Filtrar bases de datos...", "Filter databases...")}
                  value={addDbSearch}
                  onChange={(e) => setAddDbSearch(e.target.value)}
                />
              </div>
              <div style={{ maxHeight: 340, overflowY: "auto", padding: 6, display: "flex", flexDirection: "column", gap: 2 }}>
                {dbList.length === 0 ? (
                  <div style={{ padding: 18, textAlign: "center", color: "var(--pgs-text-3)" }}>
                    {tr("Sin coincidencias", "No matches")}
                  </div>
                ) : (
                  dbList.map((db) => {
                    const existing = grp.sessions.find((s) => s.currentDb === db);
                    return (
                      <button
                        key={db}
                        type="button"
                        className={`tree-table-btn ${existing ? "active" : ""}`}
                        style={{ paddingLeft: 10, height: 36 }}
                        onClick={() => {
                          setAddDbServerId(null);
                          if (existing) {
                            setActiveSessionId(existing.sessionId);
                            void api.setActiveSession(existing.sessionId);
                            setCollapsedServers((prev) => ({ ...prev, [grp.profile.id]: false }));
                            setCollapsedSessions((prev) => ({ ...prev, [existing.sessionId]: false }));
                            setSection("tables");
                            scrollSidebarTo("data-sidebar-session", existing.sessionId, "top");
                          } else {
                            void handleConnect(grp.profile, true, db);
                          }
                        }}
                      >
                        <Database size={14} color={existing ? "var(--pgs-accent-text)" : undefined} />
                        <span className="tree-table-name pgs-mono">{db}</span>
                        <span className={`pgs-chip ${existing ? "pgs-chip-accent" : ""}`} style={{ fontSize: 11, padding: "1px 7px" }}>
                          {existing ? tr("Abierta", "Open") : tr("Abrir", "Connect")}
                        </span>
                      </button>
                    );
                  })
                )}
              </div>
            </div>
          </div>
        );
      })()}

      {/* Buscador rápido Ctrl+K */}
      {quickJumpOpen && openSessions.length > 0 && (
        <div className="modal-backdrop" onClick={() => setQuickJumpOpen(false)}>
          <div className="modal-card" style={{ width: "min(520px, 100%)" }} onClick={(e) => e.stopPropagation()}>
            <div style={{ padding: 12, borderBottom: "1px solid var(--pgs-line)" }}>
              <input
                className="pgs-input"
                autoFocus
                placeholder={tr("Buscar tabla o vista en tus conexiones abiertas...", "Search table or view across open connections...")}
                value={quickJumpQuery}
                onChange={(e) => setQuickJumpQuery(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === "Enter" && quickJumpItems[0]) {
                    selectTable(quickJumpItems[0].table, undefined, false, quickJumpItems[0].session.sessionId, true);
                  }
                }}
              />
            </div>
            <div style={{ maxHeight: 340, overflowY: "auto", padding: 6 }}>
              {quickJumpItems.length === 0 ? (
                <div style={{ padding: 18, textAlign: "center", color: "var(--pgs-text-3)" }}>
                  Sin coincidencias
                </div>
              ) : (
                quickJumpItems.map(({ session: itemSess, table: t }) => (
                  <button
                    key={`${itemSess.sessionId}:${t.schema}.${t.name}`}
                    type="button"
                    className="tree-table-btn"
                    style={{ paddingLeft: 10, height: 36 }}
                    onClick={() => selectTable(t, undefined, false, itemSess.sessionId, true)}
                  >
                    <Table2 size={14} color="var(--pgs-accent-text)" />
                    <span className="tree-table-name pgs-mono">
                      {t.schema}.{t.name}
                    </span>
                    {openSessions.length > 1 && (
                      <span className="pgs-chip" style={{ fontSize: 11, padding: "1px 6px" }}>
                        {itemSess.profile.name || itemSess.profile.host} · {itemSess.currentDb}
                      </span>
                    )}
                    <span className="tree-table-rows">{formatRows(t.estRows)} {tr("filas", "rows")}</span>
                  </button>
                ))
              )}
            </div>
          </div>
        </div>
      )}

      {toast && (
        <div className="pgs-toast" role="status">
          <span className="pgs-toast-text" title={toast}>
            {toast}
          </span>
          <button
            type="button"
            className="pgs-toast-close"
            onClick={() => setToast(null)}
            title={tr("Cerrar aviso", "Dismiss notification")}
            aria-label={tr("Cerrar aviso", "Dismiss notification")}
          >
            <X size={13} />
          </button>
        </div>
      )}
    </div>
  );
}
