export type ThemeMode = "dark" | "light" | "system";

export type RelKind = "table" | "partitioned" | "view" | "matview" | "foreign";

export type SslMode = "disable" | "require" | "verify-full";

export interface ConnectionProfile {
  id: string;
  name: string;
  host: string;
  port: number;
  database: string;
  user: string;
  password: string;
  ssl: boolean;
  sslMode?: SslMode;
  sslRootCert?: string;
  lastUsed: number;
  group: string;
}

export interface PartitionInfo {
  schema: string;
  name: string;
  estRows: number;
  sizeBytes: number;
  bound: string | null;
}

export interface TableInfo {
  schema: string;
  name: string;
  kind: RelKind;
  estRows: number;
  sizeBytes: number;
  comment: string | null;
  partitions?: PartitionInfo[];
}

export interface RefIn {
  constraint: string;
  schema: string;
  table: string;
  column: string;
  type: string;
  refColumn: string;
  count: number | null;
}

export interface RelationPreviewRow {
  label: string;
  pkColumn: string | null;
  pkType: string | null;
  pkValue: string | null;
}

export interface RelationNode {
  id: string;
  parentId: string | null;
  depth: number;
  direction: "incoming" | "outgoing_via" | "outgoing";
  schema: string;
  table: string;
  column: string;
  columnType: string;
  viaSchema: string | null;
  viaTable: string | null;
  viaColumn: string | null;
  fromColumn: string;
  constraint: string;
  pathLabel: string;
  estRows: number;
  count: number | null;
  filterOp: FilterOp;
  filterValue: string | null;
  previews: RelationPreviewRow[];
}

export interface RelationExploreResponse {
  originSchema: string;
  originTable: string;
  originColumn: string | null;
  originValue: string | null;
  originSummary: string | null;
  nodes: RelationNode[];
}

export interface FkRef {
  constraint: string;
  schema: string;
  table: string;
  column: string;
}

export interface FkOption {
  value: string;
  label: string;
}

export interface ColumnInfo {
  name: string;
  type: string;
  baseType: string;
  notNull: boolean;
  default: string | null;
  position: number;
  identity: boolean;
  generated: boolean;
  comment: string | null;
  isPk: boolean;
  fk: FkRef | null;
}

export interface IndexInfo {
  name: string;
  definition: string;
  unique: boolean;
  primary: boolean;
  sizeBytes: number;
}

export interface ConstraintInfo {
  name: string;
  type: string;
  typeLabel: string;
  definition: string;
}

export interface TableDetail {
  table: TableInfo;
  columns: ColumnInfo[];
  indexes: IndexInfo[];
  constraints: ConstraintInfo[];
}

export interface ResultColumn {
  name: string;
  type: string;
}

export interface QueryResult {
  columns: ResultColumn[];
  rows: (string | null)[][];
  truncated: boolean;
  updateCount: number;
  statements: number;
  millis: number;
  notices: string[];
}

export interface ExplainedError {
  title: string;
  explanation: string;
  fix: string | null;
  code: string | null;
  position: number | null;
  facts: [string, string][];
  suggestion: string | null;
  original: string;
  connectionLost: boolean;
}

export type FilterOp =
  | "eq"
  | "ne"
  | "contains"
  | "starts_with"
  | "gt"
  | "ge"
  | "lt"
  | "le"
  | "in"
  | "is_null"
  | "not_null";

export interface RowFilter {
  column: string;
  type: string;
  op: FilterOp;
  value: string;
}

export interface RowSort {
  column: string;
  asc: boolean;
}

export interface HistoryItem {
  id: string;
  sql: string;
  database: string;
  millis: number;
  timestamp: number;
  ok: boolean;
  rows: number | null;
}

export interface SavedQuery {
  id: string;
  name: string;
  sql: string;
  createdAt: number;
}

export interface ConnectResponse {
  sessionId: string;
  serverVersion: string;
  currentDb: string;
  databases: string[];
  schemas: string[];
  tables: TableInfo[];
}

export interface OpenSession {
  sessionId: string;
  profile: ConnectionProfile;
  serverVersion: string;
  currentDb: string;
  databases: string[];
  schemas: string[];
  tables: TableInfo[];
}

export interface SavedSqlTab {
  id: string;
  title: string;
  sql: string;
  sessionId?: string | null;
}

export interface SavedSqlTabs {
  active: number;
  tabs: SavedSqlTab[];
}

export interface SavedTableTab {
  id: string;
  title: string;
  table: TableInfo;
  filters: RowFilter[];
  sort: RowSort | null;
  page: number;
  subtab: "data" | "structure";
  sessionId?: string | null;
}

export interface SavedTableTabs {
  active: number;
  tabs: SavedTableTab[];
}

export interface ConnectionsLayout {
  groupOrder: string[];
  collapsedGroups: string[];
}

export interface SavedOpenSessionItem {
  profileId: string;
  database: string;
  isActive?: boolean;
}

export interface SavedWorkspace {
  sessions: SavedOpenSessionItem[];
  activeSection?: string | null;
  activeTabIndex?: number | null;
}
