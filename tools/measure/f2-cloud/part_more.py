"""Reglas (FE-43), alertas (FE-44), series (CP-10), fotos (CP-21, FE-105), QR (FE-41), recomendaciones (FE-72), PV-07 cabeceras."""
import base64, struct, urllib.request, urllib.error, datetime as dt, zlib
import lib
from e2e_api import chk, C, ctx

B1 = "00000000-0000-4000-8000-00000000b001"


def _png():
    def ch(t, d):
        c = struct.pack(">I", len(d)) + t + d
        return c + struct.pack(">I", zlib.crc32(t + d) & 0xffffffff)
    return b"\x89PNG\r\n\x1a\n" + ch(b"IHDR", struct.pack(">IIBBBBB", 2, 2, 8, 2, 0, 0, 0)) + ch(b"IDAT", zlib.compress(b"\x00" + b"\xff\x00\x00" * 2 + b"\x00" + b"\x00\xff\x00" * 2)) + ch(b"tEXt", b"Comment\x00QA-metadata") + ch(b"IEND", b"")


def run():
    sid = ctx["sid"]; S = f"/api/v1/spaces/{sid}"
    # FE-43
    rule = {"source": "variable", "variable": "temperature", "operator": "above", "threshold_high": 30, "hold_seconds": 60, "hysteresis": 1, "severity": "medium", "enabled": True}
    c, j, *_ = C("user", "POST", S + "/alert-rules", rule); chk("FE-43", "user no crea reglas (403)", c == 403, c)
    c, j, *_ = C("operator", "POST", S + "/alert-rules", rule); chk("FE-43", "operador crea regla (umbral, permanencia, severidad)", c in (200, 201), (c, j and j.get("detail")))
    arid = (j or {}).get("alert_rule_id")
    c, j, *_ = C("operator", "POST", S + "/alert-rules", dict(rule, hold_seconds=-5)); chk("FE-43", "regla inválida rechazada", c in (400, 422), c)
    if arid:
        c, j, *_ = C("operator", "PATCH", S + f"/alert-rules/{arid}", {"enabled": False}); chk("FE-43", "PATCH regla (desactivar)", c == 200, (c, j and j.get("detail")))
    c, *_ = C("operator", "GET", f"/api/v1/spaces/{B1}/alert-rules"); chk("PV-07", "operador no lee reglas de espacio ajeno", c in (403, 404), c)
    # FE-44 (sin telemetría viva no hay alertas que reconocer)
    c, j, *_ = C("operator", "GET", S + "/alerts"); chk("FE-44", "lista de alertas del espacio (200)", c == 200, c)
    c, *_ = C("operator", "POST", S + "/alerts/00000000-0000-4000-8000-000000000999/ack"); chk("FE-44", "ack de alerta inexistente = 404", c == 404, c)
    c, *_ = C("user", "POST", S + "/alerts/00000000-0000-4000-8000-000000000999/ack"); chk("FE-44", "user no reconoce alertas (403)", c in (403, 404), c)
    # FE-40 / FE-72
    c, j, *_ = C("user", "GET", f"/api/v1/space-conditions"); chk("FE-40", "índice por espacio disponible (200)", c == 200, c)
    ctx["cond"] = [{k: v for k, v in x.items() if k != "variables"} for x in (j or {}).get("items", [])][:1]
    c, j, *_ = C("user", "GET", S + "/recommendations"); chk("FE-72", "recomendaciones con mensaje (sin datos: aviso explícito)", c == 200 and isinstance(j, list) and j, (c, j and j[0].get("code")))
    # CP-10
    now = dt.datetime.now(dt.timezone.utc); ok10 = []
    for nm, d in (("1h", dt.timedelta(hours=1)), ("1d", dt.timedelta(days=1)), ("30d", dt.timedelta(days=30)), ("365d", dt.timedelta(days=365))):
        f = (now - d).strftime("%Y-%m-%dT%H:%M:%SZ"); t = now.strftime("%Y-%m-%dT%H:%M:%SZ")
        c, j, *_ = C("user", "GET", f"/api/v1/spaces/{B1}/series?variable=temperature&from={f}&to={t}")
        n = len((j or {}).get("points", (j or {}).get("items", []))) if c == 200 else -1
        ok10.append((nm, c, n, (j or {}).get("granularity") if c == 200 else None))
    chk("CP-10", f"series 1h..1año <=500 puntos {ok10}", all(c == 200 and 0 <= n <= 500 for _, c, n, _ in ok10), ok10)
    # FE-105 / CP-21
    png = _png(); body = {"content_type": "image/png", "size_bytes": len(png), "alt_text": "Foto de prueba QA"}
    c, *_ = C("user", "POST", S + "/photo-uploads", body); chk("CP-21", "user no sube fotos (403)", c == 403, c)
    c, j, *_ = C("operator", "POST", S + "/photo-uploads", dict(body, content_type="image/gif")); chk("CP-21", "tipo no permitido rechazado", c in (400, 422), c)
    c, j, *_ = C("operator", "POST", S + "/photo-uploads", dict(body, size_bytes=50_000_000)); chk("CP-21", "tamaño excesivo rechazado", c in (400, 413, 422), c)
    c, j, *_ = C("operator", "POST", S + "/photo-uploads", body); chk("CP-21", "operador obtiene URL de subida", c in (200, 201), (c, j and list(j)))
    if c in (200, 201):
        url = j.get("upload_url") or j.get("url"); pid = j.get("space_photo_id")
        hdr = j.get("headers") or {"Content-Type": "image/png"}
        req = urllib.request.Request(url, data=png, method="PUT", headers=hdr)
        try:
            pc = urllib.request.urlopen(req, timeout=30).status
        except urllib.error.HTTPError as e:
            pc = e.code
        chk("CP-21", "PUT a la URL prefirmada de S3", pc in (200, 204), pc)
        c, j2, *_ = C("operator", "POST", S + f"/photos/{pid}/confirm"); chk("FE-105", "confirmar foto", c in (200, 201, 204), (c, j2 and j2.get("detail")))
        c, j3, *_ = C("user", "GET", S + "/photos"); items = j3 if isinstance(j3, list) else (j3 or {}).get("items", [])
        chk("FE-105", "usuario ve la galería", c == 200 and len(items) >= 1, (c, len(items)))
        if items:
            it = items[0]; ctx["photo_keys"] = list(it)
            u = it.get("url") or it.get("thumb_url") or it.get("thumbnail_url") or ""
            chk("FE-105", "URL firmada por la CDN (Signature/Expires/Key-Pair)", "Signature" in u and "Key-Pair-Id" in u, u.split("?")[0][-40:])
            try:
                r = urllib.request.urlopen(u, timeout=30); data = r.read(); ctype = r.headers.get("content-type")
                chk("FE-105", "la imagen firmada se descarga (200)", r.status == 200 and len(data) > 0, (r.status, ctype))
                chk("CP-21", "metadatos eliminados (sin chunk tEXt QA-metadata)", b"QA-metadata" not in data, len(data))
            except urllib.error.HTTPError as e:
                chk("FE-105", "la imagen firmada se descarga (200)", False, e.code)
            bare = u.split("?")[0]
            try:
                urllib.request.urlopen(bare, timeout=30); bc = 200
            except urllib.error.HTTPError as e:
                bc = e.code
            chk("PV-07(f)", "la misma URL sin firma se rechaza (403)", bc in (401, 403), bc)
    # FE-41 QR / página pública y PV-07 cabeceras
    c, j, h, t = C(None, "GET", "/"); H = {k.lower(): v for k, v in h.items()}
    need = ["strict-transport-security", "content-security-policy", "x-content-type-options", "referrer-policy", "permissions-policy", "cross-origin-opener-policy"]
    chk("PV-07(d)", "cabeceras de seguridad en la web", all(k in H for k in need), [k for k in need if k not in H])
    c, j, h, t = C(None, "GET", "/api/v1/spaces"); chk("PV-07(a)", "/spaces sin sesión = 401", c == 401, c)
    c, j, h, t = C("user", "POST", "/api/v1/spaces", {}, headers={"Origin": "https://evil.example"}); chk("PV-07(d)", "POST con Origin ajeno rechazado", c in (401, 403), c)
    c, j, h, t = C("user", "POST", "/api/v1/spaces", {}, headers={"X-CSRF-Token": "x"}); chk("PV-07(d)", "POST con CSRF inválido rechazado", c in (401, 403), c)
    c, j, h, t = C("user", "GET", "/api/v1/audit-logs"); chk("PV-07(a)", "user no lee auditoría (403/404)", c in (403, 404), c)
    c, j, h, t = C("operator", "GET", "/api/v1/costs"); chk("PV-07(a)", "operator no lee costos (403/404)", c in (403, 404), c)
    c, j, h, t = C("user", "GET", f"/api/v1/spaces/{B1}/reservations"); chk("PV-07(a)", "user no lista reservas del espacio (403)", c in (403, 404), c)
    c, j, h, t = C(None, "GET", "/api/v1/spaces/x", headers={"Origin": "https://d1g2zzruwt6jg.cloudfront.net"}); chk("PV-07(j)", "ruta autenticada no cacheada", "no-store" in H.get("cache-control", "") or "no-store" in {k.lower(): v for k, v in h.items()}.get("cache-control", ""), {k.lower(): v for k, v in h.items()}.get("cache-control"))
    # limpieza: archivar el espacio de prueba
    c, *_ = C("admin", "PATCH", S, {"status": "archived"}); chk("LIMPIEZA", "espacio QA archivado", c == 200, c)
