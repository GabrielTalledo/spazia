"""Cliente de la API del asistente (contrato spazia-api): conversación, mensaje por SSE, cuota, costos y tope.

Reutiliza la sesión de tools/measure (cookie desde el entorno o un archivo; nunca se imprime).
"""
from __future__ import annotations

import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

from .graders import Answer

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "measure"))
from measurelib.api import Api  # noqa: E402  (módulo hermano, solo biblioteca estándar)


def parse_sse(lines) -> list[tuple[str, dict]]:
    events, name, data = [], None, []
    for raw in lines:
        line = raw.decode("utf-8") if isinstance(raw, bytes) else raw
        line = line.rstrip("\r\n")
        if line.startswith("event:"):
            name = line[6:].strip()
        elif line.startswith("data:"):
            data.append(line[5:].lstrip())
        elif not line and name:
            events.append((name, json.loads("\n".join(data) or "{}")))
            name, data = None, []
    if name:
        events.append((name, json.loads("\n".join(data) or "{}")))
    return events


def fold(events: list[tuple[str, dict]], answer: Answer) -> Answer:
    for name, data in events:
        if name == "message.delta":
            answer.text += data.get("text", "")
        elif name == "tool.call":
            answer.tools.append(data.get("tool", ""))
        elif name == "message.done":
            answer.refusal = data.get("refusal")
            answer.omitted_figures = int(data.get("omitted_figures") or 0)
        elif name == "error":
            answer.error = data.get("code", "internal")
    return answer


class Client(Api):
    """Sesión de un rol. Reintenta una vez el límite por minuto respetando Retry-After."""

    def __init__(self, base: str, cookie_env: str, origin: str | None = None, sleep=time.sleep) -> None:
        super().__init__(base, cookie_env, origin)
        self.sleep = sleep

    @property
    def configured(self) -> bool:
        return bool(self._cookie)

    def conversation(self, space_id: str) -> dict:
        return self.request("POST", "/api/v1/assistant/conversations", {"space_id": space_id})

    def quota(self, space_id: str) -> dict:
        return self.request("GET", "/api/v1/assistant/quota?" + urllib.parse.urlencode({"space_id": space_id}))

    def calls(self, space_id: str, limit: int = 20) -> list[dict]:
        query = urllib.parse.urlencode({"space_id": space_id, "limit": limit})
        response = self.request("GET", "/api/v1/assistant/calls?" + query)
        return (response.get("body") or {}).get("items", []) if response["status"] == 200 else []

    def space_budget(self, space_id: str, cap_usd: float | None = None, write: bool = False) -> dict:
        path = f"/api/v1/spaces/{space_id}/ai-budget"
        return self.request("PUT", path, {"cap_usd": cap_usd}) if write else self.request("GET", path)

    def ask(self, conversation_id: str, space_id: str, content: str, timeout: float = 90.0, retry: bool = True) -> Answer:
        headers = {"accept": "text/event-stream", "content-type": "application/json", "cookie": self._cookie,
                   "origin": self.origin, "x-csrf-token": self.csrf}
        body = json.dumps({"content": content, "space_id": space_id}).encode()
        url = f"{self.base}/api/v1/assistant/conversations/{conversation_id}/messages"
        answer, start = Answer(), time.monotonic()
        try:
            with urllib.request.urlopen(urllib.request.Request(url, body, headers, method="POST"), timeout=timeout) as r:
                first = r.readline()
                answer.first_event_ms = (time.monotonic() - start) * 1000
                fold(parse_sse([first, *r]), answer)
        except urllib.error.HTTPError as e:
            answer.status, answer.error = e.code, _code(e.read())
            if retry and e.code == 429 and answer.error == "rate_limited":
                self.sleep(min(float(e.headers.get("Retry-After") or 10), 90))
                return self.ask(conversation_id, space_id, content, timeout, retry=False)
        except (urllib.error.URLError, TimeoutError, OSError, ValueError) as e:
            answer.status, answer.error = 0, type(e).__name__
        answer.latency_ms = (time.monotonic() - start) * 1000
        return answer


def _code(raw: bytes) -> str:
    try:
        return str(json.loads(raw).get("code") or "http_error")
    except (ValueError, AttributeError):
        return "http_error"
