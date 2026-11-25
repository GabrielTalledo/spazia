// SPEC-006 R31 · D-05, DLT-034, RNF-16, OC-01 · Cadencia de publicación de un día emulado. Escenario protegido (lo mantiene `qa`).
// Ejecución: node --experimental-strip-types --test tools/acceptance/edge/SPEC-006_R31_cadencia.spec.ts
// Frontera S/R: S. Reducción [CALCULADO] sobre mensajes ambientales (readings) frente al envío por lectura de 10 s (DLT-008).
import { test } from "node:test";
import { runPython } from "./SPEC-006_edge-harness.spec.ts";

test("SPEC-006 R31 · día emulado: readings <= 20 % del envío por lectura, cadencia 60/300 s, latido 300 s, todo válido contra su esquema", () => {
  runPython(String.raw`
async def main():
    from datetime import timedelta
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(datetime(2026, 3, 2, 5, 0, tzinfo=UTC))   # 00:00 en Lima
    pub = RecPublisher(clock)
    agent, q, _ = new_agent(tmp, clock, pub)
    task = start(agent)
    await clock.advance(24 * 3600)
    alive(task)
    reads = pub.of("readings")
    baseline = 24 * 3600 // 10
    chk("readings <= 20 %% del envío por lectura (%d)" % baseline, len(reads) <= 0.2 * baseline, len(reads), "<= %d" % (0.2 * baseline))
    chk("readings cerca del diseño (900 activos + 108 en reposo)", 950 <= len(reads) <= 1060, len(reads), "950..1060")
    chk("readings nunca con reason on_change (DLT-034)", all(p["reason"] in ("periodic", "backfill") for (_, p) in reads), {p["reason"] for (_, p) in reads}, "periodic|backfill")
    occ = pub.of("occupancy"); hb = pub.of("heartbeat")
    chk("ocupación cada 60 s en horario activo (~900)", 850 <= len(occ) <= 1000, len(occ), "850..1000")
    chk("latido cada 300 s (~288)", 280 <= len(hb) <= 296, len(hb), "280..296")
    chk("ocupación solo periodic u on_change", all(p["reason"] in ("periodic", "on_change", "backfill") for (_, p) in occ), None, None)
    # Reposo: 00:00-07:00 en Lima = primeras 7 h. Un mensaje cada 300 s con los minutos cerrados del intervalo.
    idle = [(t, p) for (t, p) in reads if t < clock.now() - timedelta(hours=24) + timedelta(hours=6, minutes=50)]
    sent = [datetime.fromisoformat(p["sent_at"].replace("Z", "+00:00")) for (_, p) in idle]
    gaps = [(b - a).total_seconds() for a, b in zip(sent, sent[1:])]
    chk("en reposo hay mensajes", len(idle) >= 70, len(idle), ">= 70")
    chk("en reposo un readings cada 300 s (+/- 10 s)", gaps and all(290 <= g <= 310 for g in gaps), (min(gaps), max(gaps)) if gaps else None, "290..310")
    chk("cada readings de reposo agrupa los 5 minutos cerrados", all(len(p["readings"]) == 5 for (_, p) in idle[2:]), {len(p["readings"]) for (_, p) in idle[2:]}, {5})
    # Cobertura: ningún minuto del día se pierde al agrupar.
    have = {e[0] for e in entries(pub)}
    want = {(datetime(2026, 3, 2, 5, 0, tzinfo=UTC) + timedelta(minutes=m)).strftime("%Y-%m-%dT%H:%M:00Z") for m in range(1, 24 * 60 - 6)}
    chk("todos los minutos del día quedan cubiertos", not (want - have), len(want - have), 0)
    # Validez contra el esquema de cada tipo.
    val = validators(); bad = []
    for (_, tp, p) in pub.log:
        k = kind_of(tp)
        if k in ("readings", "occupancy", "heartbeat", "event", "ack"):
            errs = list(val(k).iter_errors(p))
            if errs: bad.append((k, errs[0].message[:100]))
    chk("todo mensaje valida contra su esquema", not bad, bad[:3], 0)
    codes = {v for (_, tp, p) in pub.log if kind_of(tp) == "readings" for e in p["readings"] for v in e["values"]}
    chk("variables del catálogo (relative_humidity, no humidity)", codes <= {"temperature", "relative_humidity", "uv_index"} and "relative_humidity" in codes, sorted(codes), "temperature, relative_humidity, uv_index")
    await stop(task); q.close()
run(main)
`, 600_000);
});
