# Site de vente MC Panel

Page de vente statique (aucun serveur requis pour commencer) : une page d'achat
(`index.html`) + une page « paiement réussi » (`success.html`) avec le lien de
téléchargement du `.exe`.

Même look que l'appli : fond plat `#0a0c08`, panneaux `#10130b`, bordures fines,
un seul vert `#7cb342`, coins à 90°, logo texte « MC ». Aucun emoji,
aucune dépendance externe (pas de tracker, pas de font externe).

Les 3 captures d'écran affichées dans la section « Aperçu » sont dans `site/img/` :
`dashboard.png` (tableau de bord), `stats.png` (statistiques), `automations.png`
(éditeur d'automatisations). Pour les changer : remplace les fichiers par de
nouveaux PNG portant les mêmes noms (1885x1044 environ, ~150 Ko chacun).

## 1. Héberger le site en CHEMIN CACHÉ sur ton VPS (recommandé)

Tous les liens du site sont **relatifs** (`style.css`, `img/...`, `success.html`) :
le dossier `site/` est servi tel quel par Caddy sous un chemin secret.

Sur zitsync :

```bash
cd ~/mc-panel1 && git pull
sudo site/serve-site.sh
```

Le script copie `site/` dans `/srv/mcpanel-site`, génère un chemin secret une
fois pour toutes (ex : `/mcpanel-x7q2k9ab`), l'insère dans `/etc/caddy/Caddyfile`
avant le `handle` général, valide et recharge Caddy. Il affiche alors l'URL :

```
https://dustysmp.tirgroupe.ch/mcpanel-x7q2k9ab/          ← page d'achat (secrète)
https://dustysmp.tirgroupe.ch/mcpanel-x7q2k9ab/success.html?k=...   ← retour Worldline
```

**Ne publie ce lien nulle part** : seules les personnes qui ont le lien exact
y accèdent (aucun lien depuis le reste du site). Relancer `sudo site/serve-site.sh`
met le site à jour (même chemin, fichiers recopiés).

Variante manuelle (si tu préfères un autre hébergeur) : uploade le CONTENU de
`site/` dans n'importe quel sous-dossier de ton site existant
(ex : `public_html/mcpanel-7f3k/` → `https://ton-domaine.ch/mcpanel-7f3k/`).

## 2. Configurer le paiement Worldline

1. Crée un compte marchand chez **Worldline** (worldline-solutions.com).
   Commence par le **mode test** (PSPID de test) pour essayer sans vrai argent.
2. Dans le back-office, crée un **lien de paiement** (ou Hosted Payment Page) :
   - montant en **CHF**
   - URL de retour « succès » : `https://dustysmp.tirgroupe.ch/mcpanel-XXXX/success.html?k=LE_SECRET_DL`
     (remplace `mcpanel-XXXX` par le chemin secret affiché par `serve-site.sh`)
     (ce secret est posé UNIQUEMENT ici, dans le back-office Worldline privé)
   - URL de retour « échec / annulation » : `https://dustysmp.tirgroupe.ch/mcpanel-XXXX/index.html`
3. Copie l'URL du lien de paiement dans `config.js` → `WORLDLINE_PAY_URL`.
4. Sur le **VPS**, génère le même secret et démarre le serveur de licences avec :
   ```bash
   cd ~/mc-panel1/license-server
   export MCPANEL_DL_SECRET=$(python3 license_server.py dlsecret)
   # le ?k= de Worldline doit contenir exactement cette valeur
   nohup env MCPANEL_DL_SECRET="$MCPANEL_DL_SECRET" python3 license_server.py run --port 8787 --host 127.0.0.1 > lic.log 2>&1 &
   ```
   Le secret n'apparaît **jamais** dans le site (config.js public ne contient que
   `DL_API` = l'URL HTTPS de l'API).

**Important :** les vraies clés secrètes API de Worldline ne vont **jamais**
dans ce dossier public — elles restent côté serveur Worldline / ton hébergeur.
Ici on utilise seulement un lien de paiement public + une clé dans l'URL.

## 3. Prix et fichier à vendre

- Remplace `XX.XX CHF TTC` dans `index.html` (2 endroits : `#prix` et `#prix-2`)
  par ton prix, **TTC** (obligatoire en Suisse pour les ventes aux consommateurs).
- Les fichiers à vendre (`.exe` + `mc-panel-connector.jar`) vont sur le **VPS** dans
  `~/mc-panel1/license-server/downloads/` (dossier gitigné, JAMAIS public) :
  ```bash
  mkdir -p ~/mc-panel1/license-server/downloads
  cp dist/MC-Panel-Setup.exe ~/mc-panel1/license-server/downloads/
  cp ~/mc-panel1/plugin/mc-panel-connector.jar ~/mc-panel1/license-server/downloads/
  ```
  Ils sont servis par `GET /mcpanel-lic/dl?k=...&f=...` (vérifié CÔTÉ SERVEUR contre
  `MCPANEL_DL_SECRET`) — **ne mets PAS les vrais fichiers dans `site/download/`** en
  production, sinon n'importe qui pourrait les télécharger directement. Le dossier
  `site/download/` ne sert qu'en test local.

## 4. Hébergement

Uploade le contenu de `site/` chez ton hébergeur (Infomaniak, Netlify, ton VPS
avec nginx...). **HTTPS obligatoire** — Worldline refuse les retours sur du
HTTP non sécurisé.

## 5. Test de bout en bout (avant de vendre)

1. Paiement en mode test Worldline → tu dois arriver sur `success.html?k=...`
   → les 2 boutons de téléchargement apparaissent (pré-vérifiés via `HEAD /dl`).
2. Le fichier téléchargé s'installe et l'appli se lance.
3. `success.html` **sans** `?k=`, ou avec un mauvais `k` → zone de téléchargement
   masquée. Teste aussi l'URL directement dans un navigateur :
   `https://ton-domaine/mcpanel-lic/dl?k=FAUX&f=MC-Panel-Setup.exe`
   → attendu : erreur JSON 403 « Téléchargement non autorisé ».

## 6. Protection des téléchargements (déjà en place, côté serveur)

Le `?k=` n'est plus vérifié en JavaScript (ce fichier serait public) : `success.html`
appelle `/dl?k=...&f=...` sur le serveur de licences (HTTPS), qui ne sert le
fichier que si `k == MCPANEL_DL_SECRET`. Amélioration future : remplacer le
secret statique par un **webhook Worldline** qui enregistre chaque paiement
confirmé (id de transaction → autorisé à télécharger), ou des URLs signées
temporaires.

## 7. Protection anti-revente : clé de licence (license-server/)

Le téléchargement est public, mais **l'appli ne se lance qu'avec une clé de
licence valide** (écran « Licence requise » au démarrage). La clé est vérifiée
en ligne contre ton serveur de licences (`license-server/license_server.py`,
à installer sur ton VPS — voir `license-server/README.md`) :

- 1 clé = 2 PC maximum (empreinte du PC envoyée au serveur)
- clé révoquable à distance (`revoke`) en cas de revente/fraude
- l'appli re-vérifie la licence au démarrage et toutes les 6 h (7 jours de
  grâce si le serveur est injoignable)

Flux d'achat : paiement Worldline → page `success.html` (téléchargement) +
clé envoyée par e-mail (pour l'instant tu la génères à la main avec
`python3 license_server.py genkey` ; plus tard un webhook Worldline le fera
automatiquement et pourra la passer dans l'URL `success.html?key=...`).

Dans l'appli, l'URL du serveur de licences est dans `src/main.js`
(constante `LICENSE_API`) — mets-y ton domaine en **HTTPS** avant la vente.
