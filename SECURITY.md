# Security Policy

## Reporting a Vulnerability

If you discover a security vulnerability in PgSlate, please avoid opening a public issue with exploit details. Report it privately through GitHub Security Advisories for the repository so maintainers can investigate and coordinate a fix before public disclosure.

## Security Practices

- Passwords are stored using the platform credential store (Windows Credential Manager on Windows; Android Keystore AES-GCM on Android).
- Exported connection bundles can be encrypted with `AES-256-GCM` using a key derived via `PBKDF2-HMAC-SHA256` (150,000 iterations).
- Android cloud/ADB backups are disabled (`android:allowBackup="false"`).
- TLS mode is explicitly configurable (`disable`, `require`, `verify-full`). Prefer `verify-full` for remote or production databases.
