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
# A receipt file never changes once saved, so receipts are mirrored: each night only the new
# files are copied. A file that has gone from the site is kept this many days before it is cleared.
RECEIPTS_RETENTION_DAYS=45
# The containers to read from (overridable, for trying the script against other containers)
DB_CONTAINER="${DB_CONTAINER:-rsvp-prod-db-1}"
SERVER_CONTAINER="${SERVER_CONTAINER:-rsvp-prod-server-1}"
RECEIPTS_PATH="/data/receipts"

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
if docker exec "$DB_CONTAINER" pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB" | gzip > "$BACKUP_FILE"; then
    BACKUP_SIZE=$(du -h "$BACKUP_FILE" | cut -f1)
    echo "$(date '+%Y-%m-%d %H:%M:%S') - Backup completed: $BACKUP_FILE ($BACKUP_SIZE)"
else
    rm -f "$BACKUP_FILE"
    echo "$(date '+%Y-%m-%d %H:%M:%S') - ERROR: Backup failed!"
    exit 1
fi

# Back up uploaded receipt files into a standing mirror.
#   backups/receipts-mirror/   every receipt file now on the site
#   backups/receipts-removed/  files that have gone from the site, kept RECEIPTS_RETENTION_DAYS days
MIRROR="${BACKUP_DIR}/receipts-mirror"
REMOVED="${BACKUP_DIR}/receipts-removed"
INCOMING="${BACKUP_DIR}/.receipts-incoming"
mkdir -p "$MIRROR" "$REMOVED"
rm -rf "$INCOMING"
mkdir -p "$INCOMING"
LISTS=$(mktemp -d)
trap 'rm -rf "$LISTS" "$INCOMING"' EXIT

# What the site has, and what the mirror has. Nothing is changed if the site cannot be read.
if ! docker exec "$SERVER_CONTAINER" sh -c "cd $RECEIPTS_PATH && find . -type f" | sed 's|^\./||' | LC_ALL=C sort > "$LISTS/site"; then
    echo "$(date '+%Y-%m-%d %H:%M:%S') - ERROR: Receipts backup failed: could not list the receipt files!"
    exit 1
fi
(cd "$MIRROR" && find . -type f | sed 's|^\./||' | LC_ALL=C sort) > "$LISTS/mirror"
LC_ALL=C comm -23 "$LISTS/site" "$LISTS/mirror" > "$LISTS/new"
LC_ALL=C comm -13 "$LISTS/site" "$LISTS/mirror" > "$LISTS/gone"
SITE_COUNT=$(wc -l < "$LISTS/site" | tr -d ' ')
MIRROR_COUNT=$(wc -l < "$LISTS/mirror" | tr -d ' ')
NEW_COUNT=$(wc -l < "$LISTS/new" | tr -d ' ')
GONE_COUNT=$(wc -l < "$LISTS/gone" | tr -d ' ')

# Many files gone at once is what a lost or empty volume looks like, not people deleting
# receipts. Stop and leave the mirror exactly as it is: it may be the only copy left.
if [ "$GONE_COUNT" -gt 10 ] && [ $((GONE_COUNT * 4)) -gt "$MIRROR_COUNT" ]; then
    echo "$(date '+%Y-%m-%d %H:%M:%S') - ERROR: Receipts backup stopped: $GONE_COUNT of $MIRROR_COUNT mirrored files are no longer on the site."
    echo "$(date '+%Y-%m-%d %H:%M:%S') - The mirror in $MIRROR was left untouched. Check the receipts volume before running this again."
    exit 1
fi

# Copy only the new files. They arrive in a side folder and are moved in one by one, so a run
# that is cut short never leaves half a file in the mirror.
if [ "$NEW_COUNT" -gt 0 ]; then
    if ! docker exec -i "$SERVER_CONTAINER" tar -C "$RECEIPTS_PATH" -cf - -T - < "$LISTS/new" | tar -C "$INCOMING" -xf -; then
        echo "$(date '+%Y-%m-%d %H:%M:%S') - ERROR: Receipts backup failed: could not copy the new files!"
        exit 1
    fi
    while IFS= read -r f; do
        if [ ! -f "$INCOMING/$f" ]; then
            echo "$(date '+%Y-%m-%d %H:%M:%S') - ERROR: Receipts backup failed: $f did not arrive!"
            exit 1
        fi
        mkdir -p "$MIRROR/$(dirname "$f")"
        mv "$INCOMING/$f" "$MIRROR/$f"
    done < "$LISTS/new"
fi

# A file gone from the site leaves the mirror but is kept a while, in case it went by mistake.
if [ "$GONE_COUNT" -gt 0 ]; then
    while IFS= read -r f; do
        mkdir -p "$REMOVED/$(dirname "$f")"
        mv "$MIRROR/$f" "$REMOVED/$f"
        touch "$REMOVED/$f"
    done < "$LISTS/gone"
fi

MIRROR_SIZE=$(du -sh "$MIRROR" | cut -f1)
echo "$(date '+%Y-%m-%d %H:%M:%S') - Receipts backup completed: $SITE_COUNT files mirrored in $MIRROR ($MIRROR_SIZE); $NEW_COUNT new, $GONE_COUNT removed from the site"

# Remove backups older than retention period
echo "$(date '+%Y-%m-%d %H:%M:%S') - Cleaning up database backups older than $RETENTION_DAYS days and removed receipt files older than $RECEIPTS_RETENTION_DAYS days..."
find "$BACKUP_DIR" -name "rsvp_prod_*.sql.gz" -type f -mtime +$RETENTION_DAYS -delete
find "$REMOVED" -type f -mtime +$RECEIPTS_RETENTION_DAYS -delete
find "$REMOVED" -mindepth 1 -type d -empty -delete
# Full receipts archives from before the mirror, if any are left
find "$BACKUP_DIR" -name "rsvp_prod_receipts_*.tar.gz" -type f -mtime +$RECEIPTS_RETENTION_DAYS -delete

# List remaining backups
BACKUP_COUNT=$(find "$BACKUP_DIR" -name "rsvp_prod_*.sql.gz" -type f | wc -l)
echo "$(date '+%Y-%m-%d %H:%M:%S') - Total backups retained: $BACKUP_COUNT"

echo "$(date '+%Y-%m-%d %H:%M:%S') - Done."
