// SPEC-006 R32 · INV-08, D-07, DLT-016 · Órdenes del lado del nodo: a lo sumo una ejecución, nunca tras expires_at.
// Escenario protegido (lo mantiene `qa`); lado del nodo de F-06_orden-reenvio-x3.
// Ejecución: node --experimental-strip-types --test tools/acceptance/edge/SPEC-006_R32_orden-reenvio-x3-nodo.spec.ts
// Frontera S/R: S. [NO VERIFICADO]: exclusiva concurrente (failed/busy) sin un gancho de aceptación; la cubren las pruebas de dev-edge.
import { test } from "node:test";
import { runPython } from "./SPEC-006_edge-harness.spec.ts";

const HEAD = String.raw`
import json as _json
CMD_ID = "0193a5c1-2f4e-7b10-8a55-0c9d3e7f1a42"

def command(clock, command_id=CMD_ID, attempt=1, valid_s=60, ctype="play_sound", params=None):
    return _json.dumps({
        "v": 1, "command_id": command_id, "type": ctype,
        "issued_at": (clock.now()).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "expires_at": (clock.now() + timedelta(seconds=valid_s)).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "attempt": attempt, "params": params if params is not None else {"pattern": "alert", "repetitions": 2},
    }).encode("utf-8")

def acks(pub, command_id=CMD_ID):
    return [p for (_, p) in pub.of("ack") if p["command_id"] == command_id]
`;

test("SPEC-006 R32 · la misma orden 3 veces, con reinicio del agente entre envíos: 1 ejecución y 3 acuses finales iguales", () => {
  runPython(HEAD + String.raw`
async def main():
    from spazia_node.hal.simulated import SimulatedBuzzer
    from spazia_node.queue import OutboxQueue
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); pub = RecPublisher(clock); buzzer = SimulatedBuzzer()
    agent, q, _ = new_agent(tmp, clock, pub, ctl_kw={"buzzer": buzzer})
    task = start(agent)
    await clock.advance(5)
    per_delivery = []
    for attempt in (1, 2, 3):
        before = len(acks(pub))
        await agent.handle_command(command(clock, attempt=attempt))
        await clock.advance(20)
        alive(task)
        per_delivery.append(acks(pub)[before:])
        if attempt < 3:                                   # el agente se reinicia entre envíos
            await stop(task); q.close()
            agent, q, _ = new_agent(tmp, clock, pub, ctl_kw={"buzzer": buzzer})
            task = start(agent)
            await clock.advance(5)
    chk("la orden se ejecutó una sola vez (2 pitidos, no 6)", buzzer.beeps == 2, buzzer.beeps, 2)
    finals = [[a for a in d if a["state"] in ("succeeded", "failed", "expired")] for d in per_delivery]
    chk("cada envío recibe exactamente un acuse final", [len(f) for f in finals] == [1, 1, 1], [len(f) for f in finals], [1, 1, 1])
    if all(finals):
        chk("los tres acuses finales son succeeded", {f[0]["state"] for f in finals} == {"succeeded"}, [f[0]["state"] for f in finals], "succeeded")
        chk("el resultado reenviado es el guardado (mismo code y detail)", len({(f[0]["code"], f[0]["detail"]) for f in finals}) == 1, [(f[0]["code"], f[0]["detail"]) for f in finals])
        chk("cada acuse lleva su propio msg_id", len({f[0]["msg_id"] for f in finals}) == 3, [f[0]["msg_id"] for f in finals], "3 distintos")
        chk("el acuse reporta el intento recibido", [f[0]["attempt"] for f in finals] == [1, 2, 3], [f[0]["attempt"] for f in finals], [1, 2, 3])
    chk("los reenvíos no repiten received/executing", all(a["state"] in ("succeeded", "failed", "expired") for d in per_delivery[1:] for a in d), [[a["state"] for a in d] for d in per_delivery], None)
    order = [a["state"] for a in per_delivery[0]]
    rank = {"received": 0, "executing": 1, "succeeded": 2, "failed": 2, "expired": 2}
    chk("estados monótonos en el primer envío", [rank[s] for s in order] == sorted(rank[s] for s in order), order, "received -> executing -> final")
    val = validators(); errs = [list(val("ack").iter_errors(a))[:1] for d in per_delivery for a in d]
    chk("los acuses validan contra el esquema ack", not any(errs), [e for e in errs if e][:2], 0)
    await stop(task); q.close()
run(main)
`);
});

test("SPEC-006 R32 · INV-08 · una orden vencida se descarta con acuse expired y no se ejecuta", () => {
  runPython(HEAD + String.raw`
async def main():
    from spazia_node.hal.simulated import SimulatedBuzzer
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); pub = RecPublisher(clock); buzzer = SimulatedBuzzer()
    agent, q, _ = new_agent(tmp, clock, pub, ctl_kw={"buzzer": buzzer})
    task = start(agent)
    await clock.advance(5)
    raw = command(clock, command_id="0193a5c1-2f4e-7b10-8a55-0c9d3e7f1a43", valid_s=30)
    await clock.advance(31)                                  # llega después de expires_at
    await agent.handle_command(raw)
    await clock.advance(10)
    alive(task)
    a = acks(pub, "0193a5c1-2f4e-7b10-8a55-0c9d3e7f1a43")
    chk("no se ejecuta", buzzer.beeps == 0, buzzer.beeps, 0)
    chk("acuse final expired", [x["state"] for x in a][-1:] == ["expired"], [x["state"] for x in a], "expired")
    chk("nunca pasó por executing", "executing" not in [x["state"] for x in a], [x["state"] for x in a], "sin executing")
    # Una orden vigente distinta sí se ejecuta (el descarte no bloquea al nodo).
    await agent.handle_command(command(clock, command_id="0193a5c1-2f4e-7b10-8a55-0c9d3e7f1a44"))
    await clock.advance(10)
    chk("una vigente posterior se ejecuta", buzzer.beeps == 2, buzzer.beeps, 2)
    await stop(task); q.close()
run(main)
`);
});
