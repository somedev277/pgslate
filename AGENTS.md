# AGENTS.md

Guidelines for contributors and coding agents working on **PgSlate**.

## Architecture

- `desktop/` — Desktop client built with **Tauri v2 + Rust + React 19 + TypeScript + Vite** (`com.pgslate.desktop`).
  - `desktop/src/` — React UI, design tokens (`styles/tokens.css`), CSS classes (`--pgs-*` / `.pgs-*`), and preview/demo mode (`api.ts`).
  - `desktop/src-tauri/` — Rust backend using `tokio-postgres`, `tokio-postgres-rustls`, and OS credential storage (`keyring` on Windows).
- `app/` — Android client built with **Kotlin + Jetpack Compose + Material 3** (`com.pgslate.android`).
  - Uses the official PostgreSQL JDBC driver patched without `java.lang.management` (see `app/libs/README.md`).
  - Passwords are encrypted using the Android Keystore (`AES/GCM/NoPadding`). Backups are disabled (`allowBackup="false"`).
- `tools/` — Developer utilities (Lucide SVG to Android vector drawable converter).

## Commands

### Desktop

```bash
cd desktop
npm ci
npm run typecheck
npm run build
```

Rust backend check:

```bash
cd desktop/src-tauri
cargo check
```

### Android

```bash
./gradlew test          # Linux / macOS / Git Bash
.\gradlew.bat test      # Windows
./gradlew assembleDebug
```

When profiling Compose animation smoothness on a real Android device, use the R8-optimized `personal` build variant instead of `debug`:

```bash
./gradlew assemblePersonal
```

## UI & Design Conventions

- Keep all custom CSS variables and classes prefixed with `--pgs-` and `.pgs-`.
- Never use undefined CSS tokens; add new tokens to `desktop/src/styles/tokens.css` for both dark and light themes.
- Do not use plain colored dots as status indicators in lists, headers, or toasts — use clear text, tinted chips, or semantic Lucide icons.
- Render floating dropdowns and popovers via React portals (`createPortal(..., document.body)`) using solid `var(--pgs-card-solid)` backgrounds so they never clip or render transparently.
- Always keep `PgSlateMark` (`desktop/src/components/PgSlateMark.tsx`) synchronized with `desktop/public/brand/pgslate_icon.svg` and the Android vector drawables.

## Security & Privacy Rules

- Never commit keystores (`*.jks`, `*.keystore`), `keystore.properties`, `local.properties`, `.env*`, or personal credentials.
- Never include real database names, IP addresses, personal emails, or machine-specific file paths in code, tests, docs, or screenshots.
- Keep TLS modes explicit (`disable`, `require`, `verify-full`). Do not silently disable certificate verification. Display a clear warning when `require` (unverified TLS) is selected.
- Connection export bundles use format `"pgslate-connections"` (`.pgslate` / `.json`) encrypted with `AES-256-GCM` + `PBKDF2-HMAC-SHA256` (150,000 iterations) when a passphrase is provided.

## Language & Code Quality

- Write code, identifiers, comments, technical documentation, and commit messages in **English**.
- Keep source files clean and free of personal notes or temporary TODOs.
