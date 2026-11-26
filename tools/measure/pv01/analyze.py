"""Análisis de PV-01: tabla de resultados (04 §4.2.3), p50/p95 por salto (Ecuación 4.1) y Figuras 4.2 y 4.3.

Entrada: carpetas de corrida con marks.csv, hops.json, browser.jsonl, api.csv, ntp.json, run.json y nodes.json.
Uso:  python tools/measure/pv01/analyze.py --cfg A DIR1 DIR2 DIR3 --cfg B DIR4 DIR5 DIR6 --out DIR [--label TEXTO]
Salida impresa <= 30 líneas; todo lo demás va a CSV y PNG. Semilla fija (stats.SEED). No ajusta criterios.
"""
from __future__ import annotations

import argparse
import csv
import json
import math
import sys
from calendar import timegm
from pathlib import Path
from time import strptime

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from measurelib import stats  # noqa: E402

LIMITS = {"edad": 150.0, "rnf03": 3.0, "rnf04": 5.0}
BUDGET = [("Lectura y agregación", 60.0), ("Espera hasta publicar", 57.0), ("Nodo→IoT→cola", 1.0), ("Núcleo→base", 1.0), ("Difusión", 0.0)]
HOP_NAMES = ["Lectura y agregación", "Espera hasta publicar", "Nodo→IoT→cola", "Núcleo→base", "Difusión"]


def ms(ts: str) -> int:
    return timegm(strptime(ts, "%Y-%m-%dT%H:%M:%SZ")) * 1000


def _csv(p: Path) -> list[dict]:
    return list(csv.DictReader(p.open(encoding="utf-8"))) if p.exists() else []


def _jsonl(p: Path) -> list[dict]:
    rows = []
    if p.exists():
        for line in p.read_text(encoding="utf-8").splitlines():
            try:
                rows.append(json.loads(line))
            except ValueError:
                pass
    return rows


def load_run(d: Path, idx: int) -> dict:
    run = json.loads((d / "run.json").read_text(encoding="utf-8"))
    ntp = json.loads((d / "ntp.json").read_text(encoding="utf-8")) if (d / "ntp.json").exists() else {}
    offs = [o["offset_ms"] for o in (ntp.get("before"), ntp.get("after")) if o and o.get("offset_ms") is not None]
    off = sum(offs) / len(offs) if offs else 0.0
    nodes = json.loads((d / "nodes.json").read_text(encoding="utf-8")) if (d / "nodes.json").exists() else {}
    marks = _csv(d / "marks.csv")
    node_spaces = {n.get("space_id") for n in nodes.get("nodes", []) if n.get("space_id")}
    hops = json.loads((d / "hops.json").read_text(encoding="utf-8")) if (d / "hops.json").exists() else []
    browser = _jsonl(d / "browser.jsonl")
    api = _csv(d / "api.csv")
    out = {"dir": d.name, "run": run, "offset_ms": off, "max_abs_offset_ms": max([abs(o) for o in offs], default=None),
           "ntp_ok": bool(offs), "idx": idx}

    # ventanas de reintento: del primer intento fallido al acuse final del mismo mensaje (RNF-01: sin reintento en curso)
    by_msg: dict[str, list[dict]] = {}
    for r in marks:
        by_msg.setdefault(r["msg_id"], []).append(r)
    windows = []
    for rows in by_msg.values():
        if len(rows) > 1 or any(r["ok"] == "0" for r in rows):
            windows.append((min(int(r["t_pub_ms"]) for r in rows), max(int(r["t_ack_ms"]) for r in rows)))
    ages_op, ages_all, blocks_op, blocks_all = [], [], [], []
    for b in browser:
        if b.get("type") != "age":
            continue
        if node_spaces and b.get("space_id") not in node_spaces:
            continue  # el navegador observa todos los espacios: solo cuentan los que tienen un nodo de la corrida
        t = b["t_ms"] + off
        age = (b["age_s"]) + off / 1000.0
        blk = idx * 10_000 + int(t // 60_000)
        ages_all.append(age); blocks_all.append(blk)
        if not any(w0 - 1000 <= b["t_ms"] <= w1 + 1000 for w0, w1 in windows):
            ages_op.append(age); blocks_op.append(blk)
    out.update(ages_op=ages_op, blocks_op=blocks_op, ages_all=ages_all, blocks_all=blocks_all, retry_windows=len(windows))

    # unión por salto: por traceparent (registros del núcleo) y, sin ellos, por (espacio, ts de lectura) en el navegador
    marks_by_trace: dict[str, dict[str, int]] = {}
    versions: dict[str, set[str]] = {}
    for h in hops:
        marks_by_trace.setdefault(h["trace"], {}).setdefault(h["hop"], h["t_ms"])
        if h["hop"] == "sse_send" and h.get("version") is not None:
            versions.setdefault(str(h["version"]), set()).add(h["trace"])
    first_state: dict[str, int] = {}
    seen_key: dict[tuple, int] = {}
    for b in browser:
        if b.get("type") != "state":
            continue
        t = int(b["t_ms"] + off)
        for tr in versions.get(str(b.get("version")), ()):
            first_state.setdefault(tr, t)
        for v in b["vars"]:
            seen_key.setdefault((b["space_id"], v["ts"]), t)
    space_of = {n["thing"]: n.get("space_id") for n in nodes.get("nodes", [])}
    hop_rows = {k: [] for k in ("agr", "pub", "iot", "nucleo", "dif", "nav", "rnf03", "proxy")}
    blk_h = {k: [] for k in hop_rows}
    seen_trace, done = 0, set()
    for r in marks:
        if r["kind"] != "readings" or r["ok"] != "1" or not r["reading_ts"] or r["msg_id"] in done:
            continue
        done.add(r["msg_id"])  # una fila por mensaje: el primer acuse (duplicados y reintentos no cuentan dos veces)
        ts, tp, tr = ms(r["reading_ts"]), int(r["t_pub_ms"]), r["trace"]
        blk = idx * 10_000 + int(tp // 60_000)
        hop_rows["agr"].append(60.0); blk_h["agr"].append(blk)                 # ventana de agregación: por diseño
        hop_rows["pub"].append((tp - (ts + 60_000)) / 1000); blk_h["pub"].append(blk)
        m = marks_by_trace.get(tr, {})
        if m:
            seen_trace += 1
        if "consumer_recv" in m:  # publicación del nodo -> recepción del consumidor: IoT Core, regla y cola
            hop_rows["iot"].append((m["consumer_recv"] - tp) / 1000); blk_h["iot"].append(blk)
        if "consumer_recv" in m and "commit" in m:
            hop_rows["nucleo"].append((m["commit"] - m["consumer_recv"]) / 1000); blk_h["nucleo"].append(blk)
        if "commit" in m and "sse_send" in m:
            hop_rows["dif"].append((m["sse_send"] - m["commit"]) / 1000); blk_h["dif"].append(blk)
        bt = first_state.get(tr)
        if bt is not None and "sse_send" in m:
            hop_rows["nav"].append((bt - m["sse_send"]) / 1000); blk_h["nav"].append(blk)
        if bt is not None and "ingest" in m:
            hop_rows["rnf03"].append((bt - m["ingest"]) / 1000); blk_h["rnf03"].append(blk)
        sp = space_of.get(r["node_id"])
        pk = seen_key.get((sp, r["reading_ts"])) if sp else None
        if pk is not None:
            hop_rows["proxy"].append((pk - int(r["t_ack_ms"])) / 1000); blk_h["proxy"].append(blk)
    out.update(hop_rows=hop_rows, hop_blocks=blk_h, traces_joined=seen_trace, readings=sum(r["kind"] == "readings" for r in marks))
    conv = [float(r["latency_s"]) for r in api if r["kind"] == "config" and r["latency_s"]]
    cmd = [float(r["latency_s"]) for r in api if r["kind"] == "command" and r["latency_s"]]
    out.update(conv=conv, cmd=cmd, n_put=sum(r["kind"] == "config" for r in api), n_post=sum(r["kind"] == "command" for r in api),
               put_ok=sum(r["kind"] == "config" and r["put_status"] == "202" for r in api),
               post_ok=sum(r["kind"] == "command" and r["put_status"] == "202" for r in api),
               timeouts=sum(r["final"] == "timeout" for r in api), expired=sum(r["final"] == "expired" for r in api))
    return out


def pool(runs: list[dict], key: str, bkey: str | None = None, sub: str | None = None):
    vals, blks = [], []
    for r in runs:
        if sub:
            vals += r[key][sub]; blks += r[bkey][sub]
        else:
            vals += r[key]; blks += r[bkey] if bkey else list(range(len(r[key])))
    return vals, blks


def fmt(s: dict, limit: float | None = None) -> str:
    if s["n"] == 0:
        return "sin datos (n=0)"
    txt = f"{s['p95']:.2f} [{s['p95_lo']:.2f}; {s['p95_hi']:.2f}] n={s['n']}"
    return txt + (f" ({s['flag']})" if s["flag"] else "")


def analyze(cfg_runs: dict[str, list[Path]], out: Path, label: str, proxy_ok: bool) -> dict:
    out.mkdir(parents=True, exist_ok=True)
    result, table, hop_csv = {}, [], []
    for cfg, dirs in cfg_runs.items():
        runs = [load_run(d, i) for i, d in enumerate(dirs)]
        dur = sum(r["run"].get("duration_s", 0) for r in runs)
        edad_op = stats.summarize(*pool(runs, "ages_op", "blocks_op"), dur)
        edad_all = stats.summarize(*pool(runs, "ages_all", "blocks_all"), dur)
        r03 = stats.summarize(*pool(runs, "hop_rows", "hop_blocks", "rnf03"), dur)
        proxy = stats.summarize(*pool(runs, "hop_rows", "hop_blocks", "proxy"), dur)
        conv_all = [x for r in runs for x in r["conv"] + r["cmd"]]
        rnf04 = stats.summarize(conv_all, None, dur)
        cfg_ver = {}
        for name, s, lim in (("edad", edad_op, LIMITS["edad"]), ("rnf03", r03, LIMITS["rnf03"]), ("rnf04", rnf04, LIMITS["rnf04"])):
            cfg_ver[name] = stats.verdict(s, lim)
        evaluables = [v for v in cfg_ver.values() if v != "sin datos"]
        if len(evaluables) < 3:
            overall = "no evaluable: " + ", ".join(k for k, v in cfg_ver.items() if v == "sin datos") + " sin datos"
            if "no cumple" in evaluables:
                overall = "no cumple (" + ", ".join(k for k, v in cfg_ver.items() if v == "no cumple") + "); " + overall
        else:
            overall = "cumple" if all(v == "cumple" for v in evaluables) else "no cumple"
        offs = [r["max_abs_offset_ms"] for r in runs if r["max_abs_offset_ms"] is not None]
        hops_p50 = {}
        for k, name in zip(("agr", "pub", "iot", "nucleo", "dif"), HOP_NAMES):
            s = stats.summarize(*pool(runs, "hop_rows", "hop_blocks", k), dur)
            hops_p50[name] = s
            hop_csv.append({"config": cfg, "salto": name, "n": s["n"], "p50": s["p50"], "p50_lo": s["p50_lo"], "p50_hi": s["p50_hi"],
                            "p95": s["p95"], "p95_lo": s["p95_lo"], "p95_hi": s["p95_hi"], "flag": s["flag"]})
        nav = stats.summarize(*pool(runs, "hop_rows", "hop_blocks", "nav"), dur)
        hop_csv.append({"config": cfg, "salto": "Navegador (sse_send→recepción)", "n": nav["n"], "p50": nav["p50"], "p50_lo": nav["p50_lo"],
                        "p50_hi": nav["p50_hi"], "p95": nav["p95"], "p95_lo": nav["p95_lo"], "p95_hi": nav["p95_hi"], "flag": nav["flag"]})
        durs = "/".join(f"{r['run'].get('duration_s', 0) / 60:.1f}" for r in runs)
        row = {"config": cfg, "corridas": len(runs), "duracion_min": durs, "edad_p95_operativa": fmt(edad_op), "edad_p95_global": fmt(edad_all),
               "alerta_p95": "pendiente (F2)", "ingesta_navegador_p95": fmt(r03) + ("" if r03["n"] else
               (f"; proxy publicación→navegador: {fmt(proxy)}" if proxy_ok and proxy["n"] else "")),
               "convergencia_p95": fmt(rnf04), "desfase_max_ms": f"{max(offs):.0f}" if offs else "sin NTP", "cumple": overall,
               "ordenes_confirmadas": f"{sum(len(r['cmd']) for r in runs)}/{sum(r['n_post'] for r in runs)}",
               "config_convergidas": f"{sum(len(r['conv']) for r in runs)}/{sum(r['n_put'] for r in runs)}",
               "ventanas_reintento": sum(r["retry_windows"] for r in runs),
               "lecturas_unidas_por_traza": f"{sum(r['traces_joined'] for r in runs)}/{sum(r['readings'] for r in runs)}"}
        table.append(row)
        result[cfg] = {"runs": runs, "edad_op": edad_op, "edad_all": edad_all, "hops": hops_p50, "row": row}
    cols = list(table[0])
    with (out / "pv01_tabla.csv").open("w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, cols); w.writeheader(); w.writerows(table)
    with (out / "pv01_por_salto.csv").open("w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, list(hop_csv[0])); w.writeheader(); w.writerows(hop_csv)
    head = ["Configuración", "Corridas", "Edad p95 (s) [IC 95 %]", "Alerta p95 (s)", "Ingesta→navegador p95 (s)", "Convergencia p95 (s)", "Desfase máx. (ms)", "¿Cumple?"]
    names = {"A": "60 s, Wi-Fi doméstico, 1 espacio", "B": "60 s + por cambio, 7 espacios"}
    md = [f"Rótulo: {label}", "", "| " + " | ".join(head) + " |", "|" + "---|" * len(head)]
    for r in table:
        md.append(f"| {names.get(r['config'], r['config'])} | {r['corridas']} (min: {r['duracion_min']}) | {r['edad_p95_operativa']}; global: {r['edad_p95_global']} | "
                  f"{r['alerta_p95']} | {r['ingesta_navegador_p95']} | {r['convergencia_p95']} | {r['desfase_max_ms']} | {r['cumple']} |")
    (out / "pv01_tabla.md").write_text("\n".join(md) + "\n", encoding="utf-8")
    figures(result, out, label)
    return result


def figures(result: dict, out: Path, label: str) -> None:
    try:
        import matplotlib
        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
        import numpy as np
    except ImportError:
        print("figuras omitidas: falta matplotlib")
        return
    cols = ["#4c78a8", "#f58518", "#54a24b", "#b279a2", "#e45756"]
    fig, ax = plt.subplots(figsize=(7, 4))
    bars = {"Presupuesto (D-05)": [v for _, v in BUDGET]}
    for cfg, res in result.items():
        bars[f"Medido {cfg}"] = [0.0 if math.isnan(res["hops"][n]["p50"]) else res["hops"][n]["p50"] for n in HOP_NAMES]
    labels = list(bars)
    bottom = np.zeros(len(labels))
    for j, name in enumerate(HOP_NAMES):
        vals = np.array([bars[k][j] for k in labels])
        ax.bar(labels, vals, bottom=bottom, label=name, color=cols[j])
        bottom += vals
    ax.set_ylabel("segundos (mediana por salto; presupuesto = p95 de diseño)")
    ax.set_title("Figura 4.2 · Presupuesto de latencia por salto (preliminar)")
    ax.legend(fontsize=7)
    fig.text(0.01, 0.01, label, fontsize=6)
    fig.tight_layout(rect=(0, 0.03, 1, 1)); fig.savefig(out / "fig4_2_presupuesto_por_salto.png", dpi=150); plt.close(fig)
    fig, ax = plt.subplots(figsize=(7, 4))
    for cfg, res in result.items():
        v = np.sort(np.array([x for r in res["runs"] for x in r["ages_op"]]))
        if v.size:
            ax.step(v, np.arange(1, v.size + 1) / v.size, where="post", label=f"{cfg} (n={v.size})")
    ax.axvline(150, color="red", ls="--", label="criterio RNF-01: 150 s")
    ax.set_xlabel("edad del dato mostrado (s)"); ax.set_ylabel("probabilidad acumulada")
    ax.set_title("Figura 4.3 · Distribución de la edad del dato (preliminar; antes/después de OC-01 pendiente)")
    ax.title.set_fontsize(8); ax.legend(fontsize=7)
    fig.text(0.01, 0.01, label, fontsize=6)
    fig.tight_layout(rect=(0, 0.03, 1, 1)); fig.savefig(out / "fig4_3_cdf_edad.png", dpi=150); plt.close(fig)


def main() -> int:
    argv, out, label, proxy, cfgs, cur = sys.argv[1:], None, "MEDIDO (nube prod, datos sintéticos, emulador a 1×, preliminar)", False, {}, None
    i = 0
    while i < len(argv):
        t = argv[i]
        if t == "--out":
            out = Path(argv[i + 1]); i += 1
        elif t == "--label":
            label = argv[i + 1]; i += 1
        elif t == "--proxy-ok":
            proxy = True
        elif t == "--cfg":
            cur = argv[i + 1]; cfgs[cur] = []; i += 1
        elif cur:
            cfgs[cur].append(Path(t))
        i += 1
    if out is None or not cfgs:
        raise SystemExit("uso: analyze.py --out DIR [--label T] [--proxy-ok] --cfg A d1 d2 d3 --cfg B d4 d5 d6")

    class a:  # noqa: N801  (misma interfaz que antes)
        pass
    a.out, a.label, a.proxy_ok = out, label, proxy
    res = analyze(cfgs, a.out, a.label, a.proxy_ok)
    print(f"{a.label}")
    for cfg, r in res.items():
        row = r["row"]
        print(f"[{cfg}] corridas={row['corridas']} min={row['duracion_min']} edad_op: {row['edad_p95_operativa']}")
        print(f"    global: {row['edad_p95_global']} | ingesta→navegador: {row['ingesta_navegador_p95']}")
        print(f"    convergencia/órdenes: {row['convergencia_p95']} (config {row['config_convergidas']}, órdenes {row['ordenes_confirmadas']})")
        print(f"    desfase máx: {row['desfase_max_ms']} ms | trazas unidas {row['lecturas_unidas_por_traza']} | cumple: {row['cumple']}")
    print(f"tabla: {a.out / 'pv01_tabla.md'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
