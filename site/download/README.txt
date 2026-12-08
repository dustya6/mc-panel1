Dépose ici le fichier d'installation de MC Panel (ex: MC-Panel-Setup.exe),
compilé avec "npm run dist" à la racine du dépôt.

Le nom exact du fichier doit correspondre à DOWNLOAD_FILE dans ../config.js.
Ne mets rien d'autre ici.

Déposer aussi ici mc-panel-connector.jar (build: cd ~/mc-panel1/plugin && ./build.sh sur le VPS) — proposé en téléchargement sur success.html (protégé par ?k=).

/!\ EN PRODUCTION : ne PAS déposer les vrais fichiers ici.
Le téléchargement se fait via /dl (serveur de licences, vérifié côté serveur) :
les fichiers vont dans ~/mc-panel1/license-server/downloads/ sur le VPS.
Ce dossier ne sert qu'en test local.
