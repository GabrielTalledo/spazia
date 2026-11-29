"""PV-07 (f): URL prefirmadas de fotos del espacio y de reportes, alteradas, reutilizadas o vencidas.

Criterios fijados antes (04 PV-07 (f), ADR-0013): sin firma o con la firma, la clave o las cabeceras firmadas alteradas,
S3 responde 403; vencida (X-Amz-Date + X-Amz-Expires), 403; sin confirmar, la foto no aparece publicada; una URL de PUT
no sirve para GET. La reutilización antes del vencimiento se registra (el contrato dice «PUT único»).
Solo se imprimen códigos y duración; nunca la URL. Uso: python -X utf8 .../pv07f_presigned.py OUT.json"""
import json, os, re, sys, time, urllib.parse, urllib.request, urllib.error
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib  # noqa: E402

C = lib.call
B1 = "00000000-0000-4000-8000-00000000b001"; SP = f"/api/v1/spaces/{B1}"
R = []


def http(method, url, data=None, headers=None):
    req = urllib.request.Request(url, data=data, method=method, headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status
    except urllib.error.HTTPError as e:
        return e.code


def chk(what, ok, det):
    R.append({"what": what, "ok": bool(ok), "det": det}); print("OK   " if ok else "FALLA", what, "|", det, flush=True)


def tamper(url, key=None, drop=(), path_suffix=""):
    u = urllib.parse.urlsplit(url)
    q = [(k, v) for k, v in urllib.parse.parse_qsl(u.query, keep_blank_values=True) if k not in drop]
    if key:
        q = [(k, (v[:-4] + ("0000" if v[-4:] != "0000" else "1111")) if k == key else v) for k, v in q]
    return urllib.parse.urlunsplit((u.scheme, u.netloc, u.path + path_suffix, urllib.parse.urlencode(q), ""))


photo = None
data = b"\xff\xd8\xff\xe0" + b"\x00" * 2044
try:
    c, j, *_ = C("admin", "POST", f"{SP}/photo-uploads", {"content_type": "image/jpeg", "size_bytes": len(data), "alt_text": "Foto de verificación QA"})
    chk("admin pide subida (201)", c == 201, c)
    photo, url, hdr = j["space_photo_id"], j["upload_url"], j["upload_headers"]
    q = dict(urllib.parse.parse_qsl(urllib.parse.urlsplit(url).query))
    ttl = int(q["X-Amz-Expires"])
    chk("vigencia en minutos (≤ 900 s)", ttl <= 900, ttl)
    c = C("user", "POST", f"{SP}/photo-uploads", {"content_type": "image/jpeg", "size_bytes": 10, "alt_text": "x"})[0]
    chk("user no obtiene URL de subida (403)", c == 403, c)
    s = http("PUT", tamper(url, drop=("X-Amz-Signature",)), data, hdr); chk("sin firma 403", s in (400, 403), s)
    s = http("PUT", tamper(url, key="X-Amz-Signature"), data, hdr); chk("firma alterada 403", s == 403, s)
    s = http("PUT", tamper(url, path_suffix="x"), data, hdr); chk("clave de objeto alterada 403", s == 403, s)
    other = {k: ("image/png" if k.lower() == "content-type" else v) for k, v in hdr.items()}
    s = http("PUT", url, data, other); chk("tipo distinto del firmado 403", s == 403, s)
    s = http("PUT", url, data + b"\x00" * 100, hdr); chk("tamaño distinto del declarado 403", s in (400, 403), s)
    s = http("GET", url); chk("URL de PUT no sirve para GET (403)", s == 403, s)
    s1 = http("PUT", url, data, hdr); chk("subida legítima 200", s1 == 200, s1)
    s2 = http("PUT", url, data, hdr); R.append({"what": "reutilización antes de vencer (registro)", "det": s2}); print("reuso", s2)
    pub = C("user", "GET", f"{SP}")[1]
    chk("sin confirmar, la foto no aparece en la ficha del espacio", photo not in json.dumps(pub), C("user", "GET", SP)[0])
    # tamaño mayor que el declarado: la confirmación debe rechazarlo
    c, j2, *_ = C("admin", "POST", f"{SP}/photo-uploads", {"content_type": "image/jpeg", "size_bytes": len(data), "alt_text": "Foto QA tamaño"})
    if c == 201:
        http("PUT", j2["upload_url"], data + b"\x00" * 4096, j2["upload_headers"])
        cc, cj, *_ = C("admin", "POST", f"{SP}/photos/{j2['space_photo_id']}/confirm", {})
        chk("confirmar un objeto de tamaño distinto al declarado se rechaza (4xx)", 400 <= cc < 500, (cc, (cj or {}).get("code")))
        R.append({"what": "content-length entre las cabeceras firmadas", "det": "content-length" in q.get("X-Amz-SignedHeaders", "")})
        C("admin", "DELETE", f"{SP}/photos/{j2['space_photo_id']}")
    # reporte listo: URL de descarga
    for r in (C("admin", "GET", f"{SP}/reports?limit=20")[1] or {}).get("items", []):
        if r.get("status") != "ready":
            continue
        c, j, h, raw = C("admin", "GET", f"{SP}/reports/{r['report_id']}/download")
        loc = h.get("Location") or h.get("location") or ((j or {}).get("url") or (j or {}).get("download_url"))
        R.append({"what": "descarga de reporte", "det": {"http": c, "prefirmada": bool(loc and "X-Amz-" in loc)}})
        if loc and "X-Amz-" in loc:
            d = dict(urllib.parse.parse_qsl(urllib.parse.urlsplit(loc).query))
            chk("reporte: URL vence en ≤ 900 s", int(d["X-Amz-Expires"]) <= 900, int(d["X-Amz-Expires"]))
            s = http("GET", loc); chk("reporte: URL vigente 200", s == 200, s)
            s = http("GET", tamper(loc, key="X-Amz-Signature")); chk("reporte: firma alterada 403", s == 403, s)
            s = http("GET", tamper(loc, drop=("X-Amz-Signature",))); chk("reporte: sin firma 403", s in (400, 403), s)
        c = C("user", "GET", f"{SP}/reports/{r['report_id']}/download")[0]; chk("user no descarga el reporte (403)", c == 403, c)
        break
    wait = ttl + 15
    if wait <= 920:
        print("esperando vencimiento", wait, flush=True)
        t0 = time.time()
        while time.time() - t0 < wait:
            time.sleep(10)
        s = http("PUT", url, data, hdr); chk("URL de subida vencida 403", s == 403, {"http": s, "tras_s": wait})
finally:
    if photo:
        d = C("admin", "DELETE", f"{SP}/photos/{photo}")[0]
        R.append({"what": "limpieza foto pendiente", "det": d}); print("limpieza", d)
    json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
    print("TOTAL", sum(r.get("ok", False) for r in R), "/", sum("ok" in r for r in R))
