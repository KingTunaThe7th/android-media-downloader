#!/usr/bin/env python3
"""Local event sink for MediaGrab debug builds.

Receives NDJSON event batches on POST /events, appends them to a JSONL file, prints one compact
line per event and serves a tiny auto-refreshing dashboard.

    python3 tools/event-server.py --host 0.0.0.0 --port 8787

Only stdlib is used, so there is nothing to install.
"""

import argparse
import json
import os
import socket
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

RESET = "\033[0m"
DIM = "\033[2m"
BOLD = "\033[1m"
COLORS = {
    "green": "\033[32m",
    "yellow": "\033[33m",
    "red": "\033[31m",
    "cyan": "\033[36m",
    "magenta": "\033[35m",
    "blue": "\033[34m",
}

NAME_COLORS = {
    "resolve_ok": "green",
    "resolve_failed": "red",
    "download_completed": "green",
    "download_failed": "red",
    "publish_failed": "red",
    "app_crash": "red",
    "download_progress": "blue",
    "conversion_started": "cyan",
}

INTERESTING_KEYS = (
    "durationMs",
    "candidates",
    "kind",
    "format",
    "host",
    "percent",
    "bytes",
    "message",
    "retryable",
    "phase",
    "isHls",
    "direct",
    "attempt",
    "willRetry",
)


class EventStore:
    """Append-only JSONL file plus an in-memory list for the dashboard."""

    def __init__(self, path):
        self.path = path
        self._lock = threading.Lock()
        directory = os.path.dirname(os.path.abspath(path))
        os.makedirs(directory or ".", exist_ok=True)
        self._file = open(path, "a", encoding="utf-8", buffering=1)
        self._events = []

    def add(self, payload, remote):
        record = dict(payload)
        record["_recv"] = int(time.time() * 1000)
        record["_remote"] = remote
        with self._lock:
            self._events.append(record)
            self._file.write(json.dumps(record, ensure_ascii=False) + "\n")
            return record

    def since(self, index):
        with self._lock:
            return self._events[max(index, 0):]

    def __len__(self):
        with self._lock:
            return len(self._events)


def fmt_duration(ms):
    try:
        value = float(ms)
    except (TypeError, ValueError):
        return None
    if value < 1000:
        return f"{value:.0f}ms"
    return f"{value / 1000:.2f}s"


def fmt_time(record):
    stamp = record.get("ts")
    if isinstance(stamp, (int, float)) and stamp > 0:
        return time.strftime("%H:%M:%S", time.localtime(stamp / 1000.0))
    return time.strftime("%H:%M:%S")


def summarize(record):
    parts = []
    for key in INTERESTING_KEYS:
        if key not in record:
            continue
        value = record[key]
        if key == "durationMs":
            pretty = fmt_duration(value)
            if pretty:
                parts.append(pretty)
            continue
        if key == "message":
            value = str(value)
            if len(value) > 48:
                value = value[:47] + "…"
        parts.append(f"{key}={value}")
    return " ".join(parts)


def print_event(record, use_color=True):
    name = str(record.get("event", "?"))
    session = str(record.get("session", ""))[:6]
    if use_color:
        color = COLORS.get(NAME_COLORS.get(name, ""), "")
        line = (
            f"{DIM}{fmt_time(record)}{RESET} "
            f"{DIM}[{session}]{RESET} "
            f"{color}{name:<22}{RESET}"
            f" {summarize(record)}"
        )
    else:
        line = f"{fmt_time(record)} [{session}] {name:<22} {summarize(record)}"
    print(line.rstrip(), flush=True)


def lan_ip():
    """Best-effort LAN address of this machine (no packets are actually sent)."""
    probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        probe.connect(("8.8.8.8", 80))
        return probe.getsockname()[0]
    except OSError:
        try:
            return socket.gethostbyname(socket.gethostname())
        except OSError:
            return "127.0.0.1"
    finally:
        probe.close()

class Handler(BaseHTTPRequestHandler):
    server_version = "MediaGrabEventServer/1.0"
    protocol_version = "HTTP/1.1"

    store = None
    token = ""
    quiet = False
    use_color = True

    # -- routing ---------------------------------------------------------------------------
    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path == "/health":
            self._json({"ok": True, "events": len(self.store), "token_required": bool(self.token)})
        elif parsed.path == "/events":
            query = parse_qs(parsed.query)
            try:
                index = int(query.get("since", ["0"])[0])
            except ValueError:
                index = 0
            events = self.store.since(index)
            self._json({"events": events, "next": index + len(events)})
        elif parsed.path in ("/", "/index.html"):
            self._html(DASHBOARD_HTML)
        elif parsed.path == "/favicon.ico":
            self.send_response(204)
            self.send_header("Content-Length", "0")
            self.end_headers()
        else:
            self._json({"error": "not found"}, status=404)

    def do_POST(self):
        parsed = urlparse(self.path)
        if parsed.path != "/events":
            self._json({"error": "not found"}, status=404)
            return

        if self.token and self.headers.get("X-Debug-Token", "") != self.token:
            self._json({"error": "bad token"}, status=401)
            print(f"{COLORS['red']}rejected a batch: bad X-Debug-Token{RESET}", flush=True)
            return

        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = 0
        body = self.rfile.read(length).decode("utf-8", errors="replace") if length else ""

        accepted = self._ingest(body, self.client_address[0])
        self._json({"accepted": accepted}, status=202)

    # -- helpers ---------------------------------------------------------------------------
    def _ingest(self, body, remote):
        text = body.strip()
        if not text:
            return 0

        payloads = []
        if text.startswith("["):
            try:
                parsed = json.loads(text)
                payloads = [item for item in parsed if isinstance(item, dict)]
            except json.JSONDecodeError:
                payloads = []
        else:
            for line in text.splitlines():
                line = line.strip()
                if not line:
                    continue
                try:
                    item = json.loads(line)
                except json.JSONDecodeError:
                    item = {"event": "unparsed", "raw": line[:200]}
                if isinstance(item, dict):
                    payloads.append(item)

        for item in payloads:
            record = self.store.add(item, remote)
            if not self.quiet:
                print_event(record, self.use_color)
        return len(payloads)

    def _json(self, payload, status=200):
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _html(self, html):
        body = html.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        # Silence per-request access logging; events are printed by _ingest.
        return


DASHBOARD_HTML = """<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>MediaGrab events</title>
<style>
  :root { color-scheme: dark; }
  body { margin: 0; background: #0f1514; color: #e1e3e0;
         font: 13px/1.45 ui-monospace, SFMono-Regular, Menlo, monospace; }
  header { position: sticky; top: 0; display: flex; gap: 16px; align-items: center;
           padding: 10px 16px; background: #17211f; border-bottom: 1px solid #2f3a37; }
  header h1 { font-size: 14px; margin: 0; font-weight: 600; letter-spacing: .04em; }
  #count { color: #7fd8c4; }
  #status { margin-left: auto; color: #8a9a95; }
  table { border-collapse: collapse; width: 100%; }
  th, td { text-align: left; padding: 4px 10px; vertical-align: top;
           border-bottom: 1px solid #1e2725; }
  th { position: sticky; top: 41px; background: #131a19; font-weight: 600; color: #9fb3ad; }
  td.time { color: #8a9a95; white-space: nowrap; }
  td.name { white-space: nowrap; font-weight: 600; }
  td.details { color: #b9c6c1; word-break: break-word; }
  .ok { color: #7fd8c4; } .bad { color: #ff8a80; } .warn { color: #ffcc80; }
  .empty { padding: 40px; text-align: center; color: #8a9a95; }
</style>
</head>
<body>
<header>
  <h1>MediaGrab events</h1>
  <span id="count">0</span>
  <button id="clear" style="background:#22302d;color:#e1e3e0;border:1px solid #2f3a37;
          border-radius:6px;padding:4px 10px;cursor:pointer">clear view</button>
  <span id="status">connecting…</span>
</header>
<table>
  <thead><tr><th>time</th><th>session</th><th>event</th><th>details</th></tr></thead>
  <tbody id="rows"><tr><td colspan="4" class="empty">waiting for events…</td></tr></tbody>
</table>
<script>
let since = 0, total = 0;
const rows = document.getElementById('rows');
const count = document.getElementById('count');
const status = document.getElementById('status');

const BAD = ['resolve_failed','download_failed','publish_failed','app_crash'];
const WARN = ['download_progress','conversion_started','worker_result'];

function cls(name) {
  if (BAD.includes(name)) return 'bad';
  if (WARN.includes(name)) return 'warn';
  return 'ok';
}

function details(ev) {
  return Object.keys(ev)
    .filter(k => !['event','ts','session','_recv','_remote'].includes(k))
    .map(k => k + '=' + (typeof ev[k] === 'object' ? JSON.stringify(ev[k]) : ev[k]))
    .join('  ');
}

function add(ev) {
  if (total === 0) rows.innerHTML = '';
  const tr = document.createElement('tr');
  const time = new Date(ev.ts || ev._recv).toLocaleTimeString();
  tr.innerHTML = '<td class="time"></td><td class="time"></td>' +
                 '<td class="name ' + cls(ev.event) + '"></td><td class="details"></td>';
  tr.cells[0].textContent = time;
  tr.cells[1].textContent = (ev.session || '').slice(0, 6);
  tr.cells[2].textContent = ev.event || '?';
  tr.cells[3].textContent = details(ev);
  rows.appendChild(tr);
  total++;
  count.textContent = total + ' events';
}

async function poll() {
  try {
    const res = await fetch('/events?since=' + since, { cache: 'no-store' });
    const data = await res.json();
    (data.events || []).forEach(add);
    since = data.next ?? since;
    status.textContent = 'live · ' + new Date().toLocaleTimeString();
    status.className = 'ok';
  } catch (err) {
    status.textContent = 'server unreachable';
    status.className = 'bad';
  }
  setTimeout(poll, 1000);
}

document.getElementById('clear').onclick = () => {
  rows.innerHTML = '<tr><td colspan="4" class="empty">cleared — new events only</td></tr>';
  total = 0;
  count.textContent = '0 events';
};
status.textContent = 'polling…';
poll();
</script>
</body>
</html>
"""



def main(argv=None):
    here = os.path.dirname(os.path.abspath(__file__))
    parser = argparse.ArgumentParser(description="Receive MediaGrab debug events over HTTP.")
    parser.add_argument(
        "--host",
        default="0.0.0.0",
        help="bind address; 0.0.0.0 lets a phone on the same Wi-Fi reach it (default)",
    )
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--out", default=os.path.join(here, "events.jsonl"))
    parser.add_argument("--token", default="", help="require this value in the X-Debug-Token header")
    parser.add_argument("--quiet", action="store_true", help="write to file only, print nothing")
    parser.add_argument("--no-color", action="store_true")
    args = parser.parse_args(argv)

    store = EventStore(args.out)
    Handler.store = store
    Handler.token = args.token
    Handler.quiet = args.quiet
    Handler.use_color = not args.no_color and sys.stdout.isatty()

    try:
        httpd = ThreadingHTTPServer((args.host, args.port), Handler)
    except OSError as error:
        print(f"cannot bind {args.host}:{args.port} — {error}", file=sys.stderr)
        return 1

    address = lan_ip()
    base = f"http://{address}:{args.port}"
    print(f"\n{BOLD}MediaGrab event server{RESET}")
    print(f"  app endpoint : {base}")
    print(f"  dashboard    : {base}/")
    print(f"  health check : {base}/health  {DIM}<- open this on the phone first{RESET}")
    print(f"  log file     : {args.out}")
    print(f"  token        : {'required' if args.token else 'none'}")
    print(f"  {DIM}phone and this machine must share the subnet; DHCP can change the IP{RESET}")
    print(f"  listening on {args.host}:{args.port}\n")

    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        print("\nstopping…")
    finally:
        httpd.server_close()
        print(f"{len(store)} event(s) written to {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

