"""PV-03 tramo 2 (a traves de la CDN): modelo abierto de llegadas por escalon, mezcla de rutas de lectura con sesion SD-11 `user`.

Uso: python -X utf8 tools/measure/pv03/pv03_cdn.py --rates 1,5 --seconds 600 --out DIR
Las llegadas se programan a tasa fija sin esperar la respuesta (modelo abierto). Por escalon: p50/p95/p99 por ruta, errores,
codigos. Nunca imprime la sesion. El crudo (una fila por peticion) va a DIR/pv03_<tasa>.csv.
Limite: la regla general del WAF es 2000 peticiones/5 min por IP (6,7/s): por encima de ese ritmo se mediria el WAF, no la API."""
import argparse, csv, os, sys, threading, time, concurrent.futures as cf, statistics, random
import requests
sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "f2-cloud"))
import lib

S = "00000000-0000-4000-8000-00000000b001"
ROUTES = [("current", 40, f"/api/v1/spaces/{S}/current"),
          ("series", 30, f"/api/v1/spaces/{S}/series?variable=temperature&granularity=hour&from=2026-11-26T00:00:00Z&to=2026-11-27T00:00:00Z"),
          ("availability", 20, f"/api/v1/spaces/{S}/availability?date=2026-11-28"),
          ("reservations", 10, "/api/v1/me/reservations")]
tl = threading.local()

def sess():
    if not hasattr(tl, "s"):
        t = lib.token("user"); s = requests.Session()
        s.headers.update({"Accept": "application/json", "Cookie": f"__Host-session={t['session']}"}); tl.s = s
    return tl.s

def one(name, path, rows):
    t0 = time.perf_counter()
    try:
        r = sess().get(lib.BASE + path, timeout=30); code = r.status_code; r.content
    except Exception as e:
        code = 0
    rows.append((name, code, (time.perf_counter() - t0) * 1000, time.time()))

def pct(v, p):
    v = sorted(v); return v[min(len(v) - 1, int(round(p / 100 * (len(v) - 1))))] if v else float("nan")

def step(rate, secs, out):
    rows = []; rnd = random.Random(7); names = [r for r in ROUTES]; w = [r[1] for r in ROUTES]
    ex = cf.ThreadPoolExecutor(max_workers=max(8, int(rate * 6)))
    t0 = time.perf_counter(); n = int(rate * secs); fut = []
    for i in range(n):
        d = t0 + i / rate - time.perf_counter()
        if d > 0: time.sleep(d)
        nm, _, p = rnd.choices(names, w)[0]
        fut.append(ex.submit(one, nm, p, rows))
    cf.wait(fut); ex.shutdown()
    with open(os.path.join(out, f"pv03_{rate}.csv"), "w", newline="") as f:
        csv.writer(f).writerows([("route", "code", "ms", "t")] + [(a, b, round(c, 1), round(d, 2)) for a, b, c, d in rows])
    err = sum(1 for r in rows if r[1] != 200)
    print(f"ESCALON {rate}/s n={len(rows)} errores={err} ({100*err/len(rows):.2f} %) codigos={sorted(set(r[1] for r in rows))}")
    for nm in [r[0] for r in ROUTES] + ["TODAS"]:
        v = [r[2] for r in rows if (nm == "TODAS" or r[0] == nm) and r[1] == 200]
        if v: print(f"  {nm:13s} n={len(v):5d} p50={pct(v,50):6.0f} p95={pct(v,95):6.0f} p99={pct(v,99):6.0f} ms")
    sys.stdout.flush()

if __name__ == "__main__":
    ap = argparse.ArgumentParser(); ap.add_argument("--rates", default="1,5"); ap.add_argument("--seconds", type=int, default=600); ap.add_argument("--out", required=True)
    a = ap.parse_args(); os.makedirs(a.out, exist_ok=True)
    print("inicio", time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()))
    for r in a.rates.split(","): step(float(r) if "." in r else int(r), a.seconds, a.out)
    print("fin", time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()))
