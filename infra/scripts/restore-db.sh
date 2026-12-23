#!/usr/bin/env bash
set -euo pipefail

# Safe PostgreSQL restore script for custom-format (.dump) backups.
# Usage:
#   ./infra/scripts/restore-db.sh <path/to/backup.dump> [--yes]
# Optional environment variables:
#   POSTGRES_HOST    (default: localhost)
#   POSTGRES_PORT    (default: 5432)
#   POSTGRES_DB      (default: agentforge)
#   POSTGRES_USER    (default: agentforge)
#   PGPASSWORD / POSTGRES_PASSWORD
#   DOCKER_CONTAINER (optional: if set, runs pg_restore inside container via docker exec)

if [[ $# -lt 1 ]]; then
    echo "Usage: $0 <path/to/backup.dump> [--yes]" >&2
    exit 1
fi

BACKUP_FILE="$1"
AUTO_CONFIRM="false"
if [[ "${2:-}" == "--yes" ]]; then
    AUTO_CONFIRM="true"
fi

if [[ ! -f "${BACKUP_FILE}" ]]; then
    echo "ERROR: Backup file not found: ${BACKUP_FILE}" >&2
    exit 1
fi

POSTGRES_HOST="${POSTGRES_HOST:-localhost}"
POSTGRES_PORT="${POSTGRES_PORT:-5432}"
POSTGRES_DB="${POSTGRES_DB:-agentforge}"
POSTGRES_USER="${POSTGRES_USER:-agentforge}"
POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-${PGPASSWORD:-}}"
DOCKER_CONTAINER="${DOCKER_CONTAINER:-}"
CHECKSUM_FILE="${BACKUP_FILE}.sha256"

verify_checksum() {
    if [[ ! -f "${CHECKSUM_FILE}" ]]; then
        echo "[restore] WARNING: Checksum file not found (${CHECKSUM_FILE}); skipping integrity check."
        return 0
    fi

    echo "[restore] Verifying SHA-256 checksum from ${CHECKSUM_FILE}..."
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum -c "${CHECKSUM_FILE}"
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 -c "${CHECKSUM_FILE}"
    else
        echo "ERROR: Neither sha256sum nor shasum is installed." >&2
        exit 1
    fi
}

verify_checksum

if [[ "${AUTO_CONFIRM}" != "true" ]]; then
    echo ""
    echo "WARNING: This will restore '${BACKUP_FILE}' into database '${POSTGRES_DB}' on '${DOCKER_CONTAINER:-${POSTGRES_HOST}:${POSTGRES_PORT}}'."
    echo "Existing tables/objects in '${POSTGRES_DB}' may be dropped and replaced."
    read -r -p "Type the database name ('${POSTGRES_DB}') to confirm: " CONFIRM
    if [[ "${CONFIRM}" != "${POSTGRES_DB}" ]]; then
        echo "[restore] Confirmation did not match. Aborting restore."
        exit 1
    fi
fi

echo "[restore] Restoring database '${POSTGRES_DB}'..."

if [[ -n "${DOCKER_CONTAINER}" ]]; then
    docker exec -i -e PGPASSWORD="${POSTGRES_PASSWORD}" "${DOCKER_CONTAINER}" \
        pg_restore -U "${POSTGRES_USER}" -d "${POSTGRES_DB}" \
        --clean --if-exists --no-owner --no-acl --single-transaction \
        < "${BACKUP_FILE}"
else
    PGPASSWORD="${POSTGRES_PASSWORD}" pg_restore \
        -h "${POSTGRES_HOST}" \
        -p "${POSTGRES_PORT}" \
        -U "${POSTGRES_USER}" \
        -d "${POSTGRES_DB}" \
        --clean --if-exists --no-owner --no-acl --single-transaction \
        "${BACKUP_FILE}"
fi

echo "[restore] Restore completed successfully."
echo "[restore] Verify application health: curl -f http://localhost:8080/actuator/health"
