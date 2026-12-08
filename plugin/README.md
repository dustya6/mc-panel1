# MC-Panel-Connector (plugin Bukkit : Paper / Spigot / Purpur)

## Compatibilité

- **Paper, Purpur, Spigot : oui**, versions **1.13+** (recommandé 1.16.5+ ; testé sur Paper 1.20.6 et 26.2). Le plugin n'utilise que l'API Bukkit stable + le JDK (HttpServer) + Gson embarqué.
- **Mohist / Arclight** (Forge+Spigot hybrides) : oui, c'est de l'API Spigot dessous.
- **NeoForge / Forge / Fabric purs : non** — ce sont des chargeurs de mods, pas Bukkit (il faudrait réécrire en mod NeoForge).
- **Proxies (BungeeCord / Velocity) : non** — c'est un plugin de *serveur*, pas de proxy.
- **Folia** : non testé (threading différent).
- Java requis = celui du serveur (Java 17 pour MC 1.17+, Java 21 pour MC 1.20.5+).


Plugin à installer sur le serveur Minecraft du client. Il ouvre une **API HTTP locale**
(protégée par une clé API) et permet l'**appairage par `/code`** — aucun mot de passe.

## Compiler (sur le VPS zitsync, ou tout PC avec un JDK 21+)

```bash
cd ~/mc-panel1/plugin
chmod +x build.sh
./build.sh
# si javac manque (JRE seule) : sudo apt update && sudo apt install -y openjdk-17-jdk-headless
# -> produit mc-panel-connector.jar
```

`build.sh` n'a **besoin ni de curl ni de wget** sur le VPS : il met dans le classpath
**tous les jars du serveur Paper** (`~/paper.jar`, `~/minecraft/*.jar`, `~/versions/*.jar`,
`~/libraries/**/*.jar` — c'est `~/versions` qui contient `org.bukkit`, `~/libraries` contient Gson).
En dernier recours seulement, il télécharge `paper-api` avec curl **ou** wget.

## Installer sur un serveur Minecraft

1. Copier `mc-panel-connector.jar` dans le dossier `plugins/` du serveur
2. Redémarrer le serveur
3. Ouvrir le port dans le pare-feu du VPS : `sudo ufw allow 25576/tcp`
4. Dans le jeu (ou la console du serveur), un op fait : **`/code`**
   → un code à 6 caractères apparaît (valable 5 min, 1 usage)
5. Dans l'appli MC Panel → « + Ajouter un serveur » → entrer ce code → appairé

Chaque `/code` **régénère la clé API** : les applis déjà appairées sont **déconnectées** (elles reçoivent `401`) et doivent ré-entrer le nouveau code dans l'appli (Mes serveurs → Enregistrer avec le code). C'est voulu, en cas de doute.

## Configuration (`plugins/McPanelConnector/config.yml`, auto-créée)

```yaml
port: 25576            # port de l'API HTTP
bind: 0.0.0.0          # adresse d'écoute
public-host: ""        # IP publique du serveur (si vide = détection auto)
pair-server: "http://62.220.136.19:8787"  # serveur d'appariement (licences)
api-key: "..."         # générée automatiquement au 1er démarrage — ne pas partager
start-cmd: ""          # ex : java -Xms4G -Xmx4G -jar paper-26.2.jar --nogui  (boutons Démarrer/Redémarrer de l'appli)
```

## API (toutes les routes exigent `Authorization: Bearer <api-key>`)

- `GET /api/ping` — test de connexion
- `GET /api/status` — joueurs, TPS, CPU/RAM/disque, uptime, liste joueurs
- `GET /api/logs?n=200` / `GET /api/events?n=100` — logs et événements récents
- `POST /api/command {"cmd":"say hi"}` — exécute une commande console
- `GET /api/players`, `GET /api/bans`, `GET /api/whitelist` -> `{ok, enabled, whitelisted:[pseudo,...]}` (liste complète, même hors ligne)
- `POST /api/player {"name":"Steve","action":"kick|ban|unban|op|deop|gamemode|tell|whitelist_add|whitelist_remove","arg":"..."}`
- `GET /api/stats`
- `GET /api/search?q=leon` — recherche de joueurs (usercache.json + connexions dans les logs) → `{"names":[...],"count":N}`
 — uptime, record, monde (taille+régions), morts+top tueur, temps de jeu, commandes
- `GET /api/plugins`, `POST /api/plugins/install {"url":"https://...","fileName":"x.jar"}`, `POST /api/plugins/delete {"fileName":"x.jar"}`
- `POST /api/control {"action":"save|stop|start|restart"}` — `start`/`restart` lancent le `start-cmd` de `config.yml` (restart = watchdog qui attend la fin du JVM puis relance)
- Automatisations : `GET /api/auto/list`, `POST /api/auto/save {"id":"auto1","name":"...","enabled":true,"tasks":[{"type":"command","cmd":"say hello","everySec":600},{"type":"backup","everySec":86400},{"type":"restart","daily":"04:00"},{"type":"stop","daily":"23:00"},{"type":"start","daily":"08:00"},{"type":"command","cmd":"say bonjour","daily":"12:00","days":[6]}]}  # days : 1=dimanche..7=samedi (tr_weekday)`, `POST /api/auto/delete {"id":...}`, `POST /api/auto/run {"id":...}` (test immédiat), `GET /api/auto/log?id=...&n=200`

## Sécurité

- Clé API en header `Bearer` sur toutes les routes (401 sinon)
- `pairs.json` et `keys.json` côté serveur d'appariement sont dans `.gitignore`
- `/code` est réservé aux **opérateurs** (permission `mcpanel.code`, `default: op`) ; la console aussi
- Le code `/code` expire en 5 min, n'est utilisable qu'une fois, et **révoque l'ancienne clé API** à chaque appel
- Seul le **dernier** `/code` est valable : enregistrer un nouveau code invalide les anciens codes du même serveur côté serveur d'appariement (évite d'entrer un vieux code dont la clé est déjà révoquée)
- Les données restent entre le serveur du client et son PC (rien ne transite par nous)
- Codes d'appairage et clés API générés avec `SecureRandom` (pas `Random`)
- Le serveur d'appairage limite les tentatives par IP (anti brute-force sur /pair)

## HTTPS pour l'API du plugin (recommandé avant de vendre)

Par défaut l'API du plugin écoute en **HTTP** sur `0.0.0.0:25576` : la clé API
transite en clair sur Internet. Pour chiffrer, mets un reverse proxy HTTPS devant
(le plugin reste en HTTP local) — exemple avec **Caddy** sur le serveur du client :

```caddy
mcapi.ton-domaine.ch {
    reverse_proxy 127.0.0.1:25576
}
```

Puis dans MC Panel : coche **« HTTPS pour l'API du plugin »**, adresse =
`mcapi.ton-domaine.ch`, port = `443`. La clé API ne transite plus en clair.
(Avec nginx : `location / { proxy_pass http://127.0.0.1:25576; }` + cert Let's Encrypt.)
Le port 25576 peut alors être fermé dans le pare-feu (`ufw deny 25576/tcp`) :
seul le 443 du proxy est exposé.
