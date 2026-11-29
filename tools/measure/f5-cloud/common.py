"""LOTE-F5-08 · apoyo común de la ventana única: llamadas con sesión SD-11, SQL en la instancia y registro de resultados.

Nunca imprime ni guarda sesiones, claves ni tokens. Cada corrida escribe su crudo JSON (`--out`) con una fila por comprobación.
Contexto compartido (identificadores sin secretos) en `$F5_DIR/context.json`; `F5_DIR` debe estar fuera del repositorio.
"""
import contextlib
import datetime as dt
import json
import os
import sys
import time
import traceback
import uuid
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path[:0] = [str(HERE.parent / "f2-cloud"), str(HERE.parent / "f4-cloud")]
import lib  # noqa: E402
import pv08_dbq  # noqa: E402
import sessions  # noqa: E402

ROOT = HERE.parents[2]
F5_DIR = Path(os.environ.get("F5_DIR") or (Path(os.environ.get("TEMP", "/tmp")) / "spazia-f5"))
F5_DIR.mkdir(parents=True, exist_ok=True)
if F5_DIR.resolve().is_relative_to(ROOT):
    raise SystemExit("F5_DIR debe estar fuera del repositorio")
CTX = F5_DIR / "context.json"
ROLES = ("user", "operator", "admin")
LIMA = dt.timezone(dt.timedelta(hours=-5))


def ctx(**new):
    data = json.loads(CTX.read_text(encoding="utf8")) if CTX.exists() else {}
    if new:
        data.update(new)
        CTX.write_text(json.dumps(data, indent=1), encoding="utf8")
    return data


@contextlib.contextmanager
def _lock(name="sessions", wait=240):
    path = F5_DIR / f"{name}.lock"
    end = time.time() + wait
    while True:
        try:
            os.close(os.open(path, os.O_CREAT | os.O_EXCL))
            break
        except FileExistsError:
            if time.time() > end or time.time() - path.stat().st_mtime > wait:
                path.unlink(missing_ok=True)
            time.sleep(2)
    try:
        yield
    finally:
        path.unlink(missing_ok=True)


def fresh(force=False):
    """Reemite las tres sesiones (TOTP reciente <= 10 min) si la última emisión tiene más de 8 min. Un solo emisor a la vez."""
    stamp = F5_DIR / "issued.stamp"
    with _lock():
        if force or not stamp.exists() or time.time() - stamp.stat().st_mtime > 480:
            sessions.reissue(roles=ROLES, admin_only=False)
            stamp.touch()
        lib._tokens.clear()


def call(role, method, path, body=None, headers=None):
    """(código, json, cabeceras, crudo). Ante 401, o 403 por TOTP vencido, relee o reemite la sesión una vez."""
    if not path.startswith(("/api/", "/auth/", "/sensorthings/")):
        path = "/api/v1" + path
    h = dict(headers or {})
    if method in ("POST", "PUT", "PATCH", "DELETE"):
        h.setdefault("Idempotency-Key", str(uuid.uuid4()))
    r = lib.call(role, method, path, body, headers=h)
    if role and (r[0] == 401 or (r[0] == 403 and "totp" in r[3].decode("utf8", "replace").lower())):
        lib._tokens.clear()
        r = lib.call(role, method, path, body, headers=h)
        if r[0] in (401, 403):
            fresh(force=True)
            r = lib.call(role, method, path, body, headers=h)
    return r


def sql(statement):
    status, out, err = pv08_dbq.run(statement)
    if status != "Success":
        raise RuntimeError(f"SQL {status}: {(err or out)[:300]}")
    return out


def scalar(query):
    rows = [x.strip() for x in sql(query).splitlines()]
    # salida tabular de psql: encabezado, guiones, valor
    for i, line in enumerate(rows):
        if line and set(line) <= {"-", "+"}:
            return rows[i + 1] if i + 1 < len(rows) else ""
    return rows[0] if rows else ""


def iso(when=None):
    return (when or dt.datetime.now(dt.UTC)).astimezone(dt.UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def at(days, hour, minute=0):
    """Instante de Lima: dentro de `days` días a la hora dada."""
    day = dt.datetime.now(LIMA).date() + dt.timedelta(days=days)
    return iso(dt.datetime.combine(day, dt.time(hour, minute), LIMA))


def day(days=0):
    return str(dt.datetime.now(LIMA).date() + dt.timedelta(days=days))


def wait(what, probe, timeout=120, every=5):
    end = time.time() + timeout
    last = None
    while time.time() < end:
        last = probe()
        if last:
            return last
        time.sleep(every)
    raise AssertionError(f"sin '{what}' en {timeout} s (último: {str(last)[:120]})")


class Run:
    def __init__(self, name, argv=None):
        argv = sys.argv[1:] if argv is None else argv
        self.only = {x for x in os.environ.get("ONLY", "").split(",") if x}
        self.out = Path(argv[argv.index("--out") + 1]) if "--out" in argv else F5_DIR / f"{name}.json"
        self.rows, self.name, self.t0 = [], name, time.time()

    def check(self, ids, what, ok, detail=""):
        row = {"ids": ids, "what": what, "ok": bool(ok), "det": str(detail)[:300], "t": iso()}
        self.rows.append(row)
        print("OK   " if ok else "FALLA", ids, what, "|", row["det"][:160], flush=True)
        self.save()
        return bool(ok)

    def expect(self, ids, what, response, codes=(200, 201, 202, 204)):
        codes = (codes,) if isinstance(codes, int) else codes
        self.check(ids, what, response[0] in codes, f"{response[0]} {json.dumps(response[1], ensure_ascii=False)[:220]}")
        if response[0] not in codes:
            raise AssertionError(f"{what}: {response[0]}")
        return response[1]

    def step(self, ids, fn):
        if self.only and not self.only & set(ids.split(",")):
            return
        try:
            fresh()
            fn(self, ids)
        except Exception as e:  # una comprobación rota no detiene las demás
            self.check(ids, f"{fn.__name__} interrumpida", False, f"{type(e).__name__} {e} {traceback.format_exc(limit=-1)[-120:]}")

    def save(self):
        self.out.parent.mkdir(parents=True, exist_ok=True)
        self.out.write_text(json.dumps({"harness": self.name, "base": lib.BASE, "rows": self.rows}, ensure_ascii=False, indent=1), encoding="utf8")

    def end(self):
        bad = [r for r in self.rows if not r["ok"]]
        self.save()
        print(f"== {self.name}: n={len(self.rows)} fallas={len(bad)} en {time.time() - self.t0:.0f} s · crudo {self.out}")
        sys.exit(1 if bad else 0)
