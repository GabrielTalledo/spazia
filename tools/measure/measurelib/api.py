"""Cliente HTTP del núcleo para los arneses: cookie de sesión, Origin y X-CSRF-Token. Nunca imprime la cookie."""
from __future__ import annotations

import json
import os
import time
import urllib.error
import urllib.request


def cookie_from_file(path: str) -> str:
    """Lee el archivo de sesión local (cookie completa, valor suelto o JSON con cookie/token). Nunca imprime ni registra."""
    raw = open(path, encoding="utf-8").read().strip()
    try:
        doc = json.loads(raw)
        raw = str(doc.get("cookie") or doc.get("token") or doc.get("session") or "") if isinstance(doc, dict) else raw
    except ValueError:
        pass
    raw = raw.strip().strip('"')
    if raw.lower().startswith("cookie:"):
        raw = raw[7:].strip()
    return raw if "=" in raw else f"__Host-session={raw}"


class Api:
    def __init__(self, base: str, cookie_env: str, origin: str | None = None, csrf: str | None = None) -> None:
        self.base = base.rstrip("/")
        self._cookie = os.environ.get(cookie_env, "")          # «__Host-session=<valor>»; se lee del entorno
        file_env = cookie_env.replace("_COOKIE", "_SESSION")   # SPAZIA_ADMIN_SESSION / SPAZIA_USER_SESSION: ruta de un archivo local
        if not self._cookie and os.environ.get(file_env):
            self._cookie = cookie_from_file(os.environ[file_env])
        self.origin = origin or os.environ.get("SPAZIA_ALLOWED_ORIGIN", self.base)  # por defecto el origen de SPAZIA_BASE_URL
        self.csrf = csrf or os.environ.get("SPAZIA_CSRF_TOKEN", "measure")

    def request(self, method: str, path: str, body=None, timeout: float = 15.0) -> dict:
        headers = {"accept": "application/json"}
        if self._cookie:
            headers["cookie"] = self._cookie
        if method != "GET":
            headers["origin"], headers["x-csrf-token"] = self.origin, self.csrf
        data = None
        if body is not None:
            headers["content-type"] = "application/json"
            data = json.dumps(body).encode()
        req = urllib.request.Request(self.base + path, data=data, headers=headers, method=method)
        t0 = time.time()
        try:
            with urllib.request.urlopen(req, timeout=timeout) as r:
                status, raw = r.status, r.read()
        except urllib.error.HTTPError as e:
            status, raw = e.code, e.read()
        except (urllib.error.URLError, TimeoutError, OSError) as e:
            return {"status": 0, "body": None, "t_ms": int(t0 * 1000), "rtt_ms": (time.time() - t0) * 1000, "error": type(e).__name__}
        try:
            parsed = json.loads(raw) if raw else None
        except ValueError:
            parsed = None
        return {"status": status, "body": parsed, "t_ms": int(t0 * 1000), "rtt_ms": (time.time() - t0) * 1000}
