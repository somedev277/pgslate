import type { ConnectionProfile } from "../types";
import { parsePostgresUrl } from "./sql";
import { trNow } from "../i18n";

export const TRANSFER_FORMAT = "pgslate-connections";
export const TRANSFER_VERSION = 1;
const PBKDF2_ITERATIONS = 150_000;

export interface PortableConnection {
  id?: string;
  name?: string;
  host: string;
  port?: number;
  database?: string;
  user?: string;
  password?: string;
  ssl?: boolean;
  sslMode?: "disable" | "require" | "verify-full";
  sslRootCert?: string;
  lastUsed?: number;
  group?: string;
}

export interface PlainConnectionsBundle {
  format: typeof TRANSFER_FORMAT;
  version: number;
  exportedAt: number;
  source: string;
  includesPasswords: boolean;
  encrypted: false;
  connections: PortableConnection[];
}

export interface EncryptedConnectionsBundle {
  format: typeof TRANSFER_FORMAT;
  version: number;
  exportedAt: number;
  source: string;
  includesPasswords: boolean;
  encrypted: true;
  kdf: "PBKDF2-HMAC-SHA256";
  iterations: number;
  cipher: "AES-256-GCM";
  salt: string;
  iv: string;
  data: string;
}

export type ImportParseResult =
  | { kind: "empty" }
  | { kind: "encrypted"; bundle: EncryptedConnectionsBundle }
  | { kind: "ready"; connections: ConnectionProfile[]; includesPasswords: boolean; source?: string }
  | { kind: "error"; message: string };

function bytesToBase64(bytes: Uint8Array): string {
  let bin = "";
  for (let i = 0; i < bytes.length; i++) {
    bin += String.fromCharCode(bytes[i]);
  }
  return btoa(bin);
}

function base64ToBytes(b64: string): Uint8Array<ArrayBuffer> {
  const bin = atob(b64.trim());
  const buf = new ArrayBuffer(bin.length);
  const out = new Uint8Array(buf);
  for (let i = 0; i < bin.length; i++) {
    out[i] = bin.charCodeAt(i);
  }
  return out;
}

async function deriveAesKey(passphrase: string, salt: Uint8Array<ArrayBuffer>, iterations: number): Promise<CryptoKey> {
  const enc = new TextEncoder();
  const baseKey = await crypto.subtle.importKey(
    "raw",
    enc.encode(passphrase),
    "PBKDF2",
    false,
    ["deriveKey"],
  );
  return crypto.subtle.deriveKey(
    { name: "PBKDF2", salt, iterations, hash: "SHA-256" },
    baseKey,
    { name: "AES-GCM", length: 256 },
    false,
    ["encrypt", "decrypt"],
  );
}

function normalizePortable(item: unknown): ConnectionProfile | null {
  if (!item || typeof item !== "object") return null;
  const raw = item as Record<string, unknown>;
  const host = typeof raw.host === "string" ? raw.host.trim() : "";
  if (!host) return null;

  const portNum = Number(raw.port);
  const port = Number.isInteger(portNum) && portNum >= 1 && portNum <= 65535 ? portNum : 5432;
  const idRaw = typeof raw.id === "string" ? raw.id.trim() : "";

  const rawMode = typeof raw.sslMode === "string" ? raw.sslMode.trim().toLowerCase() : "";
  const sslMode: "disable" | "require" | "verify-full" =
    rawMode === "verify-full" || rawMode === "verify_full"
      ? "verify-full"
      : rawMode === "require"
        ? "require"
        : rawMode === "disable"
          ? "disable"
          : Boolean(raw.ssl)
            ? "require"
            : "disable";

  return {
    id: idRaw || crypto.randomUUID(),
    name: typeof raw.name === "string" ? raw.name.trim() : "",
    host,
    port,
    database: typeof raw.database === "string" ? raw.database.trim() : "",
    user: typeof raw.user === "string" && raw.user.trim() ? raw.user.trim() : "postgres",
    password: typeof raw.password === "string" ? raw.password : "",
    ssl: sslMode !== "disable",
    sslMode,
    sslRootCert: typeof raw.sslRootCert === "string" ? raw.sslRootCert.trim() : "",
    lastUsed: typeof raw.lastUsed === "number" && Number.isFinite(raw.lastUsed) ? raw.lastUsed : Date.now(),
    group: typeof raw.group === "string" ? raw.group.trim() : "",
  };
}

function toPortableList(connections: ConnectionProfile[], includePasswords: boolean): PortableConnection[] {
  return connections.map((c) => ({
    id: c.id,
    name: c.name,
    host: c.host,
    port: c.port,
    database: c.database,
    user: c.user,
    password: includePasswords ? c.password : "",
    ssl: c.sslMode ? c.sslMode !== "disable" : c.ssl,
    sslMode: c.sslMode ?? (c.ssl ? "require" : "disable"),
    sslRootCert: c.sslRootCert ?? "",
    lastUsed: c.lastUsed,
    group: c.group,
  }));
}

export async function buildConnectionsExport(
  connections: ConnectionProfile[],
  options: { includePasswords: boolean; passphrase?: string },
): Promise<string> {
  const portable = toPortableList(connections, options.includePasswords);
  const passphrase = options.passphrase?.trim() ?? "";

  if (!passphrase) {
    const bundle: PlainConnectionsBundle = {
      format: TRANSFER_FORMAT,
      version: TRANSFER_VERSION,
      exportedAt: Date.now(),
      source: "windows",
      includesPasswords: options.includePasswords,
      encrypted: false,
      connections: portable,
    };
    return JSON.stringify(bundle, null, 2);
  }

  const salt = new Uint8Array(new ArrayBuffer(16));
  const iv = new Uint8Array(new ArrayBuffer(12));
  crypto.getRandomValues(salt);
  crypto.getRandomValues(iv);

  const key = await deriveAesKey(passphrase, salt, PBKDF2_ITERATIONS);
  const plainBytes = new TextEncoder().encode(JSON.stringify(portable));
  const cipherBuf = await crypto.subtle.encrypt({ name: "AES-GCM", iv }, key, plainBytes);

  const bundle: EncryptedConnectionsBundle = {
    format: TRANSFER_FORMAT,
    version: TRANSFER_VERSION,
    exportedAt: Date.now(),
    source: "windows",
    includesPasswords: options.includePasswords,
    encrypted: true,
    kdf: "PBKDF2-HMAC-SHA256",
    iterations: PBKDF2_ITERATIONS,
    cipher: "AES-256-GCM",
    salt: bytesToBase64(salt),
    iv: bytesToBase64(iv),
    data: bytesToBase64(new Uint8Array(cipherBuf)),
  };
  return JSON.stringify(bundle, null, 2);
}

export function inspectImportText(rawText: string): ImportParseResult {
  const trimmed = rawText.trim();
  if (!trimmed) return { kind: "empty" };

  if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
    let parsed: unknown;
    try {
      parsed = JSON.parse(trimmed);
    } catch {
      return { kind: "error", message: trNow("El texto no es un JSON válido.", "Text is not valid JSON.") };
    }

    if (Array.isArray(parsed)) {
      const list = parsed.map(normalizePortable).filter((x): x is ConnectionProfile => x !== null);
      if (list.length === 0) {
        return { kind: "error", message: trNow("No se encontraron conexiones válidas en la lista JSON.", "No valid connections found in the JSON list.") };
      }
      return {
        kind: "ready",
        connections: list,
        includesPasswords: list.some((c) => c.password.length > 0),
      };
    }

    if (parsed && typeof parsed === "object") {
      const obj = parsed as Record<string, unknown>;
      if (obj.encrypted === true && typeof obj.salt === "string" && typeof obj.iv === "string" && typeof obj.data === "string") {
        const bundle: EncryptedConnectionsBundle = {
          format: TRANSFER_FORMAT,
          version: Number(obj.version) || 1,
          exportedAt: Number(obj.exportedAt) || Date.now(),
          source: typeof obj.source === "string" ? obj.source : "desconocido",
          includesPasswords: obj.includesPasswords !== false,
          encrypted: true,
          kdf: "PBKDF2-HMAC-SHA256",
          iterations: Number(obj.iterations) || PBKDF2_ITERATIONS,
          cipher: "AES-256-GCM",
          salt: obj.salt,
          iv: obj.iv,
          data: obj.data,
        };
        return { kind: "encrypted", bundle };
      }

      if (Array.isArray(obj.connections)) {
        const list = obj.connections.map(normalizePortable).filter((x): x is ConnectionProfile => x !== null);
        if (list.length === 0) {
          return { kind: "error", message: trNow("El archivo no contiene conexiones válidas.", "The file does not contain valid connections.") };
        }
        return {
          kind: "ready",
          connections: list,
          includesPasswords: obj.includesPasswords === true || list.some((c) => c.password.length > 0),
          source: typeof obj.source === "string" ? obj.source : undefined,
        };
      }

      const single = normalizePortable(obj);
      if (single) {
        return {
          kind: "ready",
          connections: [single],
          includesPasswords: single.password.length > 0,
        };
      }
    }

    return { kind: "error", message: trNow("El JSON no tiene el formato de conexiones de PgSlate.", "JSON does not match the PgSlate connections format.") };
  }

  // Fallback: líneas con URLs postgres:// o postgresql://
  const lines = trimmed
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => l.length > 0 && !l.startsWith("#"));
  const urls: ConnectionProfile[] = [];
  for (const line of lines) {
    const u = parsePostgresUrl(line);
    if (u && u.host) {
      urls.push({
        id: crypto.randomUUID(),
        name: u.database ? `${u.database} en ${u.host}` : u.host,
        host: u.host,
        port: u.port ?? 5432,
        database: u.database ?? "",
        user: u.user ?? "postgres",
        password: u.password ?? "",
        ssl: Boolean(u.ssl),
        lastUsed: Date.now(),
        group: "",
      });
    }
  }
  if (urls.length > 0) {
    return {
      kind: "ready",
      connections: urls,
      includesPasswords: urls.some((c) => c.password.length > 0),
    };
  }

  return { kind: "error", message: trNow("Pega un archivo exportado desde PgSlate o enlaces postgres://.", "Paste a file exported from PgSlate or postgres:// URLs.") };
}

export async function decryptConnectionsBundle(
  bundle: EncryptedConnectionsBundle,
  passphrase: string,
): Promise<ConnectionProfile[]> {
  if (!passphrase) {
    throw new Error(trNow("Escribe la clave para descifrar el archivo.", "Enter the passphrase to decrypt this file."));
  }
  try {
    const salt = base64ToBytes(bundle.salt);
    const iv = base64ToBytes(bundle.iv);
    const ciphertext = base64ToBytes(bundle.data);
    const key = await deriveAesKey(passphrase, salt, bundle.iterations || PBKDF2_ITERATIONS);
    const plainBuf = await crypto.subtle.decrypt({ name: "AES-GCM", iv }, key, ciphertext);
    const text = new TextDecoder().decode(plainBuf);
    const parsed = JSON.parse(text);
    if (!Array.isArray(parsed)) {
      throw new Error(trNow("El contenido descifrado no es válido.", "Decrypted content is invalid."));
    }
    const list = parsed.map(normalizePortable).filter((x): x is ConnectionProfile => x !== null);
    if (list.length === 0) {
      throw new Error(trNow("El archivo cifrado no contiene conexiones válidas.", "The encrypted file contains no valid connections."));
    }
    return list;
  } catch (err) {
    if (err instanceof Error && (err.message.includes("conexiones") || err.message.includes("connections"))) throw err;
    throw new Error(trNow("Clave incorrecta o archivo dañado.", "Incorrect passphrase or corrupted file."));
  }
}

export function connectionKey(c: Pick<ConnectionProfile, "host" | "port" | "database" | "user">): string {
  return `${c.host.trim().toLowerCase()}|${c.port}|${c.database.trim()}|${c.user.trim()}`;
}

export function findExistingMatch(
  existing: ConnectionProfile[],
  candidate: ConnectionProfile,
): ConnectionProfile | undefined {
  const byId = existing.find((e) => e.id === candidate.id);
  if (byId) return byId;
  const key = connectionKey(candidate);
  return existing.find((e) => connectionKey(e) === key);
}

export function prepareImportedConnections(
  existing: ConnectionProfile[],
  incoming: ConnectionProfile[],
  overwriteExisting: boolean,
): { toSave: ConnectionProfile[]; added: number; updated: number; skipped: number } {
  const toSave: ConnectionProfile[] = [];
  const usedIds = new Set(existing.map((e) => e.id));
  let added = 0;
  let updated = 0;
  let skipped = 0;

  for (const item of incoming) {
    const match = findExistingMatch(existing, item);
    if (match) {
      if (!overwriteExisting) {
        skipped++;
        continue;
      }
      toSave.push({
        ...item,
        id: match.id,
        password: item.password || match.password,
        lastUsed: Math.max(match.lastUsed, item.lastUsed || Date.now()),
      });
      updated++;
    } else {
      const id = !item.id || usedIds.has(item.id) ? crypto.randomUUID() : item.id;
      usedIds.add(id);
      toSave.push({ ...item, id, lastUsed: item.lastUsed || Date.now() });
      added++;
    }
  }

  return { toSave, added, updated, skipped };
}
