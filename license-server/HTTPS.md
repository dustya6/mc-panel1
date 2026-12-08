# HTTPS pour le serveur de licences (sans toucher au DNS)

Le serveur de licences tourne en local (`127.0.0.1:8787`, HTTP) et Caddy (déjà installé
sur le VPS, ports 80/443, certificat Let's Encrypt pour le domaine racine) fait la
terminaison TLS :

```
https://dustysmp.tirgroupe.ch/mcpanel-lic/  →  proxy Caddy  →  127.0.0.1:8787
```

`handle_path /mcpanel-lic/*` enlève le préfixe : l'API voit `/health`, `/activate`,
`/verify`, `/pair`… normalement. Plus rien ne transite en clair ; le port 8787 est fermé
vers l'extérieur.

## Installation (une seule fois, sur le VPS)

```bash
cd ~/mc-panel1/license-server && git pull
sudo ./setup-https.sh                      # ou: sudo ./setup-https.sh dustysmp.tirgroupe.ch /mcpanel-lic
```

Vérification depuis n'importe quel PC :
- ouvrir `https://dustysmp.tirgroupe.ch/mcpanel-lic/health` dans le navigateur → `{"ok": true}`

## URLs dans le code (déjà réglées dans le repo)

- `src/main.js` : `LICENSE_API = 'https://dustysmp.tirgroupe.ch/mcpanel-lic'`
- `plugin/src/main/resources/config.yml` : `pair-server: "https://dustysmp.tirgroupe.ch/mcpanel-lic"`
  - sur le VPS lui-même, le plugin peut rester en `http://127.0.0.1:8787` (même machine)

Rebuild appli + plugin, redéploie, reteste activation + `/code`.

## Variante sous-domaine (si un jour tu as accès au DNS Saitis)

A record `licence` → `62.220.136.19`, puis bloc Caddy dédié
`licence.dustysmp.tirgroupe.ch { reverse_proxy 127.0.0.1:8787 }` (cert auto).
L'URL devient alors `https://licence.dustysmp.tirgroupe.ch` (sans préfixe).

## Le chemin /mcpanel-lic sert aussi les téléchargements payants

`GET https://dustysmp.tirgroupe.ch/mcpanel-lic/dl?k=SECRET&f=MC-Panel-Setup.exe`
→ sert le fichier (depuis `license-server/downloads/` sur le VPS) UNIQUEMENT si
`k == MCPANEL_DL_SECRET` (variable d'environnement au démarrage du serveur python).
Voir `README.md` section « Téléchargements après paiement ».
