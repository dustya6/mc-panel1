#!/usr/bin/env bash
# MC Panel — HTTPS pour le serveur de licences, SANS toucher au DNS :
# l'API est servie sur https://dustysmp.tirgroupe.ch/mcpanel-lic/ via Caddy
# (certificat Let's Encrypt déjà en place pour le domaine racine).
# Usage :  sudo ./setup-https.sh [dustysmp.tirgroupe.ch] [/mcpanel-lic]
set -euo pipefail

DOMAIN="${1:-dustysmp.tirgroupe.ch}"
PREFIX="${2:-/mcpanel-lic}"
CADDYFILE="${CADDYFILE:-/etc/caddy/Caddyfile}"

echo "==> Caddyfile : $CADDYFILE — ajout du bloc $PREFIX -> 127.0.0.1:8787"

if ! grep -q "mcpanel-lic" "$CADDYFILE" 2>/dev/null; then
  sudo python3 - "$CADDYFILE" "$PREFIX" <<'PYEOF'
import sys, io
path, prefix = sys.argv[1], sys.argv[2]
s = io.open(path, encoding='utf-8').read()
block = "\n    handle_path %s/* {\n        reverse_proxy 127.0.0.1:8787\n    }\n" % prefix
i = s.find("\n    handle {")          # le "handle" fourre-tout du site
assert i != -1, "bloc 'handle' introuvable dans le Caddyfile"
s = s[:i] + block + s[i+1:]
io.open(path, 'w', encoding='utf-8').write(s)
print("bloc handle_path ajoute avant le handle general")
PYEOF
else
  echo "==> bloc déjà présent"
fi

sudo caddy validate --config "$CADDYFILE" --adapter caddyfile && echo "==> config Caddy valide"
sudo systemctl reload caddy && echo "==> caddy rechargé"

# serveur de licences : local uniquement
pkill -f "license_server.py run" 2>/dev/null || true
sleep 1
cd "$(dirname "$0")"
nohup python3 license_server.py run --port 8787 --host 127.0.0.1 > lic.log 2>&1 &
sleep 1
sudo ufw delete allow 8787/tcp 2>/dev/null || true   # 8787 plus exposé de l'extérieur

echo "==> local : $(python3 -c "import urllib.request; print(urllib.request.urlopen('http://127.0.0.1:8787/health').read().decode())")"
sleep 3
echo "==> https : $(python3 -c "import urllib.request; print(urllib.request.urlopen('https://$DOMAIN$PREFIX/health').read().decode())")"
echo
echo "==> OK. URL à utiliser dans le code : https://$DOMAIN$PREFIX"
echo "    (LICENSE_API dans src/main.js, pair-server dans la config du plugin)"
