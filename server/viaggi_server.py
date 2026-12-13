"""
La cassetta dei viaggi sul NAS: ogni telefono lascia qui l'ultima versione del viaggio e prende quella degli altri.

Il server non sa leggere niente: i telefoni cifrano il viaggio (AES-GCM) con una chiave che sta solo nel QR del
viaggio, e lo chiamano con un nome (64 cifre esadecimali) ricavato dalla stessa chiave. Qui restano solo testo
illeggibile e un numero di revisione.

    GET  /api/viaggio/<nome>   200 {"rev": n, "dati": "..."} oppure 404
    PUT  /api/viaggio/<nome>   {"rev": n, "dati": "..."}: n è la revisione da cui si parte (0 se è nuovo);
                               200 {"rev": n+1}, oppure 409 con quello che c'è adesso (qualcuno è arrivato prima)
    GET  /salute               "ok"

Solo la libreria standard di Python: niente da installare.
"""
import json
import os
import re
import threading
import time
from collections import defaultdict, deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DATA = os.environ.get("VIAGGI_DATA", "/data")
PORT = int(os.environ.get("VIAGGI_PORT", "8000"))
MAX_BODY = 256 * 1024          # un viaggio cifrato pesa pochi KB
MAX_TRIPS = 1000               # i viaggi che può tenere: oltre, niente viaggi nuovi
RATE = (300, 600)              # al più 300 richieste in 10 minuti per indirizzo
TRUSTED_PROXIES = {"127.0.0.1", "10.0.3.1", "::1"}   # Tailscale arriva da qui (Container Station su QNAP)
NAME = re.compile(r"^[0-9a-f]{64}$")
PATH = re.compile(r"^(?:/viaggi)?/api/viaggio/([^/?]+)/?$")

lock = threading.Lock()
hits = defaultdict(deque)


def path_of(name):
    return os.path.join(DATA, name + ".json")


def read(name):
    try:
        with open(path_of(name), encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        return None


def write(name, record):
    os.makedirs(DATA, exist_ok=True)
    temp = path_of(name) + ".tmp"
    with open(temp, "w", encoding="utf-8") as f:
        json.dump(record, f)
    os.replace(temp, path_of(name))


def count():
    try:
        return sum(1 for n in os.listdir(DATA) if n.endswith(".json"))
    except FileNotFoundError:
        return 0


def allowed(ip, now=None):
    now = time.time() if now is None else now
    limit, window = RATE
    with lock:
        q = hits[ip]
        while q and q[0] <= now - window:
            q.popleft()
        if len(q) >= limit:
            return False
        q.append(now)
        if len(hits) > 10000:
            hits.clear()
        return True


class Handler(BaseHTTPRequestHandler):
    server_version = "Viaggi"
    sys_version = ""

    def log_message(self, fmt, *args):  # niente registro delle richieste
        pass

    def client(self):
        ip = self.client_address[0]
        forwarded = self.headers.get("X-Forwarded-For", "")
        if ip in TRUSTED_PROXIES and forwarded:
            return forwarded.split(",")[0].strip()
        return ip

    def reply(self, code, body):
        data = (body if isinstance(body, str) else json.dumps(body)).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "text/plain; charset=utf-8" if isinstance(body, str) else "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def name(self):
        m = PATH.match(self.path)
        if not m or not NAME.match(m.group(1)):
            return None
        return m.group(1)

    def do_GET(self):
        if self.path.rstrip("/") in ("/salute", "/viaggi/salute"):
            return self.reply(200, "ok")
        if not allowed(self.client()):
            return self.reply(429, {"errore": "troppe richieste"})
        name = self.name()
        if name is None:
            return self.reply(404, {"errore": "non c'è"})
        with lock:
            record = read(name)
        if record is None:
            return self.reply(404, {"errore": "non c'è"})
        return self.reply(200, record)

    def do_PUT(self):
        if not allowed(self.client()):
            return self.reply(429, {"errore": "troppe richieste"})
        name = self.name()
        if name is None:
            return self.reply(404, {"errore": "non c'è"})
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = -1
        if length <= 0 or length > MAX_BODY:
            return self.reply(413, {"errore": "troppo grande"})
        try:
            body = json.loads(self.rfile.read(length))
            base = int(body["rev"])
            data = body["dati"]
            if not isinstance(data, str) or not data:
                raise ValueError
        except (ValueError, KeyError, TypeError):
            return self.reply(400, {"errore": "richiesta non valida"})
        with lock:
            record = read(name)
            current = record["rev"] if record else 0
            if base != current:
                return self.reply(409, record or {"rev": 0})
            if record is None and count() >= MAX_TRIPS:
                return self.reply(507, {"errore": "pieno"})
            record = {"rev": current + 1, "dati": data}
            write(name, record)
        return self.reply(200, {"rev": record["rev"]})


def serve(port=PORT):
    server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    server.daemon_threads = True
    return server


if __name__ == "__main__":
    print(f"Viaggi: cassetta in {DATA}, porta {PORT}", flush=True)
    serve().serve_forever()
