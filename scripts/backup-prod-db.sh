#!/bin/bash
# Production Database Backup Script
# Run this script daily via cron to backup the prod database
#
# Cron example (daily at 2 AM):
#   0 2 * * * /path/to/rsvp-modern/scripts/backup-prod-db.sh >> /var/log/rsvp-backup.log 2>&1

set -e
# A failing command on the left of a pipe (docker exec / docker cp) must fail the step
set -o pipefail

# Configuration
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"
BACKUP_DIR="${PROJECT_DIR}/backups"
RETENTION_DAYS=30
# Each receipts archive is a full copy of every receipt ever uploaded, so it grows without end.
# 45 days of them are kept (the database dumps keep 30 days); check the disk once a year.
RECEIPTS_RETENTION_DAYS=45

# Load environment variables from .env file
if [ -f "${PROJECT_DIR}/.env" ]; then
    export $(grep -v '^#' "${PROJECT_DIR}/.env" | xargs)
fi

# Defaults
POSTGRES_DB="${POSTGRES_DB:-rsvp}"
POSTGRES_USER="${POSTGRES_USER:-rsvp}"

# Create backup directory if it doesn't exist
mkdir -p "$BACKUP_DIR"

# Generate backup filename with timestamp
TIMESTAMP=$(date +"%Y%m%d_%H%M%S")
BACKUP_FILE="${BACKUP_DIR}/rsvp_prod_${TIMESTAMP}.sql.gz"

echo "$(date '+%Y-%m-%d %H:%M:%S') - Starting backup..."

# Run pg_dump inside the prod database container and compress
if docker exec rsvp-prod-db-1 pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB" | gzip > "$BACKUP_FILE"; then
    BACKUP_SIZE=$(du -h "$BACKUP_FILE" | cut -f1)
    echo "$(date '+%Y-%m-%d %H:%M:%S') - Backup completed: $BACKUP_FILE ($BACKUP_SIZE)"
else
    rm -f "$BACKUP_FILE"
    echo "$(date '+%Y-%m-%d %H:%M:%S') - ERROR: Backup failed!"
    exit 1
fi

# Back up uploaded receipt files (docker cp streams a tar archive; no extra image is needed)
RECEIPTS_FILE="${BACKUP_DIR}/rsvp_prod_receipts_${TIMESTAMP}.tar.gz"
# Written to a temp name and renamed only on success, so a failed run leaves no archive behind
RECEIPTS_TMP="${RECEIPTS_FILE}.partial"
if docker cp rsvp-prod-server-1:/data/receipts - | gzip > "$RECEIPTS_TMP"; then
    mv "$RECEIPTS_TMP" "$RECEIPTS_FILE"
    RECEIPTS_SIZE=$(du -h "$RECEIPTS_FILE" | cut -f1)
    echo "$(date '+%Y-%m-%d %H:%M:%S') - Receipts backup completed: $RECEIPTS_FILE ($RECEIPTS_SIZE)"
else
    rm -f "$RECEIPTS_TMP"
    echo "$(date '+%Y-%m-%d %H:%M:%S') - ERROR: Receipts backup failed!"
    exit 1
fi

# Remove backups older than retention period
echo "$(date '+%Y-%m-%d %H:%M:%S') - Cleaning up database backups older than $RETENTION_DAYS days and receipts archives older than $RECEIPTS_RETENTION_DAYS days..."
find "$BACKUP_DIR" -name "rsvp_prod_*.sql.gz" -type f -mtime +$RETENTION_DAYS -delete
find "$BACKUP_DIR" -name "rsvp_prod_receipts_*.tar.gz" -type f -mtime +$RECEIPTS_RETENTION_DAYS -delete

# List remaining backups
BACKUP_COUNT=$(find "$BACKUP_DIR" -name "rsvp_prod_*.sql.gz" -type f | wc -l)
echo "$(date '+%Y-%m-%d %H:%M:%S') - Total backups retained: $BACKUP_COUNT"

echo "$(date '+%Y-%m-%d %H:%M:%S') - Done."
