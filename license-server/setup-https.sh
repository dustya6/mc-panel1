#!/usr/bin/env bash
# MC Panel — HTTPS pour le serveur de licences (nginx + Let's Encrypt, gratuit).
# Utilise un SOUS-DOMAINE dédié (ex: licence.dustysmp.tirgroupe.ch) pour ne pas
# toucher au site existant sur le domaine racine.
# Usage :  sudo ./setup-https.sh licence.dustysmp.tirgroupe.ch
# Prérequis : un enregistrement DNS A pour ce sous-domaine -> IP du VPS (62.220.136.19).
set -euo pipefail

DOMAIN="${1:-}"
if [ -z "$DOMAIN" ]; then
  echo "Usage: sudo ./setup-https.sh <sous-domaine>   ex: sudo ./setup-https.sh licence.dustysmp.tirgroupe.ch"
  exit 1
fi

echo "==> Domaine : $DOMAIN"
echo "==> IP résolue : $(dig +short $DOMAIN | tr '\n' ' ')  (doit contenir 62.220.136.19)"

sudo apt-get update -y
sudo apt-get install -y nginx certbot python3-certbot-nginx

# 1) bloc port 80 uniquement (pour le challenge ACME) — on ne touche à aucun autre site
cat > "/etc/nginx/sites-available/mcpanel-licence" <<EOF
server {
    listen 80;
    server_name $DOMAIN;
    location /.well-known/acme-challenge/ { root /var/www/html; }
    location / { return 301 https://\$host\$request_uri; }
}
EOF
sudo ln -sf /etc/nginx/sites-available/mcpanel-licence /etc/nginx/sites-enabled/mcpanel-licence
sudo nginx -t && sudo systemctl reload nginx

# 2) certificat Let's Encrypt (sans toucher à la config nginx)
sudo certbot certonly --webroot -w /var/www/html -d "$DOMAIN" --non-interactive --agree-tos -m "admin@$DOMAIN" --keep-until-expiring

# 3) bloc 443 avec proxy vers le serveur python (local 127.0.0.1:8787)
cat > "/etc/nginx/sites-available/mcpanel-licence" <<EOF
server {
    listen 80;
    server_name $DOMAIN;
    location /.well-known/acme-challenge/ { root /var/www/html; }
    location / { return 301 https://\$host\$request_uri; }
}
server {
    listen 443 ssl;
    server_name $DOMAIN;
    ssl_certificate     /etc/letsencrypt/live/$DOMAIN/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/$DOMAIN/privkey.pem;
    location / {
        proxy_pass http://127.0.0.1:8787;
        proxy_set_header Host \$host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto https;
    }
}
EOF
sudo nginx -t && sudo systemctl reload nginx

sudo ufw allow 443/tcp

echo
echo "==> OK. Teste :  curl -s https://$DOMAIN/health   (doit répondre {\"ok\": true})"
echo "==> Mets à jour ensuite : LICENSE_API (src/main.js) et pair-server (config plugin) -> https://$DOMAIN"
