# PgSlate

PgSlate (`pgslate.com`) is a fast, clean, open-source PostgreSQL client for **Desktop** (Tauri + Rust + React) and **Android** (Kotlin + Jetpack Compose + Material 3).

![PgSlate Connections Manager (dark theme)](docs/screenshots/connections-dark.png)

## Screenshots

| Table Explorer & Row Inspector (Dark) | SQL Editor & Results (Dark) |
| :---: | :---: |
| ![PgSlate Table Explorer and Row Inspector](docs/screenshots/table-explorer-dark.png) | ![PgSlate SQL Editor and query results](docs/screenshots/sql-editor-dark.png) |

### Light Theme

![PgSlate Table Explorer (light theme)](docs/screenshots/table-explorer-light.png)

## Download

Prebuilt installers and APKs are published on the [Releases page](https://github.com/somedev277/pgslate/releases/latest):

- **Windows (x64)**: Download `PgSlate_*_x64-setup.exe` (recommended) or `PgSlate_*_x64_en-US.msi`.
- **Android**: Download `PgSlate-*-android.apk` (Android 8.0 / API 26+).

Latest development builds are also available as artifacts in the [Actions](https://github.com/somedev277/pgslate/actions) tab.

## Features

- **Connection Manager**: Organize servers in groups with encrypted import/export (`AES-256-GCM` + `PBKDF2-HMAC-SHA256`) using `.pgslate` and `.json` files (plus `postgres://` URLs).
- **Schema Explorer**: Browse connections, open databases, and collapsed-by-default schemas with smooth layout transitions.
- **Persistent Desktop Workspace**: Remembers open connections, databases, and tabs across restarts, with contextual refresh (`F5` / `Ctrl+R`).
- **Fast Data Grid**: Server-side sorting (`ORDER BY` respecting PostgreSQL column types), structured filtering, and pagination.
- **Safe Inline & Batch Editing**: Queue multiple cell edits on Desktop (`Tab` or click away) and apply them in a single transaction; stable edit and filter sheets on Android.
- **Foreign Key Relation Explorer**: Multi-hop navigation across incoming and outgoing foreign keys, plus smart dropdown previews for frequent values.
- **SQL Editor**: Query history, schema-aware autocomplete, and plain-language explanations for common PostgreSQL errors.
- **Themes & Bilingual UI**: Dark, light, and system themes using a slate/emerald palette and monospace data typography, with bilingual interface support.

## Security & TLS

- **Credentials**: Stored via the OS credential manager on Windows (`com.pgslate.desktop`) and the Android Keystore (`AES/GCM/NoPadding`) on Android. Android backups are disabled (`allowBackup="false"`).
- **Explicit SSL/TLS Modes**:
  - `disable`: Unencrypted TCP (intended for trusted local networks only).
  - `require`: Encrypted TLS without server certificate verification. Both clients display an explicit warning when this mode is selected.
  - `verify-full`: Full TLS certificate and hostname verification (using a PEM CA root certificate on Desktop, and the system trust store on Android).

## Project Structure

- `app/` — Android application (`com.pgslate.android`)
- `desktop/` — Desktop application (`com.pgslate.desktop`, Tauri + React + TypeScript + Rust)
- `tools/` — Helper scripts (Lucide icon converter)

## Development

### Desktop

```bash
cd desktop
npm install
npm run typecheck
npm run build
npx tauri dev
```

To check the Rust backend:

```bash
cd desktop/src-tauri
cargo check
```

### Android

```bash
./gradlew test
./gradlew assembleDebug
```

#### Release Signing (Android)

Release builds read signing credentials from environment variables or a gitignored `keystore.properties` file in the repository root:

```properties
storeFile=/path/to/pgslate-release.jks
storePassword=your-store-password
keyAlias=pgslate
keyPassword=your-key-password
```

Supported environment variables: `PGSLATE_KEYSTORE_PATH`, `PGSLATE_KEYSTORE_PASSWORD`, `PGSLATE_KEY_ALIAS`, `PGSLATE_KEY_PASSWORD`.

Never commit `.jks`, `.keystore`, or `keystore.properties` files.

## License

MIT License. See [LICENSE](LICENSE).
