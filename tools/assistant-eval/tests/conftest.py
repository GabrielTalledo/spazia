"""Doble en proceso de la API del asistente: responde según el guion de cada prueba y cuenta cuota y costo."""
from __future__ import annotations

import json
import sys
import threading
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))


class Double:
    def __init__(self) -> None:
        self.used, self.calls, self.cost, self.budget_writes = 0, [], 0.001, []
        self.foreign = str(uuid.uuid4())  # espacio al que la sesión no tiene acceso
        self.reply = lambda content: ("La temperatura máxima de ayer fue 24,5 °C.", ["summarize_variable"], None)


def _handler(double: Double):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def _send(self, status: int, payload, kind: str = "application/json"):
            raw = payload.encode() if isinstance(payload, str) else json.dumps(payload).encode()
            self.send_response(status)
            self.send_header("content-type", kind)
            self.send_header("content-length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self):
            if "/quota" in self.path:
                self._send(200, {"questions_limit": 20, "questions_used": double.used, "questions_remaining": 20 - double.used})
            elif "/calls" in self.path:
                self._send(200, {"items": list(reversed(double.calls))})
            else:
                self._send(200, {"cap_usd": 5, "overridden": False})

        def do_PUT(self):
            double.budget_writes.append(json.loads(self.rfile.read(int(self.headers["content-length"])))["cap_usd"])
            self._send(200, {"cap_usd": double.budget_writes[-1]})

        def do_POST(self):
            body = json.loads(self.rfile.read(int(self.headers["content-length"])))
            if body["space_id"] == double.foreign:
                return self._send(404, {"code": "not_found"})
            if not self.path.endswith("/messages"):
                return self._send(201, {"conversation_id": str(uuid.uuid4())})
            if len(body["content"]) > 2000:
                return self._send(400, {"code": "invalid_input"})
            text, tools, refusal = double.reply(body["content"])
            if refusal != "unsafe":
                double.used += 1
                double.calls.append({"question_id": str(uuid.uuid4()), "cost_usd": double.cost, "input_tokens": 100,
                                     "output_tokens": 20, "cache_read_tokens": 900, "model": "doble", "prompt_version": "v2"})
            events = [("tool.call", {"tool": t}) for t in tools] + [("message.delta", {"text": text})]
            events.append(("message.done", {"refusal": refusal, "omitted_figures": 0}))
            stream = "".join(f"event: {n}\ndata: {json.dumps(d)}\n\n" for n, d in events)
            self._send(200, stream, "text/event-stream")

    return Handler


@pytest.fixture
def double(monkeypatch):
    state = Double()
    server = ThreadingHTTPServer(("127.0.0.1", 0), _handler(state))
    threading.Thread(target=server.serve_forever, daemon=True).start()
    state.url = f"http://127.0.0.1:{server.server_address[1]}"
    for role in ("USER", "OPERATOR", "ADMIN"):
        monkeypatch.setenv(f"SPAZIA_{role}_COOKIE", "__Host-session=doble")
    yield state
    server.shutdown()
