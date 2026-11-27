"""CP de F3 observables por API contra prod (sesiones SD-11; nunca imprime sesiones). Salida resumida.
Uso: python -X utf8 tools/measure/f2-cloud/f3_cp.py OUT.json

Criterios fijados contra los maestros ANTES de medir (no se ajustan para que pasen):
- CP-09 (RF-15, 02 §6: «resultado igual a un cálculo de referencia con datos sintéticos»; INV-03: sin dato el valor es nulo):
  IND-01 (máximo diario del IUV) e IND-03 (media diaria de temperatura) de la API == referencia recalculada desde las lecturas
  por minuto de la serie (día en la zona del espacio, America/Lima), tolerancia 1e-3; un día sin ninguna lectura => value null (nunca 0).
- CP-24 (RF-23/FE-48, 02: «encabezados documentados; sumas iguales a la fuente»): export CSV y xlsx (hora) == serie por hora fila a fila
  (ts, variable, unidad, mean, min, max, n), mismas filas y misma suma de n; el rol user no exporta (FE-48 es O, A => 403).
- CP-27 (RF-26/FE-112, 02: «búsqueda por identificador de correlación, de mensaje o de orden»; operador solo sus espacios):
  la búsqueda por correlation_id devuelve solo registros con ese id (y 0 con un id inexistente); idem por msg_id; el operador
  asignado a un solo espacio solo ve registros de ese espacio (ninguno sin espacio); user 403.
- CP-29 (FE-94: «exportación de mis datos en un archivo; borrado verificable»): export con download=true es JSON adjunto con el perfil
  del propio usuario, sin ningún identificador ni correo de los otros dos roles, y deja fila de auditoría. El borrado (DELETE /me)
  destruiría la sesión de prueba y no hay otra cuenta con sesión: queda [NO VERIFICADO] en la nube."""
import json, sys, time, csv, io, re, zipfile, uuid, datetime as dt
import xml.etree.ElementTree as ET

import lib
R = []
def chk(cp, what, ok, det=""):
    R.append({"cp": cp, "what": what, "ok": bool(ok), "det": str(det)[:240]}); print(("OK  " if ok else "FALLA"), cp, what, "|", str(det)[:160])
S = "00000000-0000-4000-8000-00000000b001"
C = lib.call
Z = dt.timezone(dt.timedelta(hours=-5))  # America/Lima: UTC-5 sin horario de verano
VARS = ("temperature", "relative_humidity", "uv_index")
def iso(d): return d.strftime("%Y-%m-%dT%H:%M:%SZ")
def series(var, gran, a, b):
    c, j, *_ = C("user", "GET", f"/api/v1/spaces/{S}/series?variable={var}&granularity={gran}&from={iso(a)}&to={iso(b)}")
    return (j or {}).get("points", []) if c == 200 else None

# ---------------- CP-09
today = dt.datetime.now(Z).date()
for ind in ("IND-01", "IND-03"):
    days = [today - dt.timedelta(days=k) for k in range(1, 4)] + [today - dt.timedelta(days=30)]
    f = iso(dt.datetime.combine(days[-1], dt.time(), Z).astimezone(dt.timezone.utc)); t = iso(dt.datetime.combine(today + dt.timedelta(days=1), dt.time(), Z).astimezone(dt.timezone.utc))
    c, j, *_ = C("user", "GET", f"/api/v1/spaces/{S}/indicators?indicator_code={ind}&from={f}&to={t}")
    byday = {x["day"]: x for x in (j or [])} if c == 200 else {}
    var = "uv_index" if ind == "IND-01" else "temperature"
    for d in sorted(days):
        d0 = dt.datetime.combine(d, dt.time(), Z).astimezone(dt.timezone.utc); pts = []
        for k in range(3):
            p = series(var, "minute", d0 + dt.timedelta(hours=8 * k), d0 + dt.timedelta(hours=8 * (k + 1))); pts += p or []
        have = [p for p in pts if p.get("mean") is not None]
        got = byday.get(d.isoformat())
        if got is None: chk("CP-09", f"{ind} {d}: dia presente en la respuesta", False, c); continue
        if not have: chk("CP-09", f"{ind} {d}: sin lecturas => value null (nunca 0)", got["value"] is None, got["value"]); continue
        ref = max(p["max"] for p in have) if ind == "IND-01" else sum(p["mean"] for p in have) / len(have)
        chk("CP-09", f"{ind} {d}: API == referencia por minuto ({len(have)} min)", got["value"] is not None and abs(got["value"] - ref) <= 1e-3, f"api={got['value']} ref={round(ref, 5)}")
    chk("CP-09", f"{ind}: completitud siempre en [0,1]", c == 200 and all(0 <= x["completeness"] <= 1 for x in j), c)

# ---------------- CP-24
a = dt.datetime(2026, 11, 26, 0, tzinfo=dt.timezone.utc); b = dt.datetime(2026, 11, 27, 12, tzinfo=dt.timezone.utc)
q = f"/api/v1/spaces/{S}/export?dataset=readings&granularity=hour&from={iso(a)}&to={iso(b)}"
c, *_ = C("user", "GET", q + "&format=csv"); chk("CP-24", "user no exporta (403)", c == 403, c)
src = {}
for v in VARS:
    for p in series(v, "hour", a, b) or []:
        if p.get("mean") is not None: src[(p["ts"], v)] = p
chk("CP-24", "la serie fuente tiene filas", len(src) > 0, len(src))
def compare(tag, rows):
    got = {(r[0], r[1]): r for r in rows}
    chk("CP-24", f"{tag}: mismas filas que la fuente", set(got) == set(src), f"export={len(got)} fuente={len(src)}")
    bad = 0
    for k, p in src.items():
        r = got.get(k)
        if not r or abs(float(r[3]) - p["mean"]) > 1e-4 * max(1, abs(p["mean"])) or abs(float(r[4]) - p["min"]) > 1e-6 or abs(float(r[5]) - p["max"]) > 1e-6 or int(float(r[6])) != p["n"]: bad += 1
    chk("CP-24", f"{tag}: mean/min/max/n iguales fila a fila", bad == 0, f"{bad} distintas")
    chk("CP-24", f"{tag}: suma de n igual a la fuente", sum(int(float(r[6])) for r in got.values()) == sum(p["n"] for p in src.values()), "")
c, j, h, t = C("admin", "GET", q + "&format=csv")
chk("CP-24", "admin exporta CSV (200, text/csv)", c == 200 and "csv" in h.get("Content-Type", ""), (c, h.get("Content-Type")))
if c == 200:
    rows = list(csv.reader(io.StringIO(t.decode("utf-8-sig")))); chk("CP-24", "encabezado documentado ts,variable,unit,mean,min,max,n", rows[0] == ["ts", "variable", "unit", "mean", "min", "max", "n"], rows[0]); compare("CSV", rows[1:])
c, j, h, t = C("admin", "GET", q + "&format=xlsx")
chk("CP-24", "admin exporta xlsx (200)", c == 200 and t[:2] == b"PK", (c, h.get("Content-Type")))
if c == 200 and t[:2] == b"PK":
    z = zipfile.ZipFile(io.BytesIO(t)); ns = {"m": "http://schemas.openxmlformats.org/spreadsheetml/2006/main"}
    ss = [("".join(x.itertext())) for x in ET.fromstring(z.read("xl/sharedStrings.xml")).findall("m:si", ns)] if "xl/sharedStrings.xml" in z.namelist() else []
    rows = []
    for r in ET.fromstring(z.read("xl/worksheets/sheet1.xml")).iter("{%s}row" % ns["m"]):
        cells = []
        for cl in r.findall("m:c", ns):
            v = cl.find("m:v", ns); i = cl.find("m:is", ns)
            cells.append(ss[int(v.text)] if cl.get("t") == "s" else ("".join(i.itertext()) if i is not None else (v.text if v is not None else "")))
        rows.append(cells)
    chk("CP-24", "xlsx: encabezado igual al del CSV", rows[0][:7] == ["ts", "variable", "unit", "mean", "min", "max", "n"], rows[0][:7]); compare("xlsx", [r for r in rows[1:] if len(r) >= 7])

# ---------------- CP-27
c, j, *_ = C("admin", "GET", "/api/v1/app-logs?limit=200"); items = (j or {}).get("items", [])
withc = [x for x in items if x.get("correlation_id")]
if withc:
    cid = withc[0]["correlation_id"]; c, j, *_ = C("admin", "GET", f"/api/v1/app-logs?correlation_id={cid}&limit=50"); r = (j or {}).get("items", [])
    chk("CP-27", "búsqueda por correlation_id existente: >=1 y todos con ese id", c == 200 and r and all(x["correlation_id"] == cid for x in r), (c, len(r)))
else: chk("CP-27", "hay registros con correlation_id para buscar", False, len(items))
c, j, *_ = C("admin", "GET", f"/api/v1/app-logs?correlation_id={uuid.uuid4().hex}&limit=50"); chk("CP-27", "correlation_id inexistente: 0 registros", c == 200 and (j or {}).get("items") == [], c)
withm = [x for x in items if x.get("msg_id")]
if withm:
    mid = withm[0]["msg_id"]; c, j, *_ = C("admin", "GET", f"/api/v1/app-logs?msg_id={mid}&limit=50"); r = (j or {}).get("items", [])
    chk("CP-27", "búsqueda por msg_id: todos con ese msg_id", c == 200 and r and all(x["msg_id"] == mid for x in r), (c, len(r)))
else: chk("CP-27", "hay registros con msg_id para buscar", False, len(items))
c, *_ = C("user", "GET", "/api/v1/app-logs?limit=5"); chk("CP-27", "user no consulta app-logs (403)", c == 403, c)
op = C("operator", "GET", "/api/v1/me")[1]["user_id"]
LS = next((x["space_id"] for x in items if x.get("space_id")), None)  # un espacio que tenga registros propios (si no, la prueba de alcance seria vacia)
chk("CP-27", "existe al menos un registro con espacio para probar el alcance", LS is not None, LS and LS[-4:])
c, *_ = C("admin", "PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": [LS or S]}); chk("CP-27", "(preparación) admin asigna al operador solo a ese espacio", c in (200, 204), c)
try:
    c, j, *_ = C("operator", "GET", "/api/v1/app-logs?limit=200"); r = (j or {}).get("items", [])
    chk("CP-27", "operador (un solo espacio) ve >=1 registro y solo de ese espacio, ninguno sin espacio", c == 200 and len(r) >= 1 and all(x.get("space_id") == LS for x in r), (c, len(r), sorted({str(x.get("space_id"))[-4:] for x in r})))
    c2, j2, *_ = C("admin", "GET", "/api/v1/app-logs?limit=200"); ra = (j2 or {}).get("items", [])
    chk("CP-27", "admin ve más registros que el operador (el alcance filtra)", len(ra) > len(r), (len(ra), len(r)))
finally:
    c, *_ = C("admin", "PUT", f"/api/v1/users/{op}/space-assignments", {"space_ids": []}); chk("CP-27", "(limpieza) asignación del operador revertida a ninguna", c in (200, 204), c)

# ---------------- CP-29
me = C("user", "GET", "/api/v1/me")[1]; ids = [C(r, "GET", "/api/v1/me")[1] for r in ("admin", "operator")]
c, j, h, t = C("user", "GET", "/api/v1/me/data-export?download=true")
chk("CP-29", "descarga: 200 JSON adjunto mis-datos.json", c == 200 and "json" in h.get("Content-Type", "") and "mis-datos.json" in h.get("Content-Disposition", ""), (c, h.get("Content-Type")))
if c == 200:
    txt = t.decode("utf8", "ignore"); doc = json.loads(txt)
    chk("CP-29", "el perfil del archivo es el del propio usuario (correo y rol)", any(p.get("role") == "user" for p in doc.get("profile", [])) and len(doc.get("profile", [])) == 1, len(doc.get("profile", [])))
    chk("CP-29", "ningún identificador ni correo de admin u operador en el archivo", not any(x["user_id"] in txt or x["email"] in txt for x in ids), "")
    c, j, *_ = C("admin", "GET", "/api/v1/audit-logs?limit=50"); acts = [x.get("action") for x in (j or {}).get("items", [])]
    chk("CP-29", "queda fila de auditoría de la exportación", any("export" in str(a) or "privacy" in str(a) for a in acts), sorted({str(a) for a in acts})[:8])
json.dump(R, open(sys.argv[1], "w", encoding="utf8"), ensure_ascii=False, indent=1)
print("RESUMEN", sum(r["ok"] for r in R), "/", len(R))
