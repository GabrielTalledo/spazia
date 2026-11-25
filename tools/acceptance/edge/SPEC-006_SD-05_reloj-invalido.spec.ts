// SPEC-006 (D-05 L579, SD-05, DLT-018, INV-03, OC-01/X-05) · Hora válida antes de agregar; sellado en el borde del minuto.
// Escenario protegido (lo mantiene `qa`). Ejecución: node --experimental-strip-types --test tools/acceptance/edge/SPEC-006_SD-05_reloj-invalido.spec.ts
// Frontera S/R: S (reloj virtual con sincronía y deriva simuladas). NTP real: [NO VERIFICADO].
import { test } from "node:test";
import { runPython } from "./SPEC-006_edge-harness.spec.ts";

test("SPEC-006 SD-05 · sin hora válida no se encola ninguna lectura; se avisa time_unsynced; al recuperar no hay minutos con 0", () => {
  runPython(String.raw`
async def main():
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); clock.synced = False
    pub = RecPublisher(clock)
    agent, q, _ = new_agent(tmp, clock, pub)
    task = start(agent)
    await clock.advance(30 * 60)
    alive(task)
    queued = q.pending(100000)
    kinds_q = [tp.rsplit("/", 1)[-1] for (_, tp, _) in queued]
    chk("0 lecturas encoladas sin hora válida", "readings" not in kinds_q, sorted(set(kinds_q)), "sin readings")
    chk("0 ocupaciones encoladas sin hora válida", "occupancy" not in kinds_q, sorted(set(kinds_q)), "sin occupancy")
    chk("0 lecturas publicadas sin hora válida", not pub.of("readings"), len(pub.of("readings")), 0)
    codes = {p.get("code") for (_, p) in pub.of("event")} | {p.get("code") for (_, _, p) in queued if "code" in p}
    chk("se emite time_unsynced", "time_unsynced" in codes, sorted(c for c in codes if c), "time_unsynced")
    synced_at = clock.now()
    clock.synced = True
    await clock.advance(10 * 60)
    alive(task)
    ents = entries(pub)
    chk("al recuperar la hora vuelven las lecturas en 10 min", len(ents) >= 5, len(ents), ">= 5")
    early = [e[0] for e in ents if datetime.fromisoformat(e[0].replace("Z", "+00:00")) < synced_at.replace(second=0, microsecond=0)]
    chk("ningún minuto del tramo sin hora se fabricó", not early, early[:3], "ninguno anterior a la sincronía")
    bad = []
    for ts, vals, _, _ in ents:
        for name, v in vals.items():
            if v["n"] == 0 and (v["mean"] is not None or v["min"] is not None or v["max"] is not None):
                bad.append((ts, name, v))
            if v["n"] > 0 and v["mean"] == 0 and v["min"] == 0 and v["max"] == 0:
                bad.append((ts, name, v))
    chk("INV-03: sin muestras => nulos con n = 0, nunca 0", not bad, bad[:2], "nulos con n = 0")
    await stop(task); q.close()
run(main)
`);
});

test("SPEC-006 X-05 · con deriva de 7 s en cada espera, cada minuto se sella en su borde sin saltar ni repetir minutos", () => {
  runPython(String.raw`
async def main():
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); clock.lateness = 7.0
    pub = RecPublisher(clock)
    agent, q, _ = new_agent(tmp, clock, pub)
    task = start(agent)
    await clock.advance(90 * 60)
    alive(task)
    ents = entries(pub)
    stamps = [e[0] for e in ents]
    chk("hay lecturas", len(stamps) >= 60, len(stamps), ">= 60")
    chk("cada ts es inicio de minuto exacto", all(s.endswith(":00Z") for s in stamps), [s for s in stamps if not s.endswith(":00Z")][:3], ":00Z")
    chk("sin minutos repetidos", len(stamps) == len(set(stamps)), (len(stamps), len(set(stamps))), "únicos")
    parsed = sorted(datetime.fromisoformat(s.replace("Z", "+00:00")) for s in stamps)
    gaps = {int((b - a).total_seconds()) for a, b in zip(parsed, parsed[1:])}
    chk("minutos consecutivos, sin saltos por la deriva", gaps == {60}, sorted(gaps), [60])
    lag = []
    for t, tp, p in pub.log:
        if tp.endswith("/readings") and p["reason"] == "periodic":
            last = max(datetime.fromisoformat(e["ts"].replace("Z", "+00:00")) for e in p["readings"])
            lag.append((datetime.fromisoformat(p["sent_at"].replace("Z", "+00:00")) - last).total_seconds())
    chk("el minuto se sella a lo sumo 70 s después de abrirse (60 s + deriva), no acumula retraso", lag and max(lag) <= 70, max(lag) if lag else None, "<= 70")
    await stop(task); q.close()
run(main)
`);
});

test("SPEC-006 CP-04 (nodo) · X-06/X-07 · minuto sin muestras sale con nulos y n = 0; una excepción tras el sellado genera threshold_crossed", () => {
  runPython(String.raw`
async def main():
    from spazia_node.hal.simulated import SimulatedEnvironmentSensor
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); pub = RecPublisher(clock)
    sensor = SimulatedEnvironmentSensor(clock, 3, dropouts={"uv_index": {2, 3}})
    agent, q, _ = new_agent(tmp, clock, pub, ctl_kw={"sensor": sensor})
    task = start(agent)
    await clock.advance(8 * 60)
    alive(task)
    ents = entries(pub)
    nulls = [(ts, v["uv_index"]) for (ts, v, _, _) in ents if v.get("uv_index", {}).get("n") == 0]
    chk("el minuto sin muestras de uv_index se reporta (no se omite)", len(nulls) >= 1, len(nulls), ">= 1")
    chk("con n = 0 mean, min y max son nulos", all(x["mean"] is None and x["min"] is None and x["max"] is None for (_, x) in nulls), nulls[:2], "nulos")
    await stop(task); q.close()

    # Regla de umbral (alarms.offline_rules del Shadow): 6 muestras seguidas sobre 38 grados en medio de un minuto.
    class Spiking:
        def __init__(self): self.i = 0
        def read(self):
            self.i += 1
            hot = 31 <= self.i % 60 <= 36
            return {"temperature": 41.0 if hot else 25.0, "relative_humidity": 50.0, "uv_index": 3.0}
    clock = VirtualClock(); pub = RecPublisher(clock)
    agent, q, _ = new_agent(tempfile.mkdtemp(), clock, pub, ctl_kw={"sensor": Spiking()})
    desired = {"schema": "node-config/2", "version": 2, "alarms": {"offline_rules": [{"var": "temperature", "gte": 38}]}}
    await agent.handle_shadow_get({"state": {"desired": desired}})
    task = start(agent)
    await clock.advance(20 * 60)
    alive(task)
    ev = [p for (_, p) in pub.of("event") if p.get("code") == "threshold_crossed"]
    chk("hay threshold_crossed", len(ev) >= 1, len(ev), ">= 1")
    d = ev[0]["detail"] if ev else {}
    chk("detalle con variable, valor, umbral y dirección", d.get("variable") == "temperature" and d.get("threshold") == 38 and d.get("direction") == "above" and d.get("value", 0) >= 38, d, "temperature, 38, above")
    chk("el evento se entrega aunque el minuto ya estuviera sellado (no depende del minuto)", len(ev) <= 3, len(ev), "uno por cruce, no por muestra")
    await stop(task); q.close()
run(main)
`);
});
