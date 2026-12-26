## Summary

Briefly describe the motivation and changes in this pull request.

## Scope

- [ ] Desktop (React / TypeScript / Tauri / Rust)
- [ ] Android (Kotlin / Jetpack Compose)
- [ ] Documentation / CI

## Verification

- [ ] Desktop frontend: `cd desktop && npm run typecheck && npm run build`
- [ ] Desktop backend: `cd desktop/src-tauri && cargo check`
- [ ] Android unit tests: `./gradlew test` (or `gradlew.bat test` on Windows)

## Safety Checklist

- [ ] No secrets, keystores, `keystore.properties`, `local.properties`, or personal data included
- [ ] No real database names, IPs, or private company references in code, tests, or screenshots
- [ ] SSL/TLS behavior remains explicit (`disable` / `require` / `verify-full`)
