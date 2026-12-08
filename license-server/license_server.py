#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
MC Panel — serveur de licences (version 1, aucune dépendance externe).

Rôle : vérifier qu'une clé de licence achetée est valide et activer
l'application sur le PC du client (max N PC par clé, 2 par défaut).

Endpoints HTTP :
  GET  /health              -> {"ok": true}
  POST /activate {key,hwid} -> active la clé sur ce PC (crée la clé si elle
                               existe déjà dans keys.json, sinon "inconnue")
  POST /verify   {key,hwid} -> true si la clé est active sur ce PC
  GET  /dl?k=SECRET&f=FILE  -> sert un fichier vendu (exe/jar) UNIQUEMENT si k == MCPANEL_DL_SECRET
  GET  /pair?code=XXXXXX    -> infos d'appairage (1 usage, 5 min) ; /pair/register (POST) côté plugin

Limitation de débit par IP sur /pair, /pair/register, /activate, /verify, /dl.

Commandes (CLI) :
  python3 license_server.py run [--port 8787] [--host 0.0.0.0]
  python3 license_server.py genkey [--max 2]     -> crée une clé et l'affiche
  python3 license_server.py list                 -> liste les clés
  python3 license_server.py revoke XXXX-XXXX-XXXX-XXXX

Les clés sont stockées dans keys.json (à côté de ce script).
NE JAMAIS pousser keys.json sur GitHub (voir .gitignore).
"""
import json
import os
import re
import secrets
import sys
import threading
import time
from urllib.parse import urlparse, parse_qs
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
KEYS_FILE = os.path.join(HERE, 'keys.json')
PAIRS_FILE = os.path.join(HERE, 'pairs.json')  # codes /code -> infos serveur (à ne JAMAIS pousser)
PAIR_TTL = 300  # 5 minutes

# --- limitation de débit par IP (anti brute-force : /pair, /pair/register, licences, /dl) ---
_RL = {}
_RL_LOCK = threading.Lock()
def rate_ok(ip, limit, window=60):
    now = time.time()
    with _RL_LOCK:
        arr = [t for t in _RL.get(ip, []) if now - t < window]
        if len(arr) >= limit:
            _RL[ip] = arr
            return False
        arr.append(now)
        _RL[ip] = arr
        return True

# --- téléchargements payants : vérifiés CÔTÉ SERVEUR (un ?k= en JS serait public) ---
# MCPANEL_DL_SECRET : même valeur que le ?k= de l'URL de retour "succès" Worldline (back-office privé).
# MCPANEL_DL_DIR    : dossier contenant UNIQUEMENT les fichiers à vendre (exe + jar).
DL_SECRET = os.environ.get('MCPANEL_DL_SECRET', '').strip()  # .strip() : tolère un saut de ligne dans le fichier/env
DL_DIR = os.environ.get('MCPANEL_DL_DIR', os.path.join(HERE, 'downloads'))
DL_FILES = {'MC-Panel-Setup.exe', 'mc-panel-connector.jar'}
DL_LOG = os.path.join(HERE, 'dl.log')
KEY_RE = re.compile(r'^[A-Z2-9]{4}(-[A-Z2-9]{4}){3}$')
ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789'  # sans 0/O/1/I (évite les confusions)
DEFAULT_MAX = 2
_lock = threading.Lock()


def norm_key(k):
    k = (k or '').strip().upper().replace(' ', '')
    return k if KEY_RE.match(k) else None


def load_keys():
    try:
        with open(KEYS_FILE, 'r', encoding='utf-8') as f:
            return json.load(f)
    except Exception:
        return {}


def save_keys(keys):
    tmp = KEYS_FILE + '.tmp'
    with open(tmp, 'w', encoding='utf-8') as f:
        json.dump(keys, f, indent=1, ensure_ascii=False)
    os.replace(tmp, KEYS_FILE)


def load_pairs():
    try:
        with open(PAIRS_FILE, 'r', encoding='utf-8') as f:
            return json.load(f)
    except Exception:
        return {}


def save_pairs(pairs):
    tmp = PAIRS_FILE + '.tmp'
    with open(tmp, 'w', encoding='utf-8') as f:
        json.dump(pairs, f, indent=1, ensure_ascii=False)
    os.replace(tmp, PAIRS_FILE)


def pair_cleanup(pairs):
    now = __import__('time').time()
    return {c: p for c, p in pairs.items() if now - p.get('created', 0) < PAIR_TTL}


def gen_code():
    return ''.join(secrets.choice('ABCDEFGHJKLMNPQRSTUVWXYZ23456789') for _ in range(6))


def gen_key():
    return '-'.join(''.join(secrets.choice(ALPHABET) for _ in range(4)) for _ in range(4))


class Handler(BaseHTTPRequestHandler):
    server_version = 'mc-panel-license/1.0'

    def _send(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode('utf-8')
        self.send_response(code)
        self.send_header('Content-Type', 'application/json; charset=utf-8')
        self.send_header('Content-Length', str(len(body)))
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Access-Control-Allow-Headers', 'Content-Type')
        self.end_headers()
        if self.command != 'HEAD':
            self.wfile.write(body)

    def _body(self):
        try:
            n = int(self.headers.get('Content-Length') or 0)
            raw = self.rfile.read(n) if n > 0 else b'{}'
            return json.loads(raw.decode('utf-8') or '{}')
        except Exception:
            return {}

    def log_message(self, fmt, *args):  # log compact
        sys.stderr.write('%s - %s\n' % (self.address_string(), fmt % args))

    def do_OPTIONS(self):
        self.send_response(204)
        self.send_header('Access-Control-Allow-Origin', '*')
        self.send_header('Access-Control-Allow-Headers', 'Content-Type')
        self.send_header('Access-Control-Allow-Methods', 'POST, GET, OPTIONS')
        self.end_headers()

    def do_GET(self):
        ip = self.client_address[0]
        if self.path.split('?')[0] == '/dl':
            q = parse_qs(urlparse(self.path).query)
            k = (q.get('k') or [''])[0].strip()
            f = (q.get('f') or [''])[0].strip()
            if not rate_ok(ip, 20):
                return self._send(429, {'ok': False, 'error': 'Trop de tentatives.'})
            if not DL_SECRET or k != DL_SECRET or f not in DL_FILES:
                return self._send(403, {'ok': False, 'error': 'Téléchargement non autorisé (paiement non confirmé).'})
            p = os.path.join(DL_DIR, f)
            if not os.path.isfile(p):
                return self._send(404, {'ok': False, 'error': 'Fichier absent sur le serveur.'})
            size = os.path.getsize(p)
            self.send_response(200)
            self.send_header('Content-Type', 'application/octet-stream')
            self.send_header('Content-Disposition', 'attachment; filename="%s"' % f)
            self.send_header('Content-Length', str(size))
            self.send_header('Access-Control-Allow-Origin', '*')
            self.end_headers()
            if self.command == 'HEAD':
                return
            try:
                with open(p, 'rb') as fh:
                    while True:
                        chunk = fh.read(256 * 1024)
                        if not chunk:
                            break
                        self.wfile.write(chunk)
                with _lock:
                    with open(DL_LOG, 'a') as lg:
                        lg.write('%s %s %s %d\n' % (time.strftime('%Y-%m-%d %H:%M:%S'), ip, f, size))
            except Exception:
                pass
            return
        if self.path.split('?')[0] == '/pair':
            code = (parse_qs(urlparse(self.path).query).get('code') or [''])[0].upper().strip()
            if not rate_ok(ip, 10):
                return self._send(429, {'ok': False, 'error': 'Trop de tentatives, réessaie dans une minute.'})
            with _lock:
                pairs = pair_cleanup(load_pairs())
                rec = pairs.get(code)
                if rec and not rec.get('used'):
                    rec['used'] = True
                    pairs[code] = rec
                    save_pairs(pairs)
                    out = {'ok': True, 'host': rec['host'], 'port': rec['port'], 'apiKey': rec['apiKey'], 'name': rec.get('name', '')}
                    return self._send(200, out)
                save_pairs(pairs)
            return self._send(404, {'ok': False, 'error': 'Code inconnu, expiré ou déjà utilisé.'})
        if self.path.split('?')[0] == '/health':
            self._send(200, {'ok': True})
        else:
            self._send(404, {'ok': False, 'error': 'inconnu'})

    def do_HEAD(self):
        return self.do_GET()

    def do_POST(self):
        route = self.path.split('?')[0]
        data = self._body()
        ip = self.client_address[0]
        if route in ('/pair/register', '/activate', '/verify'):
            if not rate_ok(ip, 30 if route == '/pair/register' else 60):
                return self._send(429, {'ok': False, 'error': 'Trop de tentatives, réessaie dans une minute.'})
        if route == '/pair/register':
            raw = str(data.get('code') or '').strip().upper()
            code = raw if re.match(r'^[A-Z2-9]{6}$', raw) else gen_code()
            host = str(data.get('host') or '')[:200]
            port = int(data.get('port') or 0)
            api_key = str(data.get('apiKey') or '')[:200]
            name = str(data.get('name') or '')[:100]
            if not host or not (1 <= port <= 65535) or not api_key:
                return self._send(400, {'ok': False, 'error': 'host/port/apiKey requis'})
            with _lock:
                pairs = pair_cleanup(load_pairs())
                # un nouveau /code invalide les anciens codes encore valides du MEME serveur (host:port) :
                # seul le DERNIER code emis reste utilisable
                for c, p in pairs.items():
                    if not p.get('used') and p.get('host') == host and int(p.get('port') or 0) == port:
                        p['used'] = True
                pairs[code] = {'host': host, 'port': port, 'apiKey': api_key, 'name': name, 'created': __import__('time').time(), 'used': False}
                save_pairs(pairs)
            return self._send(200, {'ok': True, 'code': code})

        key = norm_key(data.get('key'))
        hwid = str(data.get('hwid') or '')[:128]
        if route == '/activate':
            if not key:
                return self._send(400, {'ok': False, 'error': 'Format de clé invalide.'})
            if not hwid:
                return self._send(400, {'ok': False, 'error': 'PC non identifié.'})
            with _lock:
                keys = load_keys()
                rec = keys.get(key)
                if not rec:
                    return self._send(404, {'ok': False, 'error': 'Clé inconnue — vérifiez la clé ou contactez le support.'})
                if rec.get('revoked'):
                    return self._send(403, {'ok': False, 'error': 'Clé révoquée.'})
                hwids = rec.setdefault('hwids', [])
                if hwid in hwids:
                    rec['lastSeen'] = __import__('time').time()
                    save_keys(keys)
                    return self._send(200, {'ok': True, 'dejà': True})
                mx = int(rec.get('max') or DEFAULT_MAX)
                if len(hwids) >= mx:
                    return self._send(409, {'ok': False, 'error': 'Clé déjà activée sur %d PC (maximum). Révoquez une activation ou contactez le support.' % mx})
                hwids.append(hwid)
                rec['lastSeen'] = __import__('time').time()
                save_keys(keys)
                return self._send(200, {'ok': True})
        elif route == '/verify':
            if not key or not hwid:
                return self._send(400, {'ok': False, 'error': 'Paramètres manquants.'})
            with _lock:
                rec = load_keys().get(key)
            if rec and not rec.get('revoked') and hwid in rec.get('hwids', []):
                return self._send(200, {'ok': True})
            return self._send(200, {'ok': False, 'error': 'Clé non active sur ce PC.'})
        else:
            self._send(404, {'ok': False, 'error': 'inconnu'})


def cmd_run(port, host):
    srv = ThreadingHTTPServer((host, port), Handler)
    sys.stderr.write('license server sur http://%s:%d (clés: %s)\n' % (host, port, KEYS_FILE))
    sys.stderr.write('DL_SECRET: %s\n' % ('configuré (%d car.)' % len(DL_SECRET) if DL_SECRET else 'ABSENT — /dl renverra toujours 403'))
    srv.serve_forever()


def main(argv):
    if not argv or argv[0] == 'run':
        port, host = 8787, '0.0.0.0'
        if '--port' in argv:
            port = int(argv[argv.index('--port') + 1])
        if '--host' in argv:
            host = argv[argv.index('--host') + 1]
        cmd_run(port, host)
        return
    cmd = argv[0]
    if cmd == 'genkey':
        mx = DEFAULT_MAX
        if '--max' in argv:
            mx = int(argv[argv.index('--max') + 1])
        key = gen_key()
        with _lock:
            keys = load_keys()
            keys[key] = {'max': mx, 'hwids': [], 'revoked': False, 'created': __import__('time').time()}
            save_keys(keys)
        print(key)
        return
    if cmd == 'list':
        for k, rec in load_keys().items():
            state = 'RÉVOQUÉE' if rec.get('revoked') else ('%d/%d PC' % (len(rec.get('hwids', [])), rec.get('max', DEFAULT_MAX)))
            print('%s  %s' % (k, state))
        return
    if cmd == 'revoke' and len(argv) > 1:
        key = norm_key(argv[1])
        if not key:
            print('format invalide', file=sys.stderr)
            sys.exit(2)
        with _lock:
            keys = load_keys()
            if key not in keys:
                print('clé inconnue', file=sys.stderr)
                sys.exit(2)
            keys[key]['revoked'] = True
            save_keys(keys)
        print('révoquée:', key)
        return
    if cmd == 'dlsecret':
        # secret à mettre dans MCPANEL_DL_SECRET (VPS) ET dans l'URL de retour succès Worldline (?k=...)
        print(secrets.token_hex(24))
        return
    print(__doc__)
    sys.exit(2)


if __name__ == '__main__':
    main(sys.argv[1:])
