#!/usr/bin/env bash
#
# One-time setup on the PRODUCTION server: make the Let's Encrypt certificate for the
# RSVP app renew by itself.
#
# Run once, from the production checkout:
#     cd ~/workspace/rsvp-modern
#     sudo bash scripts/install-cert-renewal.sh
#
# What it sets up
#   Certbot already checks twice a day whether the certificate is due (about 30 days
#   before it expires). This script adds three small "hooks" that certbot runs only
#   when a renewal actually happens:
#     1. stop the web container   (certbot needs port 80 for a moment)
#     2. copy the new certificate into ./ssl, where nginx reads it
#     3. start the web container  (always runs, even if the renewal failed)
#   The site is offline for well under a minute, roughly once every 60 days.
#
# Safe to run again: it only rewrites the three hook files.

set -euo pipefail

DOMAIN="${DOMAIN:-fmb.dcjamaat.com}"
APP_DIR="$(cd "${1:-$(pwd)}" && pwd)"
LIVE_DIR="/etc/letsencrypt/live/${DOMAIN}"
HOOKS_DIR="/etc/letsencrypt/renewal-hooks"

fail() { echo "ERROR: $*" >&2; exit 1; }

[ "$(id -u)" -eq 0 ] || fail "run this with sudo."
command -v certbot >/dev/null || fail "certbot is not installed."
docker compose version >/dev/null 2>&1 || fail "'docker compose' is not available to root."
[ -f "${APP_DIR}/docker-compose.yml" ] || fail "${APP_DIR} is not the app folder (no docker-compose.yml). Run from ~/workspace/rsvp-modern."
[ -f "${APP_DIR}/.env" ] || fail "${APP_DIR}/.env not found."
[ -f "${APP_DIR}/ssl/fullchain.crt" ] && [ -f "${APP_DIR}/ssl/privkey.key" ] \
  || fail "${APP_DIR}/ssl/fullchain.crt and privkey.key must already exist."
[ -f "${LIVE_DIR}/fullchain.pem" ] || fail "no certificate for ${DOMAIN} under /etc/letsencrypt. Issue it first with certbot."

mkdir -p "${HOOKS_DIR}/pre" "${HOOKS_DIR}/deploy" "${HOOKS_DIR}/post"

# 1. Before a renewal: free port 80.
cat > "${HOOKS_DIR}/pre/rsvp-stop-web.sh" <<EOF
#!/usr/bin/env bash
# Installed by scripts/install-cert-renewal.sh
cd "${APP_DIR}" && docker compose --env-file .env stop web
EOF

# 2. After a successful renewal: put the new files where nginx reads them.
#    Plain cp over the existing files keeps their owner and permissions.
cat > "${HOOKS_DIR}/deploy/rsvp-install-cert.sh" <<EOF
#!/usr/bin/env bash
# Installed by scripts/install-cert-renewal.sh
set -euo pipefail
[ "\${RENEWED_LINEAGE:-}" = "${LIVE_DIR}" ] || exit 0
cp "${LIVE_DIR}/fullchain.pem" "${APP_DIR}/ssl/fullchain.crt"
cp "${LIVE_DIR}/privkey.pem"   "${APP_DIR}/ssl/privkey.key"
echo "\$(date -Is) installed renewed certificate for ${DOMAIN}" >> /var/log/rsvp-cert-renewal.log
EOF

# 3. After every renewal attempt, successful or not: bring the site back.
cat > "${HOOKS_DIR}/post/rsvp-start-web.sh" <<EOF
#!/usr/bin/env bash
# Installed by scripts/install-cert-renewal.sh
cd "${APP_DIR}" && docker compose --env-file .env start web
EOF

chmod 755 "${HOOKS_DIR}/pre/rsvp-stop-web.sh" \
          "${HOOKS_DIR}/deploy/rsvp-install-cert.sh" \
          "${HOOKS_DIR}/post/rsvp-start-web.sh"

echo "Hooks installed in ${HOOKS_DIR} for ${DOMAIN} (app folder: ${APP_DIR})."
echo
echo "Current certificate:"
openssl x509 -in "${LIVE_DIR}/fullchain.pem" -noout -enddate | sed 's/^/  /'
echo
echo "Automatic check (certbot's own timer):"
if systemctl list-timers --all 2>/dev/null | grep -q certbot; then
  systemctl list-timers --all | grep certbot | sed 's/^/  /'
else
  echo "  WARNING: no certbot timer found. Add this line with 'sudo crontab -e':"
  echo "    17 3 * * * certbot renew --quiet"
fi
echo
echo "Next: test it with   sudo certbot renew --dry-run"
echo "(the site goes offline for a few seconds during the test)"
