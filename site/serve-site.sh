#!/usr/bin/env bash
# MC Panel — héberger le site de vente sur le VPS, en CHEMIN CACHÉ,
# sans toucher au DNS : https://dustysmp.tirgroupe.ch/mcpanel-XXXX/ via Caddy
# (certificat du domaine racine déjà en place). Idempotent : relancer = mettre à jour.
#
# Usage (sur zitsync) :
#   cd ~/mc-panel1 && git pull
#   sudo site/serve-site.sh
#
# Le script :
#   1. copie site/ dans /srv/mcpanel-site
#   2. choisit un chemin secret une fois pour toutes (stocké dans le Caddyfile)
#   3. insère le bloc handle_path dans /etc/caddy/Caddyfile (avant le handle général)
#   4. valide + recharge Caddy, puis affiche l'URL finale
set -euo pipefail

DOMAIN="${1:-dustysmp.tirgroupe.ch}"
CADDYFILE="${CADDYFILE:-/etc/caddy/Caddyfile}"
SITE_SRC="$(cd "$(dirname "$0")" && pwd)"          # dossier site/ du dépôt
SITE_DIR="${SITE_DIR:-/srv/mcpanel-site}"

echo "==> copie de $SITE_SRC dans $SITE_DIR"
mkdir -p "$SITE_DIR"
rm -rf "$SITE_DIR"/*
cp -r "$SITE_SRC/." "$SITE_DIR/"
rm -f "$SITE_DIR/serve-site.sh"                      # pas besoin de servir le script
chmod -R a+rX "$SITE_DIR"

# chemin secret : généré une fois, réutilisé ensuite
# détection robuste : on cherche NOTRE bloc (root * SITE_DIR), pas n'importe quel /mcpanel-* (ex: /mcpanel-lic)
if grep -q "root \* $SITE_DIR" "$CADDYFILE" 2>/dev/null; then
  SECRET_PATH="$(grep -B1 "root \* $SITE_DIR" "$CADDYFILE" | grep -oE '/mcpanel-[a-z0-9]+' | head -1)"
  if [ -z "$SECRET_PATH" ]; then echo "ERREUR: bloc site trouvé mais chemin illisible" >&2; exit 1; fi
  echo "==> chemin déjà présent : $SECRET_PATH"
else
  SECRET_PATH="/mcpanel-$(tr -dc a-z0-9 </dev/urandom | head -c 8)"
  echo "==> nouveau chemin secret : $SECRET_PATH"
  python3 - "$CADDYFILE" "$SECRET_PATH" "$SITE_DIR" <<'PYEOF'
import sys, io
path, prefix, sdir = sys.argv[1], sys.argv[2], sys.argv[3]
s = io.open(path, encoding='utf-8').read()
block = ("\n    handle_path %s/* {\n"
         "        root * %s\n"
         "        file_server\n"
         "    }\n") % (prefix, sdir)
i = s.find("\n    handle {")          # le "handle" fourre-tout du site existant
assert i != -1, "bloc 'handle' introuvable dans le Caddyfile"
s = s[:i] + block + s[i+1:]
io.open(path, 'w', encoding='utf-8').write(s)
print("bloc handle_path ajouté avant le handle général")
PYEOF
fi

caddy validate --config "$CADDYFILE" --adapter caddyfile && echo "==> config Caddy valide"
systemctl reload caddy && echo "==> caddy rechargé"

BASE="https://$DOMAIN$SECRET_PATH"
echo
echo "==> OK. Site en ligne sur :        $BASE/"
echo "    Page succès (Worldline, ?k=...) : $BASE/success.html?k=LE_SECRET_DL"
echo "    Ne publie ce lien nulle part : seules les personnes qui ont le lien y accèdent."
