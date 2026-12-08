# MC Panel

## TODO site de vente (à faire quand on refait le site — PAS maintenant)

- **Compatibilité à afficher** : plugin OK sur **Paper / Spigot / Purpur 1.13+** (recommandé 1.16.5+), **Mohist/Arclight** OK ; **PAS** NeoForge/Forge/Fabric purs ni proxies (Bungee/Velocity) ; Folia non testé. Java = celui du serveur (17 pour 1.17+, 21 pour 1.20.5+).
- **Procédure client à afficher** : installer `mc-panel-connector.jar` (téléchargé sur la page succès après achat, ou upload panneau hébergeur) → `ufw allow 25576/tcp` (+ pare-feu hébergeur) → `public-host` dans `plugins/McPanelConnector/config.yml` → redémarrer → `/code` (op uniquement) → coller le code dans l'appli (5 min, 1 usage, chaque /code révoque l'ancienne clé) → aucun mot de passe.
- Boutons Démarrer/Arrêter/Redémarrer : nécessitent `start-cmd` dans la config du plugin.
- Licence : `XXXX-XXXX-XXXX-XXXX`, 2 PC max, vérif en ligne + 7 j de grâce, révoquée = supprimée côté appli.
- Page de vente : paiement Worldline, remboursement 14 j, CGU, éditeur (nom/adresse/email en Suisse), mention "non affilié à Mojang/Microsoft", confidentialité (données en local, avatars via mc-heads.net).
- Téléchargements : .exe Windows (+ .dmg macOS / .AppImage Linux si buildés) + `mc-panel-connector.jar`.

> Site de vente (page d'achat + paiement Worldline + téléchargement) : voir [`site/README.md`](site/README.md).
> Serveur de licences (anti-revente) : voir [`license-server/README.md`](license-server/README.md).
> Plugin serveur (connexion sans mot de passe, appairage /code) : voir [`plugin/README.md`](plugin/README.md).


Application de bureau (Windows, macOS, Linux) pour surveiller et gérer un serveur Minecraft à distance : joueurs en ligne, informations du serveur et console RCON.

## Prérequis

- Node.js 18 ou plus récent

## Lancer l'application en développement

```bash
npm install
npm start
```

## Construire l'installeur Windows (.exe) — pour la vente

Sur un PC **Windows** (NSIS a besoin de Windows, ou de wine sous Linux) :

```bash
npm install
npm run dist
# -> dist/MC-Panel-Setup.exe   (nom fixe, attendu par le serveur de licences /dl)
```

Puis copie `dist/MC-Panel-Setup.exe` sur le VPS dans `~/mc-panel1/license-server/downloads/`
(dossier servi UNIQUEMENT après paiement) — par exemple avec **WinSCP** en glisser-déposer.

Le nom `MC-Panel-Setup.exe` est imposé (voir `DL_FILES` dans `license-server/license_server.py`
et `DL_EXE` dans `site/config.js`). Ne publie **aucune** release GitHub : le téléchargement
se fait seulement via `success.html` → `/dl?k=...` après paiement.

## Connecter un serveur Minecraft

Dans le fichier `server.properties` du serveur :

```properties
enable-query=true
query.port=25565
enable-rcon=true
rcon.port=25575
rcon.password=UN_MOT_DE_PASSE_TRES_FORT
```

Puis dans l'application : remplis le formulaire (nom, adresse IP du serveur, ports, mot de passe RCON) et clique sur **Tester la connexion**.

## Sécurité

- Utilise un mot de passe RCON long et unique.
- Ne publie pas l'adresse IP du serveur.
- Si le serveur est sur un VPS, installe [Tailscale](https://tailscale.com) sur ton ordinateur et sur le VPS : le trafic RCON passera par un réseau privé au lieu d'Internet.
- Le mot de passe RCON est chiffré avec `safeStorage` d'Electron avant d'être écrit sur le disque. Sous Linux, un trousseau de clés (gnome-keyring ou KWallet) est nécessaire.

## Structure du projet

- `src/main.js` — processus principal Electron : fenêtre, IPC, query, RCON, stockage local
- `src/preload.js` — pont sécurisé entre l'interface et le processus principal
- `src/renderer/` — interface utilisateur (HTML / CSS / JavaScript)

## Prochaines étapes

- Historique local et graphiques (joueurs, TPS) relevés toutes les 10 secondes
- Clé de licence et page de vente
- Génération d'un installateur téléchargeable (electron-builder)
