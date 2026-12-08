/* ============================================================
   MC PANEL — configuration du site de vente
   REMPLACE les valeurs "REMPLACE_MOI" avant de publier.
   Voir site/README.md pour la marche à suivre.
   ============================================================ */
window.MC_SITE_CFG = {
  // URL du lien de paiement créé dans ton back-office marchand Worldline
  // (Payment Link / Hosted Payment Page), ex :
  // 'https://pay.worldline-solutions.com/...' ou ton lien de paiement personnalisé.
  WORLDLINE_PAY_URL: 'REMPLACE_MOI',

  // Endpoint de téléchargement VÉRIFIÉ CÔTÉ SERVEUR (serveur de licences, servi en
  // HTTPS via Caddy : https://ton-domaine/mcpanel-lic). Le ?k= de l'URL de retour
  // "succès" de Worldline doit contenir le même secret que MCPANEL_DL_SECRET sur le
  // VPS — ce secret ne doit PAS apparaître ici (ce fichier est public).
  DL_API: 'https://dustysmp.tirgroupe.ch/mcpanel-lic',

  // Noms des fichiers servis par /dl (déposés dans license-server/downloads/ sur le
  // VPS — JAMAIS dans site/download/ en production, sinon ils seraient publics).
  DL_EXE: 'MC-Panel-Setup.exe',
  DL_JAR: 'mc-panel-connector.jar'
};
