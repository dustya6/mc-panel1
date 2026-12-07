# Passer le serveur de licences en HTTPS (avant la vente)

Aujourd'hui il tourne en HTTP (`http://62.220.136.19:8787`) : les clés de licence et les
clés API des plugins passent **en clair** sur Internet. En HTTPS (Let's Encrypt, gratuit),
elles sont chiffrées — personne ne peut les lire ni se faire passer pour le serveur.

## Prérequis

- Un **nom de domaine** dont le DNS pointe sur le VPS (enregistrement A : `licence.ton-domaine.ch` → `62.220.136.19`)
  - vérifier : `dig +short licence.ton-domaine.ch` doit afficher `62.220.136.19`

## Installation (une seule fois, sur le VPS)

```bash
cd ~/mc-panel1/license-server
git pull
chmod +x setup-https.sh
sudo ./setup-https.sh licence.ton-domaine.ch
curl -s https://licence.ton-domaine.ch/health     # -> {"ok": true}
```

Le script installe nginx + certbot, crée la config (443 → 127.0.0.1:8787), obtient le
certificat Let's Encrypt (renouvellement automatique), ouvre le port 443.

## Mise à jour du code (après le HTTPS)

- `src/main.js` : `LICENSE_API = 'https://licence.ton-domaine.ch'`
- `plugin/src/main/resources/config.yml` : `pair-server: "https://licence.ton-domaine.ch"`
- rebuild l'appli + le plugin, redéploie, reteste l'activation + le `/code`.

## Note

Le serveur Python continue d'écouter en HTTP sur `127.0.0.1:8787` en local ;
seul nginx (public, 443) voit le trafic — le certificat TLS s'arrête là.
Ne laisse pas le port 8787 ouvert vers l'extérieur (ufw) : il ne doit répondre qu'en local.
