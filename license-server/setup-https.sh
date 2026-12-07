#!/usr/bin/env bash
# MC Panel — passe le serveur de licences en HTTPS (nginx + Let's Encrypt, gratuit).
# Usage :  sudo ./setup-https.sh licence.ton-domaine.ch
# Prérequis : le DNS du domaine doit pointer sur l'IP de ce VPS (A record -> 62.220.136.19).
set -euo pipefail

DOMAIN="${1:-}"
if [ -z "$DOMAIN" ]; then
  echo "Usage: sudo ./setup-https.sh <sous-domaine>   ex: sudo ./setup-https.sh licence.ton-domaine.ch"
  exit 1
fi

echo "==> Domaine : $DOMAIN"
echo "==> Vérifie que $DOMAIN pointe bien sur cette machine :  dig +short $DOMAIN"

# 1) paquets
sudo apt-get update -y
sudo apt-get install -y nginx certbot python3-certbot-nginx

# 2) config nginx : 443 -> 127.0.0.1:8787 (le serveur python reste en HTTP local)
cat > "/etc/nginx/sites-available/licence" <<EOF
server {
    listen 80;
    server_name $DOMAIN;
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
sudo ln -sf /etc/nginx/sites-available/licence /etc/nginx/sites-enabled/licence
sudo rm -f /etc/nginx/sites-enabled/default
sudo nginx -t && sudo systemctl reload nginx

# 3) certificat Let's Encrypt (renouvellement auto)
sudo certbot --nginx -d "$DOMAIN" --non-interactive --agree-tos -m "admin@$DOMAIN" || \
  sudo certbot certonly --webroot -w /var/www/html -d "$DOMAIN" --non-interactive --agree-tos -m "admin@$DOMAIN"

# 4) pare-feu
sudo ufw allow 443/tcp

echo
echo "==> OK. Teste :  curl -s https://$DOMAIN/health   (doit répondre {\"ok\": true})"
echo "==> Ensuite, mets à jour les URL dans le code :"
echo "    - src/main.js : LICENSE_API = 'https://$DOMAIN'"
echo "    - plugin config.yml : pair-server: \"https://$DOMAIN\""
echo "    puis rebuild appli + plugin et redéploie."
