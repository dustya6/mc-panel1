/* MC Panel — site de vente : branche les boutons à la config.
   Aucune donnée n'est envoyée ailleurs : tout reste local au navigateur. */
(function () {
  var cfg = window.MC_SITE_CFG || {};

  // ---- boutons "payer" (index.html) ----
  var url = typeof cfg.WORLDLINE_PAY_URL === 'string' ? cfg.WORLDLINE_PAY_URL : '';
  var isRealUrl = /^https:\/\//.test(url);
  ['btn-payer', 'btn-payer-2'].forEach(function (id) {
    var b = document.getElementById(id);
    if (!b) return;
    if (isRealUrl) {
      b.href = url;
      b.removeAttribute('aria-disabled');
    } else {
      b.addEventListener('click', function (e) {
        e.preventDefault();
        var h = document.getElementById('pay-hint');
        if (h) h.hidden = false;
      });
    }
  });

  // ---- page success.html : téléchargements vérifiés CÔTÉ SERVEUR ----
  // Le ?k= de l'URL (posé par Worldline) n'est PAS comparé ici : on appelle /dl
  // qui renvoie 403 si le paiement n'est pas confirmé. Le secret reste sur le VPS.
  var zone = document.getElementById('dl-zone');
  var warn = document.getElementById('dl-nonconfirme');
  var params = null;
  try { params = new URLSearchParams(window.location.search); } catch (e) { params = null; }
  var k = params ? params.get('k') : null;
  var dlApi = typeof cfg.DL_API === 'string' ? cfg.DL_API : '';
  var btnExe = document.getElementById('btn-dl');
  var btnJar = document.getElementById('btn-dl-plugin');
  function dlUrl(f) { return dlApi + '/dl?k=' + encodeURIComponent(k || '') + '&f=' + encodeURIComponent(f); }
  if (zone && warn) {
    if (!k || !dlApi) { zone.hidden = true; warn.hidden = false; }
    else {
      if (btnExe) btnExe.setAttribute('href', dlUrl(cfg.DL_EXE || 'MC-Panel-Setup.exe'));
      if (btnJar) btnJar.setAttribute('href', dlUrl(cfg.DL_JAR || 'mc-panel-connector.jar'));
      fetch(dlUrl(cfg.DL_EXE || 'MC-Panel-Setup.exe'), { method: 'HEAD' }).then(function (r) {
        if (r.status !== 200) { zone.hidden = true; warn.hidden = false; }
      }).catch(function () { /* hors ligne : on laisse les liens, le serveur tranchera au clic */ });
    }
  }
  // ---- clé de licence passée dans l'URL (?key=XXXX-...) ----
  var keyZone = document.getElementById('key-zone');
  var keyVal = document.getElementById('key-value');
  var keyEmail = document.getElementById('key-email');
  if (keyZone && keyVal) {
    var k = params ? params.get('key') : null;
    if (k && /^[A-Z2-9]{4}(-[A-Z2-9]{4}){3}$/i.test(k)) {
      keyVal.textContent = k.toUpperCase();
      keyZone.hidden = false;
      if (keyEmail) keyEmail.hidden = true;
    }
  }
})();
