# Security Policy

## Reporting a Vulnerability

Please do **not** open a public issue for security vulnerabilities. Report them privately to the repository maintainers with reproduction steps and affected component details.

## Security Controls

- All secrets must be supplied via environment variables (`infra/.env`, excluded from Git).
- Service-to-service calls between Java and Python require `X-Internal-Api-Key`.
- Authentication uses short-lived JWT access tokens (`1h`), rotating refresh tokens (`7d`), `HttpOnly; SameSite=Lax` cookies, CSRF origin validation, and SHA-256 hashed email OTPs.
- Model binaries and datasets are verified via SHA-256 checksums before use.
