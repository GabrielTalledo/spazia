// SPEC-006 R29 · INV-01, RNF-07, D-06 · Cola local ante un corte de enlace. Escenario protegido (lo mantiene `qa`).
// Ejecución: node --experimental-strip-types --test tools/acceptance/edge/SPEC-006_R29_cola-local-corte.spec.ts
// Frontera S/R: S (reloj virtual, publicador doble). Con enlace real: [NO VERIFICADO] hasta LOTE-F1-08.
import { test } from "node:test";
import { runPython } from "./SPEC-006_edge-harness.spec.ts";

test("SPEC-006 R29 · corte de 26 h: todo lo encolado se entrega tras reconectar, sin superar 5 msg/s y con reinicio a mitad del vaciado", () => {
  runPython(String.raw`
async def main():
    from spazia_node.config import NodeConfig
    from spazia_node.queue import OutboxQueue
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); pub = RecPublisher(clock); pub.up = False
    agent, q, _ = new_agent(tmp, clock, pub, NodeConfig(queue_high=1500))
    task = start(agent)
    await clock.advance(26 * 3600)
    alive(task)
    pend = q.pending(10_000_000)
    ids = {p["msg_id"] for (_, _, p) in pend}
    chk("durante el corte no hay publicaciones con acuse", len(pub.log) == 0, len(pub.log), 0)
    chk("la cola retiene lo producido en 26 h (>= 1500 mensajes)", len(ids) >= 1500, len(ids), ">= 1500")
    pub.up = True
    await clock.advance(120)                      # vaciado parcial
    first_phase = len(pub.log)
    chk("al volver el enlace empieza a entregar", first_phase > 0, first_phase, "> 0")
    chk("el vaciado no terminó aún (hay reinicio a mitad)", first_phase < len(ids), (first_phase, len(ids)))
    await stop(task); q.close()                   # corte del proceso con cola a medias
    agent2, q2, _ = new_agent(tmp, clock, pub, NodeConfig(queue_high=1500))
    task = start(agent2)
    await clock.advance(3 * 3600)
    alive(task)
    delivered = {p["msg_id"] for (_, _, p) in pub.log if "msg_id" in p}  # el Shadow no lleva sobre
    missing = ids - delivered
    chk("100 % de lo encolado durante el corte se entregó (con reinicio en medio)", not missing, len(missing), 0)
    chk("la cola quedó vacía salvo lo recién producido (<= 10)", q2.depth() <= 10, q2.depth(), "<= 10")
    peak = max_per_second([t for (t, _, _) in pub.log])
    chk("nunca más de 5 mensajes por segundo (umbral de cuarentena de R27)", peak <= 5, peak, "<= 5")
    codes = {p.get("code") for (_, p) in pub.of("event")}
    chk("se emitió queue_high y se entregó", "queue_high" in codes, sorted(c for c in codes if c), "queue_high")
    chk("hay lecturas con razón backfill entregadas tras el corte",
        any(p["reason"] == "backfill" for (_, p) in pub.of("readings")), None, "reason = backfill")
    await stop(task); q2.close()
run(main)
`);
});

test("SPEC-006 R29 · INV-01 · tras 8 días de corte solo se entrega lo de los últimos 7 días", () => {
  runPython(String.raw`
async def main():
    from datetime import timedelta
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); pub = RecPublisher(clock); pub.up = False
    agent, q, _ = new_agent(tmp, clock, pub)
    task = start(agent)
    await clock.advance(8 * 86400)
    alive(task)
    reconnect = clock.now()
    pub.up = True
    await clock.advance(6 * 3600)
    alive(task)
    cut = reconnect - timedelta(days=7)
    old = [e[0] for e in entries(pub) if datetime.fromisoformat(e[0].replace("Z", "+00:00")) < cut - timedelta(minutes=10)]
    chk("no se entrega nada de más de 7 días", not old, old[:3], "ningún minuto anterior a reconexión - 7 d")
    have = {e[0] for e in entries(pub)}
    t = cut + timedelta(hours=2)
    need = []
    while t < reconnect - timedelta(minutes=2):
        need.append(t.strftime("%Y-%m-%dT%H:%M:00Z")); t += timedelta(minutes=1)
    lost = [m for m in need if m not in have]
    chk("todo minuto cerrado de los últimos 7 días (menos 2 h de margen) se entregó", not lost, (len(lost), lost[:3]), 0)
    await stop(task); q.close()
run(main)
`, 900_000);
});
