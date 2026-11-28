"""Cliente de ejemplo de la API pública de Spazia y verificador de webhooks (SPEC-022 R3, R11).

Solo usa la biblioteca estándar para que se pueda leer y copiar sin instalar nada.
"""

import base64
import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.request

TOLERANCE_S = 300


def get(path: str) -> dict:
    """Consulta una ruta de /api/public/v1 con la clave en la cabecera y respeta la cuota."""
    request = urllib.request.Request(
        os.environ["SPAZIA_URL"].rstrip("/") + "/api/public/v1" + path,
        headers={"X-Api-Key": os.environ["SPAZIA_API_KEY"], "Accept": "application/json"},
    )
    try:
        with urllib.request.urlopen(request, None, 10) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        if error.code == 429:
            wait = int(error.headers.get("Retry-After", "60"))
            print(f"Cuota agotada; reintenta en {wait} s", file=sys.stderr)
        raise


def verify_webhook(secret: str, headers: dict, body: bytes, now: float | None = None) -> bool:
    """Devuelve True si la firma coincide y la marca de tiempo está dentro de la tolerancia."""
    # Los nombres de cabecera HTTP no distinguen mayúsculas y cada servidor los entrega a su manera.
    received = {name.lower(): value for name, value in headers.items()}
    timestamp = received.get("webhook-timestamp", "")
    signature = received.get("webhook-signature", "")
    if not timestamp.isdigit() or abs((now or time.time()) - int(timestamp)) > TOLERANCE_S:
        return False
    digest = hmac.new(secret.encode(), timestamp.encode() + b"." + body, hashlib.sha256).digest()
    expected = "v1," + base64.b64encode(digest).decode()
    return hmac.compare_digest(expected, signature)


if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "current":
        print(json.dumps(get(f"/spaces/{sys.argv[2]}/current"), indent=2, ensure_ascii=False))
    else:
        print("Uso: python client.py current <space_id>", file=sys.stderr)
        sys.exit(2)
