"""
Hodiny – budík s úkolem.

Malý server pro RPi: když na hodinách zvoní budík s úkolem, hodiny ohlásí /api/start.
Budík ztichne až po naskenování QR kódu (pověšeného v jiné místnosti) – mobil otevře /w/<klíč>,
a tam je potřeba vyřešit 3 příklady. Hodiny se každé 2 s ptají /api/status.

Jen standardní knihovna + qrcode (SVG pro stránku k vytištění). Konfigurace přes proměnné:
  WAKE_TOKEN  tajný klíč mezi hodinami a serverem (povinný)
  PUBLIC_URL  adresa serveru, jak ji otevře mobil (např. http://192.168.0.101:8640)
  PORT        výchozí 8640
  DATA_DIR    kam uložit klíč QR a stav (výchozí ./data)
"""

import html
import io
import json
import os
import random
import secrets
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

TOKEN = os.environ.get("WAKE_TOKEN", "").strip()
PUBLIC_URL = os.environ.get("PUBLIC_URL", "http://192.168.0.101:8640").rstrip("/")
PORT = int(os.environ.get("PORT", "8640"))
DATA = os.environ.get("DATA_DIR", os.path.join(os.path.dirname(os.path.abspath(__file__)), "data"))
SESSION_TTL = 2 * 3600  # po 2 h se nedokončený budík zahodí

os.makedirs(DATA, exist_ok=True)
lock = threading.Lock()


def _load(name, default):
    try:
        with open(os.path.join(DATA, name)) as f:
            return json.load(f)
    except Exception:
        return default


def _save(name, obj):
    tmp = os.path.join(DATA, name + ".tmp")
    with open(tmp, "w") as f:
        json.dump(obj, f)
    os.replace(tmp, os.path.join(DATA, name))


def qr_key(new=False):
    """Tajná část URL v QR kódu. Stálá, dokud ji nevygeneruješ znovu (pak je potřeba nový QR)."""
    k = _load("key.json", {}).get("key")
    if new or not k:
        k = secrets.token_urlsafe(12)
        _save("key.json", {"key": k})
    return k


session = _load("session.json", None)  # {"id", "started", "scanned", "solved", "problems": [[text, answer]...]}


def save_session():
    _save("session.json", session)


def active():
    s = session
    return s is not None and not s.get("solved") and not s.get("cancelled") and time.time() - s["started"] < SESSION_TTL


def make_problem():
    kind = random.choice(["+", "-", "×"])
    if kind == "+":
        a, b = random.randint(23, 89), random.randint(12, 79)
        return [f"{a} + {b}", a + b]
    if kind == "-":
        a = random.randint(45, 99)
        b = random.randint(12, a - 8)
        return [f"{a} − {b}", a - b]
    a, b = random.randint(3, 9), random.randint(11, 19)
    return [f"{a} × {b}", a * b]


# ---------------------------------------------------------------------------- HTML
CSS = """
*{box-sizing:border-box}body{margin:0;background:#0f1216;color:#eef1f4;font:18px/1.45 system-ui,-apple-system,
'Segoe UI',Roboto,sans-serif;display:flex;justify-content:center;padding:24px 18px}
main{width:100%;max-width:420px}h1{font-size:26px;margin:8px 0 4px}p{color:#9aa3ae;margin:0 0 22px}
.ok{color:#6cc6c0}.bad{color:#ff7a7a}form{display:flex;flex-direction:column;gap:14px}
label{display:flex;align-items:center;justify-content:space-between;gap:14px;background:#171b21;border-radius:16px;
padding:14px 16px;font-size:26px;font-weight:600;letter-spacing:.5px}label.wrong{outline:2px solid #ff7a7a}
input{width:120px;font:inherit;text-align:center;background:#0f1216;color:#f5b54a;border:1px solid #262c35;
border-radius:12px;padding:8px}button{font:inherit;font-weight:600;background:#f5b54a;color:#1a1408;border:0;
border-radius:16px;padding:16px;margin-top:6px}.big{font-size:64px;text-align:center;margin:30px 0 10px}
"""


def page(title, body):
    return f"""<!doctype html><html lang="cs"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>{html.escape(title)}</title>
<style>{CSS}</style></head><body><main>{body}</main></body></html>"""


def task_page(msg="", wrong=()):
    rows = []
    for i, (text, _) in enumerate(session["problems"]):
        cls = ' class="wrong"' if i in wrong else ""
        rows.append(f'<label{cls}><span>{html.escape(text)} =</span>'
                    f'<input name="a{i}" inputmode="numeric" pattern="-?[0-9]*" autocomplete="off" required></label>')
    return page("Budík", f"""
<h1>✓ Budík ztichl</h1>
<p>Teď ještě 3 příklady, ať se probereš.</p>
{f'<p class="bad">{html.escape(msg)}</p>' if msg else ''}
<form method="post">{''.join(rows)}<button>Hotovo</button></form>""")


def done_page():
    return page("Dobré ráno", '<div class="big">☀️</div><h1>Dobré ráno!</h1><p>Budík je vypnutý. Hlavně si teď nelehej 🙂</p>')


def idle_page():
    return page("Budík", '<div class="big">😴</div><h1>Teď nic nezvoní</h1><p>QR funguje, jen když zvoní budík s úkolem.</p>')


def qr_page():
    import qrcode
    import qrcode.image.svg

    url = f"{PUBLIC_URL}/w/{qr_key()}"
    img = qrcode.make(url, image_factory=qrcode.image.svg.SvgPathImage, box_size=12, border=2)
    buf = io.BytesIO()
    img.save(buf)
    svg = buf.getvalue().decode()
    return f"""<!doctype html><html lang="cs"><head><meta charset="utf-8"><title>QR – budík</title>
<style>body{{font:16px system-ui,sans-serif;text-align:center;padding:30px}}svg{{width:340px;height:340px}}
small{{color:#666;word-break:break-all}}@media print{{.np{{display:none}}}}</style></head><body>
<h2>⏰ Naskenuj, ať budík ztichne</h2>{svg}<p><small>{html.escape(url)}</small></p>
<p class="np">Vytiskni a pověs do jiné místnosti (kuchyň). Nefoť si ho do mobilu 😉<br>
<a href="?t={html.escape(TOKEN)}&new=1">Vygenerovat nový kód</a> (starý pak přestane fungovat)</p></body></html>"""


# ---------------------------------------------------------------------------- HTTP
class H(BaseHTTPRequestHandler):
    server_version = "hodiny-wake"

    def log_message(self, fmt, *a):
        print(time.strftime("%H:%M:%S"), self.address_string(), fmt % a)

    def _send(self, code, body, ctype="text/html; charset=utf-8"):
        b = body.encode() if isinstance(body, str) else body
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(b)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(b)

    def _json(self, obj, code=200):
        self._send(code, json.dumps(obj), "application/json")

    def _auth(self):
        if TOKEN and self.headers.get("Authorization", "") == f"Bearer {TOKEN}":
            return True
        self._json({"error": "bad token"}, 401)
        return False

    def _status(self):
        s = session
        return {"active": active(), "scanned": bool(s and s.get("scanned")), "solved": bool(s and s.get("solved")),
                "id": s["id"] if s else None}

    def do_GET(self):
        global session
        u = urlparse(self.path)
        q = parse_qs(u.query)
        if u.path == "/api/status":
            if self._auth():
                with lock:
                    self._json(self._status())
        elif u.path == "/health":
            self._json({"ok": True})
        elif u.path == "/qr":
            if q.get("t", [""])[0] != TOKEN or not TOKEN:
                return self._send(401, page("QR", "<h1>Chybí token</h1><p>Otevři /qr?t=WAKE_TOKEN</p>"))
            if q.get("new"):
                qr_key(new=True)
                self.send_response(303)
                self.send_header("Location", f"/qr?t={TOKEN}")
                self.end_headers()
                return
            self._send(200, qr_page())
        elif u.path == f"/w/{qr_key()}":
            with lock:
                if not active():
                    return self._send(200, done_page() if session and session.get("solved") and
                                      time.time() - session["started"] < 600 else idle_page())
                if not session.get("scanned"):
                    session["scanned"] = time.time()
                    save_session()
                self._send(200, task_page())
        elif u.path.startswith("/w/"):
            self._send(404, page("Budík", "<h1>Neplatný QR kód</h1><p>Vytiskni si nový ze stránky /qr.</p>"))
        else:
            self._send(404, page("Budík", "<h1>Nic tu není</h1>"))

    def do_POST(self):
        global session
        u = urlparse(self.path)
        n = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(n).decode() if n else ""
        if u.path == "/api/start":
            if not self._auth():
                return
            try:
                body = json.loads(raw or "{}")
            except ValueError:
                body = {}
            with lock:
                # stejný budík (odložení, opakované ohlášení) = pokračovat v rozdělaném
                if not (active() and session.get("alarm") == body.get("alarm")):
                    session = {"id": secrets.token_hex(6), "alarm": body.get("alarm"), "started": time.time(),
                               "scanned": None, "solved": None, "problems": [make_problem() for _ in range(3)]}
                    save_session()
                self._json(self._status())
        elif u.path == "/api/cancel":
            if not self._auth():
                return
            with lock:
                if session:
                    session["cancelled"] = time.time()
                    save_session()
                self._json({"ok": True})
        elif u.path == f"/w/{qr_key()}":
            with lock:
                if not active():
                    return self._send(200, done_page() if session and session.get("solved") else idle_page())
                session["scanned"] = session.get("scanned") or time.time()
                form = parse_qs(raw)
                wrong = []
                for i, (_, ans) in enumerate(session["problems"]):
                    try:
                        ok = int(form.get(f"a{i}", [""])[0].strip().replace("−", "-")) == ans
                    except ValueError:
                        ok = False
                    if not ok:
                        wrong.append(i)
                        session["problems"][i] = make_problem()  # špatně → nový příklad
                if not wrong:
                    session["solved"] = time.time()
                    save_session()
                    return self._send(200, done_page())
                save_session()
                self._send(200, task_page(f"{len(wrong)}× špatně – zkus nové.", wrong))
        else:
            self._send(404, "")


if __name__ == "__main__":
    if not TOKEN:
        raise SystemExit("Chybí WAKE_TOKEN")
    qr_key()
    print(f"hodiny-wake na :{PORT}, QR: {PUBLIC_URL}/qr?t=…")
    ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
