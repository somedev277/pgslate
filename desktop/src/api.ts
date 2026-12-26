import { invoke } from "@tauri-apps/api/core";
import { open, save } from "@tauri-apps/plugin-dialog";
import { trNow } from "./i18n";
import type {
  ConnectionProfile,
  ConnectionsLayout,
  ConnectResponse,
  ExplainedError,
  FkOption,
  HistoryItem,
  QueryResult,
  RefIn,
  RelationExploreResponse,
  RowFilter,
  RowSort,
  SavedQuery,
  SavedSqlTabs,
  SavedTableTabs,
  SavedWorkspace,
  TableDetail,
  TableInfo,
} from "./types";

export interface BrowseResponse {
  result: QueryResult;
  totalCount: number | null;
  previewSql: string;
  hasCtid: boolean;
}

export interface RowCellChange {
  column: string;
  type: string;
  value: string | null;
}

export interface RowKey {
  cols: RowCellChange[];
  ctid: string | null;
}

export interface CompletionsResponse {
  tables: Record<string, string[]>;
  foreignKeys: { table: string; column: string; refTable: string; refColumn: string }[];
}

export function isTauriRuntime(): boolean {
  return typeof window !== "undefined" && "__TAURI_INTERNALS__" in window;
}

export function normalizeError(err: unknown): ExplainedError {
  if (err && typeof err === "object" && "title" in err && "explanation" in err) {
    return err as ExplainedError;
  }
  const msg = err instanceof Error ? err.message : String(err);
  return {
    title: trNow("Algo salió mal", "Something went wrong"),
    explanation: msg,
    fix: null,
    code: null,
    position: null,
    facts: [],
    suggestion: null,
    original: msg,
    connectionLost: false,
  };
}

// --- Demo/Preview fallback when opened in a regular browser ---
const DEMO_TABLES: TableInfo[] = [
  { schema: "public", name: "clientes", kind: "table", estRows: 1248, sizeBytes: 421888, comment: "Catálogo principal de clientes" },
  { schema: "public", name: "pedidos", kind: "table", estRows: 8420, sizeBytes: 2457600, comment: "Órdenes de venta" },
  { schema: "public", name: "productos", kind: "table", estRows: 342, sizeBytes: 131072, comment: null },
  { schema: "public", name: "resumen_ventas", kind: "view", estRows: 0, sizeBytes: 0, comment: "Vista mensual" },
  {
    schema: "auditoria",
    name: "eventos",
    kind: "partitioned",
    estRows: 52300,
    sizeBytes: 18874368,
    comment: "Particionada por mes",
    partitions: [
      { schema: "auditoria", name: "eventos_2026_10", estRows: 17100, sizeBytes: 6160384, bound: "FOR VALUES FROM ('2026-10-01') TO ('2026-11-01')" },
      { schema: "auditoria", name: "eventos_2026_11", estRows: 18400, sizeBytes: 6684672, bound: "FOR VALUES FROM ('2026-11-01') TO ('2026-12-01')" },
      { schema: "auditoria", name: "eventos_2026_12", estRows: 16800, sizeBytes: 6029312, bound: "FOR VALUES FROM ('2026-12-01') TO ('2027-01-01')" },
    ],
  },
];

const DEMO_STORAGE_CONN = "pgslate-demo-connections";
const DEMO_STORAGE_HIST = "pgslate-demo-history";
const DEMO_STORAGE_SAVED = "pgslate-demo-saved";
const DEMO_STORAGE_SQL_TABS = "pgslate-demo-sql-tabs";
const DEMO_STORAGE_TABLE_TABS = "pgslate-demo-table-tabs";
const DEMO_STORAGE_LAYOUT = "pgslate-demo-layout";

function demoConnections(): ConnectionProfile[] {
  try {
    const raw = localStorage.getItem(DEMO_STORAGE_CONN);
    if (raw) return JSON.parse(raw);
  } catch {
    // ignore
  }
  return [
    {
      id: "demo-1",
      name: "Production Server (demo)",
      host: "127.0.0.1",
      port: 5432,
      database: "demo_app",
      user: "postgres",
      password: "",
      ssl: false,
      sslMode: "disable",
      lastUsed: Date.now() - 120_000,
      group: "Production",
    },
    {
      id: "demo-2",
      name: "Local dev (demo)",
      host: "localhost",
      port: 5432,
      database: "postgres",
      user: "postgres",
      password: "",
      ssl: false,
      lastUsed: Date.now() - 86_400_000,
      group: "Development",
    },
  ];
}

export const api = {
  async loadConnections(): Promise<ConnectionProfile[]> {
    if (!isTauriRuntime()) return demoConnections();
    return invoke("load_connections");
  },

  async saveConnection(profile: ConnectionProfile): Promise<ConnectionProfile[]> {
    if (!isTauriRuntime()) {
      const list = demoConnections().filter((c) => c.id !== profile.id);
      list.unshift(profile);
      localStorage.setItem(DEMO_STORAGE_CONN, JSON.stringify(list));
      return list;
    }
    return invoke("save_connection", { profile });
  },

  async saveConnectionsBatch(profiles: ConnectionProfile[]): Promise<ConnectionProfile[]> {
    if (!isTauriRuntime()) {
      const map = new Map(demoConnections().map((c) => [c.id, c]));
      for (const p of profiles) map.set(p.id, p);
      const list = Array.from(map.values());
      localStorage.setItem(DEMO_STORAGE_CONN, JSON.stringify(list));
      return list;
    }
    return invoke("save_connections_batch", { profiles });
  },

  async reorderConnections(ids: string[]): Promise<ConnectionProfile[]> {
    if (!isTauriRuntime()) {
      const current = demoConnections();
      const byId = new Map(current.map((c) => [c.id, c]));
      const ordered = ids.map((id) => byId.get(id)).filter((x): x is ConnectionProfile => Boolean(x));
      const rest = current.filter((c) => !ids.includes(c.id));
      const next = [...ordered, ...rest];
      localStorage.setItem(DEMO_STORAGE_CONN, JSON.stringify(next));
      return next;
    }
    return invoke("reorder_connections", { ids });
  },

  async loadConnectionsLayout(): Promise<ConnectionsLayout> {
    if (!isTauriRuntime()) {
      try {
        return JSON.parse(localStorage.getItem(DEMO_STORAGE_LAYOUT) || '{"groupOrder":[],"collapsedGroups":[]}');
      } catch {
        return { groupOrder: [], collapsedGroups: [] };
      }
    }
    return invoke("load_connections_layout");
  },

  async saveConnectionsLayout(layout: ConnectionsLayout): Promise<void> {
    if (!isTauriRuntime()) {
      localStorage.setItem(DEMO_STORAGE_LAYOUT, JSON.stringify(layout));
      return;
    }
    return invoke("save_connections_layout", { layout });
  },

  async deleteConnection(id: string): Promise<ConnectionProfile[]> {
    if (!isTauriRuntime()) {
      const list = demoConnections().filter((c) => c.id !== id);
      localStorage.setItem(DEMO_STORAGE_CONN, JSON.stringify(list));
      return list;
    }
    return invoke("delete_connection", { id });
  },

  async testConnection(profile: ConnectionProfile): Promise<string> {
    if (!isTauriRuntime()) return "16.4 (modo vista previa)";
    return invoke("test_connection", { profile });
  },

  async connectProfile(
    profile: ConnectionProfile,
    dbOverride?: string | null,
    sessionId?: string | null,
  ): Promise<ConnectResponse> {
    if (!isTauriRuntime()) {
      return {
        sessionId: sessionId || crypto.randomUUID(),
        serverVersion: "16.4 (vista previa)",
        currentDb: dbOverride || profile.database || "postgres",
        databases: [dbOverride || profile.database || "postgres", "demo_staging", "analytics"],
        schemas: ["public", "auditoria"],
        tables: DEMO_TABLES,
      };
    }
    return invoke("connect_profile", {
      profile,
      dbOverride: dbOverride ?? null,
      sessionId: sessionId ?? null,
    });
  },

  async switchDatabase(database: string, sessionId?: string | null): Promise<ConnectResponse> {
    if (!isTauriRuntime()) {
      return {
        sessionId: sessionId || "demo-session",
        serverVersion: "16.4 (vista previa)",
        currentDb: database,
        databases: ["demo_app", "demo_staging", "analytics"],
        schemas: ["public", "auditoria"],
        tables: DEMO_TABLES,
      };
    }
    return invoke("switch_database", { sessionId: sessionId ?? null, database });
  },

  async setActiveSession(sessionId: string): Promise<void> {
    if (!isTauriRuntime()) return;
    return invoke("set_active_session", { sessionId });
  },

  async disconnect(sessionId?: string | null): Promise<void> {
    if (!isTauriRuntime()) return;
    return invoke("disconnect", { sessionId: sessionId ?? null });
  },

  async cancelQuery(sessionId?: string | null): Promise<void> {
    if (!isTauriRuntime()) return;
    return invoke("cancel_query", { sessionId: sessionId ?? null });
  },

  async refreshCatalog(sessionId?: string | null): Promise<ConnectResponse> {
    if (!isTauriRuntime()) {
      return {
        sessionId: sessionId || "demo-session",
        serverVersion: "16.4 (vista previa)",
        currentDb: "demo_app",
        databases: ["demo_app", "demo_staging", "analytics"],
        schemas: ["public", "auditoria"],
        tables: DEMO_TABLES,
      };
    }
    return invoke("refresh_catalog", { sessionId: sessionId ?? null });
  },

  async tableDetail(table: TableInfo, sessionId?: string | null): Promise<TableDetail> {
    if (!isTauriRuntime()) {
      return {
        table,
        columns: [
          { name: "id", type: "bigint", baseType: "int8", notNull: true, default: null, position: 1, identity: true, generated: false, comment: null, isPk: true, fk: null },
          { name: "nombre", type: "text", baseType: "text", notNull: true, default: null, position: 2, identity: false, generated: false, comment: "Nombre completo", isPk: false, fk: null },
          { name: "correo", type: "character varying(160)", baseType: "varchar", notNull: true, default: null, position: 3, identity: false, generated: false, comment: null, isPk: false, fk: null },
          { name: "activo", type: "boolean", baseType: "bool", notNull: true, default: "true", position: 4, identity: false, generated: false, comment: null, isPk: false, fk: null },
          { name: "creado_en", type: "timestamp with time zone", baseType: "timestamptz", notNull: true, default: "now()", position: 5, identity: false, generated: false, comment: null, isPk: false, fk: null },
        ],
        indexes: [
          { name: `${table.name}_pkey`, definition: `CREATE UNIQUE INDEX ${table.name}_pkey ON ${table.schema}.${table.name} USING btree (id)`, unique: true, primary: true, sizeBytes: 65536 },
        ],
        constraints: [
          { name: `${table.name}_pkey`, type: "p", typeLabel: "Llave primaria", definition: "PRIMARY KEY (id)" },
        ],
      };
    }
    return invoke("table_detail", { sessionId: sessionId ?? null, table });
  },

  async browseRows(params: {
    sessionId?: string | null;
    schema: string;
    table: string;
    columns: [string, string][];
    filters: RowFilter[];
    sort: RowSort | null;
    limit: number;
    offset: number;
    includeCtid: boolean;
  }): Promise<BrowseResponse> {
    if (!isTauriRuntime()) {
      return {
        result: {
          columns: [
            { name: "id", type: "bigint" },
            { name: "nombre", type: "text" },
            { name: "correo", type: "varchar" },
            { name: "activo", type: "boolean" },
            { name: "creado_en", type: "timestamptz" },
          ],
          rows: [
            ["1", "Alex Rivera", "alex@example.com", "true", "2026-11-12 10:14:22+00"],
            ["2", "Sam Patel", "sam@example.com", "true", "2026-11-15 16:42:01+00"],
            ["3", "Jordan Lee", "jordan@example.com", "false", "2026-11-28 09:05:11+00"],
            ["4", "Casey Kim", null, "true", "2026-12-01 18:20:45+00"],
          ],
          truncated: false,
          updateCount: -1,
          statements: 1,
          millis: 12,
          notices: [],
        },
        totalCount: 4,
        previewSql: `SELECT * FROM ${params.table} LIMIT ${params.limit} OFFSET ${params.offset};`,
        hasCtid: false,
      };
    }
    return invoke("browse_rows", { ...params, sessionId: params.sessionId ?? null });
  },

  async executeSql(sql: string, sessionId?: string | null): Promise<QueryResult> {
    if (!isTauriRuntime()) {
      const hist = await api.loadHistory();
      hist.unshift({
        id: crypto.randomUUID(),
        sql,
        database: "demo_app",
        millis: 18,
        timestamp: Date.now(),
        ok: true,
        rows: 2,
      });
      localStorage.setItem(DEMO_STORAGE_HIST, JSON.stringify(hist.slice(0, 100)));
      return {
        columns: [
          { name: "id", type: "bigint" },
          { name: "nombre", type: "text" },
          { name: "total", type: "numeric" },
        ],
        rows: [
          ["1", "Ana Morales", "1420.50"],
          ["2", "Carlos Vega", "890.00"],
        ],
        truncated: false,
        updateCount: 2,
        statements: 1,
        millis: 18,
        notices: [],
      };
    }
    return invoke("execute_sql", { sessionId: sessionId ?? null, sql });
  },

  async runTransaction(statements: string[], sessionId?: string | null): Promise<number> {
    if (!isTauriRuntime()) return 14;
    return invoke("run_transaction", { sessionId: sessionId ?? null, statements });
  },

  async updateRow(
    schema: string,
    table: string,
    changes: RowCellChange[],
    key: RowKey,
    sessionId?: string | null,
  ): Promise<number> {
    if (!isTauriRuntime()) return 1;
    return invoke("update_row", { sessionId: sessionId ?? null, schema, table, changes, key });
  },

  async updateRowsBatch(
    schema: string,
    table: string,
    updates: { key: RowKey; changes: RowCellChange[] }[],
    sessionId?: string | null,
  ): Promise<number> {
    if (!isTauriRuntime()) return updates.length;
    return invoke("update_rows_batch", { sessionId: sessionId ?? null, schema, table, updates });
  },

  async fkOptions(
    schema: string,
    table: string,
    column: string,
    search?: string | null,
    sessionId?: string | null,
  ): Promise<FkOption[]> {
    if (!isTauriRuntime()) return [];
    return invoke("fk_options", {
      sessionId: sessionId ?? null,
      schema,
      table,
      column,
      search: search ?? null,
    });
  },

  async insertRow(
    schema: string,
    table: string,
    values: RowCellChange[],
    sessionId?: string | null,
  ): Promise<number> {
    if (!isTauriRuntime()) return 1;
    return invoke("insert_row", { sessionId: sessionId ?? null, schema, table, values });
  },

  async deleteRow(
    schema: string,
    table: string,
    key: RowKey,
    sessionId?: string | null,
  ): Promise<number> {
    if (!isTauriRuntime()) return 1;
    return invoke("delete_row", { sessionId: sessionId ?? null, schema, table, key });
  },

  async referencedBy(
    schema: string,
    table: string,
    refColumn?: string | null,
    refValue?: string | null,
    sessionId?: string | null,
  ): Promise<RefIn[]> {
    if (!isTauriRuntime()) {
      if (table === "clientes") {
        return [
          {
            constraint: "pedidos_cliente_id_fkey",
            schema: "public",
            table: "pedidos",
            column: "cliente_id",
            type: "bigint",
            refColumn: refColumn || "id",
            count: refValue ? 14 : null,
          },
          {
            constraint: "eventos_cliente_id_fkey",
            schema: "auditoria",
            table: "eventos",
            column: "cliente_id",
            type: "bigint",
            refColumn: refColumn || "id",
            count: refValue ? 6 : null,
          },
        ];
      }
      return [];
    }
    return invoke("referenced_by", {
      sessionId: sessionId ?? null,
      schema,
      table,
      refColumn: refColumn ?? null,
      refValue: refValue ?? null,
    });
  },

  async exploreRelations(
    schema: string,
    table: string,
    refColumn?: string | null,
    refValue?: string | null,
    maxDepth = 3,
    sessionId?: string | null,
  ): Promise<RelationExploreResponse> {
    if (!isTauriRuntime()) {
      return {
        originSchema: schema,
        originTable: table,
        originColumn: refColumn ?? "id",
        originValue: refValue ?? null,
        originSummary: refValue ? `#${refValue}` : null,
        nodes: [],
      };
    }
    return invoke("explore_relations", {
      sessionId: sessionId ?? null,
      schema,
      table,
      refColumn: refColumn ?? null,
      refValue: refValue ?? null,
      maxDepth,
    });
  },

  async completions(sessionId?: string | null): Promise<CompletionsResponse> {
    if (!isTauriRuntime()) {
      return {
        tables: {
          clientes: ["id", "nombre", "correo", "activo", "creado_en"],
          pedidos: ["id", "cliente_id", "total", "estado", "creado_en"],
          productos: ["id", "sku", "nombre", "precio"],
        },
        foreignKeys: [
          { table: "pedidos", column: "cliente_id", refTable: "clientes", refColumn: "id" },
        ],
      };
    }
    return invoke("completions", { sessionId: sessionId ?? null });
  },

  async columnSuggestions(
    schema: string,
    table: string,
    sessionId?: string | null,
  ): Promise<Record<string, string[]>> {
    if (!isTauriRuntime()) {
      return {};
    }
    return invoke("column_suggestions", {
      sessionId: sessionId ?? null,
      schema,
      table,
    });
  },

  async loadHistory(): Promise<HistoryItem[]> {
    if (!isTauriRuntime()) {
      try {
        return JSON.parse(localStorage.getItem(DEMO_STORAGE_HIST) || "[]");
      } catch {
        return [];
      }
    }
    return invoke("load_history");
  },

  async clearHistory(): Promise<void> {
    if (!isTauriRuntime()) {
      localStorage.removeItem(DEMO_STORAGE_HIST);
      return;
    }
    return invoke("clear_history");
  },

  async loadSavedQueries(): Promise<SavedQuery[]> {
    if (!isTauriRuntime()) {
      try {
        return JSON.parse(localStorage.getItem(DEMO_STORAGE_SAVED) || "[]");
      } catch {
        return [];
      }
    }
    return invoke("load_saved_queries");
  },

  async saveQuery(query: SavedQuery): Promise<SavedQuery[]> {
    if (!isTauriRuntime()) {
      const list = (await api.loadSavedQueries()).filter((q) => q.id !== query.id);
      list.unshift(query);
      localStorage.setItem(DEMO_STORAGE_SAVED, JSON.stringify(list));
      return list;
    }
    return invoke("save_query", { query });
  },

  async deleteSavedQuery(id: string): Promise<SavedQuery[]> {
    if (!isTauriRuntime()) {
      const list = (await api.loadSavedQueries()).filter((q) => q.id !== id);
      localStorage.setItem(DEMO_STORAGE_SAVED, JSON.stringify(list));
      return list;
    }
    return invoke("delete_saved_query", { id });
  },

  async loadSqlTabs(): Promise<Record<string, SavedSqlTabs>> {
    if (!isTauriRuntime()) {
      try {
        return JSON.parse(localStorage.getItem(DEMO_STORAGE_SQL_TABS) || "{}");
      } catch {
        return {};
      }
    }
    return invoke("load_sql_tabs");
  },

  async saveSqlTabs(all: Record<string, SavedSqlTabs>): Promise<void> {
    if (!isTauriRuntime()) {
      localStorage.setItem(DEMO_STORAGE_SQL_TABS, JSON.stringify(all));
      return;
    }
    return invoke("save_sql_tabs", { all });
  },

  async loadTableTabs(): Promise<Record<string, SavedTableTabs>> {
    if (!isTauriRuntime()) {
      try {
        return JSON.parse(localStorage.getItem(DEMO_STORAGE_TABLE_TABS) || "{}");
      } catch {
        return {};
      }
    }
    return invoke("load_table_tabs");
  },

  async saveTableTabs(all: Record<string, SavedTableTabs>): Promise<void> {
    if (!isTauriRuntime()) {
      localStorage.setItem(DEMO_STORAGE_TABLE_TABS, JSON.stringify(all));
      return;
    }
    return invoke("save_table_tabs", { all });
  },

  async loadWorkspace(): Promise<SavedWorkspace> {
    if (!isTauriRuntime()) {
      try {
        return JSON.parse(localStorage.getItem("pgslate_demo_workspace") || '{"sessions":[]}');
      } catch {
        return { sessions: [] };
      }
    }
    return invoke("load_workspace");
  },

  async saveWorkspace(workspace: SavedWorkspace): Promise<void> {
    if (!isTauriRuntime()) {
      localStorage.setItem("pgslate_demo_workspace", JSON.stringify(workspace));
      return;
    }
    return invoke("save_workspace", { workspace });
  },

  async exportCsv(defaultName: string, columns: string[], rows: (string | null)[][]): Promise<boolean> {
    if (!isTauriRuntime()) {
      const lines = [columns, ...rows.map((r) => r.map((v) => v ?? ""))]
        .map((r) => r.map((f) => (/[",\n\r]/.test(f) ? `"${f.replace(/"/g, '""')}"` : f)).join(","))
        .join("\r\n");
      const blob = new Blob(["\uFEFF" + lines], { type: "text/csv;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = defaultName;
      a.click();
      URL.revokeObjectURL(url);
      return true;
    }
    const path = await save({
      defaultPath: defaultName,
      filters: [{ name: "CSV", extensions: ["csv"] }],
    });
    if (!path) return false;
    await invoke("export_csv", { path, columns, rows });
    return true;
  },

  async exportConnectionsFile(defaultName: string, content: string): Promise<boolean> {
    if (!isTauriRuntime()) {
      const blob = new Blob([content], { type: "application/json;charset=utf-8" });
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = defaultName;
      a.click();
      URL.revokeObjectURL(url);
      return true;
    }
    const path = await save({
      defaultPath: defaultName,
      filters: [{ name: "PgSlate Connections", extensions: ["pgslate", "json"] }],
    });
    if (!path) return false;
    await invoke("write_text_file", { path, content });
    return true;
  },

  async importConnectionsFile(): Promise<string | null> {
    if (!isTauriRuntime()) {
      return new Promise((resolve) => {
        const input = document.createElement("input");
        input.type = "file";
        input.accept = ".pgslate,.json,application/json,text/plain";
        input.onchange = async () => {
          const file = input.files?.[0];
          if (!file) {
            resolve(null);
            return;
          }
          resolve(await file.text());
        };
        input.oncancel = () => resolve(null);
        input.click();
      });
    }
    const selected = await open({
      multiple: false,
      directory: false,
      filters: [{ name: "PgSlate Connections", extensions: ["pgslate", "json", "txt"] }],
    });
    if (!selected || Array.isArray(selected)) return null;
    return invoke("read_text_file", { path: selected });
  },
};
