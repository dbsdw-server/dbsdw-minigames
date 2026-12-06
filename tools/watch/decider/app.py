"""DbsdwWatch decider: answers checkpoints from the plugin with a local Jev-style model.

    POST /checkpoint   checkpoint JSON -> {"verdict": {...}, "next_check": {...}, "model": "..."}
    POST /escalate     an escalated case (checkpoint, answer, recording) -> stored for the renderer and bot
    GET  /commands?server=survival   staff commands waiting for that server (then cleared)
    GET  /health       no token needed

Every call but /health needs "Authorization: Bearer $WATCH_TOKEN". One decision runs at a time.
Data lives in $WATCH_DATA (default ./data): decisions.jsonl, cases/<id>.json, labels.jsonl, commands-<server>.json.
"""
from __future__ import annotations

import hmac
import json
import os
import re
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

import engine as engines
import prompt

MAX_BODY = 4 * 1024 * 1024
SAFE_ID = re.compile(r"^[A-Za-z0-9_.-]{1,80}$")


class Store:
    """Files under the data directory. Thread-safe."""

    def __init__(self, root: Path):
        self.root = root
        (root / "cases").mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()

    def append(self, name: str, obj: dict) -> None:
        with self._lock, open(self.root / name, "a", encoding="utf-8") as f:
            f.write(json.dumps(obj, separators=(",", ":")) + "\n")

    def save_case(self, case_id: str, case: dict) -> Path:
        path = self.root / "cases" / f"{case_id}.json"
        with self._lock:
            path.write_text(json.dumps(case), encoding="utf-8")
        return path

    def staff_history(self, uuid: str) -> dict | None:
        path = self.root / "labels.jsonl"
        if not path.exists():
            return None
        counts = {"approved": 0, "denied": 0}
        with self._lock, open(path, encoding="utf-8") as f:
            for line in f:
                try:
                    row = json.loads(line)
                except ValueError:
                    continue
                if row.get("uuid") == uuid and row.get("label") in ("approved", "denied"):
                    counts[row["label"]] += 1
        return counts if any(counts.values()) else None

    def push_command(self, server: str, command: dict) -> None:
        path = self.root / f"commands-{server}.json"
        with self._lock:
            items = json.loads(path.read_text(encoding="utf-8")) if path.exists() else []
            items.append(command)
            path.write_text(json.dumps(items), encoding="utf-8")

    def pop_commands(self, server: str) -> list:
        path = self.root / f"commands-{server}.json"
        with self._lock:
            if not path.exists():
                return []
            items = json.loads(path.read_text(encoding="utf-8"))
            path.unlink()
            return items


class Decider:
    def __init__(self, engine, store: Store):
        self.engine = engine
        self.store = store
        self._one = threading.Lock()

    def checkpoint(self, cp: dict) -> dict:
        state = prompt.state(cp, self.store.staff_history(str(cp.get("uuid", ""))))
        started = time.time()
        with self._one:
            probs = self.engine.decide(state, {"verdict": prompt.VERDICT, "next_check": prompt.NEXT_CHECK})
        answer = {"verdict": probs["verdict"], "next_check": probs["next_check"], "model": self.engine.name}
        self.store.append("decisions.jsonl", {
            "id": cp.get("id"), "time": cp.get("time"), "player": cp.get("player"), "uuid": cp.get("uuid"),
            "server": cp.get("server"), "answer": answer, "ms": round((time.time() - started) * 1000),
            "state": state,
        })
        return answer

    def escalate(self, case: dict) -> dict:
        cp = case.get("checkpoint") or {}
        case_id = str(cp.get("id", ""))
        if not SAFE_ID.match(case_id):
            raise ValueError("bad case id")
        case["received"] = int(time.time() * 1000)
        case["status"] = "new"
        self.store.save_case(case_id, case)
        print(f"decider: case {case_id} for {cp.get('player')} stored", file=sys.stderr)
        return {"case": case_id}


def make_handler(decider: Decider, token: str):
    class Handler(BaseHTTPRequestHandler):
        server_version = "DbsdwWatchDecider/1"

        def log_message(self, fmt, *args):  # quiet: one line per call is enough
            sys.stderr.write("decider: %s %s\n" % (self.command, self.path.split("?")[0]))

        def _send(self, status: int, obj) -> None:
            body = json.dumps(obj).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _authorised(self) -> bool:
            got = self.headers.get("Authorization", "")
            if token and hmac.compare_digest(got.encode(), f"Bearer {token}".encode()):
                return True
            self._send(401, {"error": "unauthorised"})
            return False

        def _body(self):
            n = int(self.headers.get("Content-Length") or 0)
            if n <= 0 or n > MAX_BODY:
                raise ValueError("body missing or too large")
            return json.loads(self.rfile.read(n))

        def do_GET(self):
            url = urlparse(self.path)
            if url.path == "/health":
                return self._send(200, {"ok": True, "model": decider.engine.name})
            if not self._authorised():
                return
            if url.path == "/commands":
                server = (parse_qs(url.query).get("server") or [""])[0]
                if not SAFE_ID.match(server):
                    return self._send(400, {"error": "bad server"})
                return self._send(200, decider.store.pop_commands(server))
            self._send(404, {"error": "not found"})

        def do_POST(self):
            if not self._authorised():
                return
            try:
                body = self._body()
                if self.path == "/checkpoint":
                    return self._send(200, decider.checkpoint(body))
                if self.path == "/escalate":
                    return self._send(200, decider.escalate(body))
                self._send(404, {"error": "not found"})
            except (ValueError, KeyError, TypeError) as e:
                self._send(400, {"error": str(e)})
            except Exception as e:  # the engine failed: the plugin queues and retries
                print(f"decider: error {e!r}", file=sys.stderr)
                self._send(503, {"error": "engine failed"})

    return Handler


def main():
    token = os.environ.get("WATCH_TOKEN", "")
    if len(token) < 16:
        sys.exit("WATCH_TOKEN must be set (16+ characters)")
    store = Store(Path(os.environ.get("WATCH_DATA", "data")))
    decider = Decider(engines.load(os.environ.get("WATCH_MODEL_DIR")), store)
    port = int(os.environ.get("WATCH_PORT", "8765"))
    server = ThreadingHTTPServer(("0.0.0.0", port), make_handler(decider, token))
    print(f"decider: listening on {port} with {decider.engine.name}", file=sys.stderr)
    server.serve_forever()


if __name__ == "__main__":
    main()
