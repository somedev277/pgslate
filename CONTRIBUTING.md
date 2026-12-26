# Contributing to PgSlate

Thank you for your interest in contributing to PgSlate!

## Development Guidelines

1. Write code, identifiers, commit messages, and technical documentation in **English**.
2. Keep the workspace free of personal data, real database credentials, hardcoded paths, or private company references.
3. Never commit keystores (`*.jks`, `*.keystore`), `keystore.properties`, `local.properties`, or `.env*` files.
4. Keep SSL/TLS behavior explicit and never silently disable certificate verification.

## Verification Checklist

Before opening a pull request, run:

- **Desktop frontend**: `cd desktop && npm run typecheck && npm run build`
- **Desktop backend**: `cd desktop/src-tauri && cargo check`
- **Android**: `./gradlew test`

## Pull Requests

1. Fork the repository and create a feature branch from `main`.
2. Keep changes focused and well-scoped.
3. Include tests when modifying query builders, transfer formats, or SQL assistance logic.
4. Submit a pull request describing the motivation and testing performed.
