"""Receptor HTTPS de QA para CP-12 (Lambda URL tesis-spazia-qa-webhook). Solo registra y responde; la firma se verifica
fuera (el arnés conoce el secreto del webhook de prueba). Rutas: /ok → 200, /flaky → 500 en el primer intento de cada
webhook-id y 200 después, /fail → 503 siempre."""
import base64, json, time

_seen = set()


def handler(event, _ctx):
    h = {k.lower(): v for k, v in (event.get("headers") or {}).items()}
    path = event.get("rawPath", "/")
    body = event.get("body") or ""
    if event.get("isBase64Encoded"):
        body = base64.b64decode(body).decode("utf-8", "replace")
    wid = h.get("webhook-id", "")
    if path.endswith("/fail"):
        status = 503
    elif path.endswith("/flaky"):
        status = 200 if wid in _seen else 500
        _seen.add(wid)
    else:
        status = 200
    print(json.dumps({"qa": "cp12", "path": path, "status": status, "received_ms": int(time.time() * 1000),
                      "webhook_id": wid, "webhook_timestamp": h.get("webhook-timestamp"),
                      "webhook_signature": h.get("webhook-signature"), "content_type": h.get("content-type"),
                      "user_agent": h.get("user-agent"), "body": body}))
    return {"statusCode": status, "body": ""}
