#!/usr/bin/env bash
# MC Panel — HTTPS pour le serveur de licences via CADDY (déjà installé sur le VPS,
# il gère les certificats Let's Encrypt tout seul).
# Usage :  sudo ./setup-https.sh [licence.dustysmp.tirgroupe.ch]
# Prérequis : enregistrement DNS A  licence.dustysmp.tirgroupe.ch -> 62.220.136.19
set -euo pipefail

DOMAIN="${1:-licence.dustysmp.tirgroupe.ch}"
CADDYFILE="${CADDYFILE:-/etc/caddy/Caddyfile}"

echo "==> Domaine : $DOMAIN"
IP="$(dig +short "$DOMAIN" | tail -1)"
echo "==> DNS : $DOMAIN -> ${IP:-RIEN}  (il faut 62.220.136.19, crée l'enregistrement A d'abord)"

# nettoyer un éventuel résidu de l'ancienne version (nginx)
sudo rm -f /etc/nginx/sites-enabled/mcpanel-licence /etc/nginx/sites-enabled/licence 2>/dev/null || true

# ajouter le bloc de site Caddy (reverse proxy vers le serveur python en local)
if ! grep -q "$DOMAIN" "$CADDYFILE" 2>/dev/null; then
  sudo tee -a "$CADDYFILE" > /dev/null <<EOF

$DOMAIN {
    reverse_proxy 127.0.0.1:8787
}
EOF
  echo "==> bloc ajouté à $CADDYFILE"
else
  echo "==> bloc déjà présent dans $CADDYFILE"
fi

# recharger Caddy (il émet le certificat Let's Encrypt à la première requête HTTPS)
sudo systemctl reload caddy 2>/dev/null || sudo caddy reload --config "$CADDYFILE" --adapter caddyfile

# le serveur de licences n'écoute plus que en local
pkill -f "license_server.py run" 2>/dev/null || true
sleep 1
cd "$(dirname "$0")"
nohup python3 license_server.py run --port 8787 --host 127.0.0.1 > lic.log 2>&1 &
sleep 1
sudo ufw delete allow 8787/tcp 2>/dev/null || true   # 8787 plus exposé de l'extérieur

echo "==> test local : $(curl -s http://127.0.0.1:8787/health)"
sleep 4
echo "==> test HTTPS : $(curl -s "https://$DOMAIN/health")"
echo "==> OK si les deux répondent {\"ok\": true}. Le certificat est émis automatiquement par Caddy."
