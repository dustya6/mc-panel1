# Passer le serveur de licences en HTTPS (avant la vente)

Aujourd'hui il tourne en HTTP (`http://62.220.136.19:8787`) : les clés de licence et les
clés API des plugins passent **en clair** sur Internet. En HTTPS (Let's Encrypt, gratuit),
elles sont chiffrées — personne ne peut les lire ni se faire passer pour le serveur.

## Prérequis

- Le VPS fait tourner **Caddy** (ports 80/443) pour le site principal (`dustysmp.tirgroupe.ch`).
- Un **sous-domaine** avec enregistrement DNS A vers le VPS :
  `licence.dustysmp.tirgroupe.ch` → `62.220.136.19`
  (vérifier depuis le VPS : `dig +short licence.dustysmp.tirgroupe.ch` doit répondre `62.220.136.19`)

## Installation (une seule fois, sur le VPS)

```bash
cd ~/mc-panel1/license-server && git pull
sudo ./setup-https.sh licence.dustysmp.tirgroupe.ch
# puis vérifier depuis n'importe où :
#   -> https://licence.dustysmp.tirgroupe.ch/health doit répondre {"ok": true}
```

Le script ajoute un bloc au Caddyfile (`reverse_proxy 127.0.0.1:8787`), recharge Caddy
(qui émet et renouvelle tout seul le certificat Let's Encrypt), remet le serveur python
en écoute locale `127.0.0.1:8787` et ferme le port 8787 vers l'extérieur (ufw).

## Mise à jour du code (déjà fait dans le repo)

- `src/main.js` : `LICENSE_API = 'https://licence.dustysmp.tirgroupe.ch'`
- `plugin/src/main/resources/config.yml` : `pair-server: "https://licence.dustysmp.tirgroupe.ch"`
  (sur le VPS lui-même, le plugin peut rester en `http://127.0.0.1:8787` — même machine)

Puis rebuild appli + plugin, redéploie, reteste activation + `/code`.

## Note

Le serveur Python écoute en HTTP sur `127.0.0.1:8787` (local uniquement) ; Caddy (public, 443)
fait la terminaison TLS. Le port 8787 ne doit PAS être ouvert vers l'extérieur.
