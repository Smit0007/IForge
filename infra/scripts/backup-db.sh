#!/usr/bin/env bash
set -euo pipefail

# PostgreSQL custom-format backup with SHA-256 checksum and retention pruning.
# Usage:
#   ./infra/scripts/backup-db.sh
# Optional environment variables:
#   BACKUP_DIR      (default: ./backups)
#   RETENTION_DAYS  (default: 14)
#   POSTGRES_HOST   (default: localhost)
#   POSTGRES_PORT   (default: 5432)
#   POSTGRES_DB     (default: agentforge)
#   POSTGRES_USER   (default: agentforge)
#   PGPASSWORD / POSTGRES_PASSWORD
#   DOCKER_CONTAINER (optional: if set, runs pg_dump inside container via docker exec)

BACKUP_DIR="${BACKUP_DIR:-./backups}"
RETENTION_DAYS="${RETENTION_DAYS:-14}"
POSTGRES_HOST="${POSTGRES_HOST:-localhost}"
POSTGRES_PORT="${POSTGRES_PORT:-5432}"
POSTGRES_DB="${POSTGRES_DB:-agentforge}"
POSTGRES_USER="${POSTGRES_USER:-agentforge}"
POSTGRES_PASSWORD="${POSTGRES_PASSWORD:-${PGPASSWORD:-}}"
DOCKER_CONTAINER="${DOCKER_CONTAINER:-}"

TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
BACKUP_FILE="${BACKUP_DIR}/agentforge_${POSTGRES_DB}_${TIMESTAMP}.dump"
TMP_FILE="${BACKUP_FILE}.tmp"
CHECKSUM_FILE="${BACKUP_FILE}.sha256"

mkdir -p "${BACKUP_DIR}"

sha256_cmd() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$@"
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$@"
    else
        echo "ERROR: Neither sha256sum nor shasum is installed." >&2
        exit 1
    fi
}

cleanup() {
    rm -f "${TMP_FILE}"
}
trap cleanup EXIT

echo "[backup] Starting backup of database '${POSTGRES_DB}'..."

if [[ -n "${DOCKER_CONTAINER}" ]]; then
    docker exec -e PGPASSWORD="${POSTGRES_PASSWORD}" "${DOCKER_CONTAINER}" \
        pg_dump -U "${POSTGRES_USER}" -d "${POSTGRES_DB}" -Fc --no-owner --no-acl \
        > "${TMP_FILE}"
else
    PGPASSWORD="${POSTGRES_PASSWORD}" pg_dump \
        -h "${POSTGRES_HOST}" \
        -p "${POSTGRES_PORT}" \
        -U "${POSTGRES_USER}" \
        -d "${POSTGRES_DB}" \
        -Fc --no-owner --no-acl \
        -f "${TMP_FILE}"
fi

if [[ ! -s "${TMP_FILE}" ]]; then
    echo "ERROR: Backup file is empty; aborting." >&2
    exit 1
fi

mv "${TMP_FILE}" "${BACKUP_FILE}"
sha256_cmd "${BACKUP_FILE}" > "${CHECKSUM_FILE}"

echo "[backup] Created:  ${BACKUP_FILE}"
echo "[backup] Checksum: ${CHECKSUM_FILE}"

if [[ "${RETENTION_DAYS}" =~ ^[0-9]+$ ]] && [[ "${RETENTION_DAYS}" -gt 0 ]]; then
    echo "[backup] Pruning backups older than ${RETENTION_DAYS} days in ${BACKUP_DIR}..."
    find "${BACKUP_DIR}" -type f \( -name "agentforge_*.dump" -o -name "agentforge_*.dump.sha256" \) \
        -mtime "+${RETENTION_DAYS}" -print -delete
else
    echo "[backup] Skipping retention pruning (RETENTION_DAYS=${RETENTION_DAYS})."
fi

echo "[backup] Done."
