// SPEC-006 R34 · D-06, D-07, D-28, RNF-15 · Shadow config: capabilities y mount, configuración inválida rechazada, persistencia.
// Escenario protegido (lo mantiene `qa`). Ejecución: node --experimental-strip-types --test tools/acceptance/edge/SPEC-006_R34_shadow-capacidades.spec.ts
// Frontera S/R: S (dobles). El Shadow real de IoT Core: [NO VERIFICADO] hasta LOTE-F1-08; CPU/RSS: PV-09 y la medición del lote (EV).
import { test } from "node:test";
import { runPython } from "./SPEC-006_edge-harness.spec.ts";

const HEAD = String.raw`
def reported(pub):
    out = []
    for (_, tp, p) in pub.log:
        if tp == "$aws/things/spazia-node-01/shadow/name/config/update":
            r = p["state"]["reported"]
            out.append(r)
    return out

def desired_doc(version, every_s):
    return {"schema": "node-config/2", "version": version, "publishing": {"every_s": every_s, "idle_every_s": 300},
            "schedule": {"active": "07:00-22:00", "tz": "America/Lima"},
            "variables": ["temperature", "relative_humidity", "uv_index"]}

def gaps_readings(pub, since):
    ts = [datetime.fromisoformat(p["sent_at"].replace("Z", "+00:00")) for (t, p) in pub.of("readings") if t >= since and p["reason"] == "periodic"]
    return [round((b - a).total_seconds()) for a, b in zip(ts, ts[1:])]
`;

test("SPEC-006 R34 · el Shadow reporta capabilities (de los controladores presentes) y mount, validado contra shadow-reported", () => {
  runPython(HEAD + String.raw`
async def main():
    from spazia_node.config import NodeConfig
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); pub = RecPublisher(clock)
    cfg = NodeConfig(mount={"sensor_head": {"location": "facade", "distance_m": 20}})
    agent, q, _ = new_agent(tmp, clock, pub, cfg)
    task = start(agent)
    await clock.advance(10)
    await agent.handle_shadow_get({"state": {"desired": desired_doc(7, 60)}})
    await clock.advance(10)
    alive(task)
    reps = reported(pub)
    chk("el nodo reporta su estado al Shadow", len(reps) >= 1, len(reps), ">= 1")
    r = reps[-1] if reps else {}
    errs = list(validators()("shadow-reported").iter_errors(r)) if r else ["sin reporte"]
    chk("el reporte valida contra shadow-reported/1", not errs, str(errs[:1])[:200], 0)
    chk("config_version reportada = 7", r.get("config_version") == 7, r.get("config_version"), 7)
    caps = r.get("capabilities", {})
    chk("capabilities.variables = las del sensor presente", set(caps.get("variables", [])) == {"temperature", "relative_humidity", "uv_index"}, caps.get("variables"), "temperature, relative_humidity, uv_index")
    chk("capabilities.modules informa módulos con booleanos", caps.get("modules") and all(isinstance(v, bool) for v in caps["modules"].values()), caps.get("modules"), "módulo -> bool")
    chk("mount refleja sensor en fachada a 20 m (D-28)", r.get("mount", {}).get("sensor_head") == {"location": "facade", "distance_m": 20}, r.get("mount"), "facade, 20 m")
    await stop(task); q.close()
run(main)
`);
});

test("SPEC-006 R34 · una configuración inválida no se aplica y se reporta el error; la válida persiste tras reiniciar el agente", () => {
  runPython(HEAD + String.raw`
async def main():
    from spazia_node.config import NodeConfig
    tmp = tempfile.mkdtemp(); sd = Path(tmp) / "state"
    clock = VirtualClock(); pub = RecPublisher(clock)
    agent, q, _ = new_agent(tmp, clock, pub, state_dir=sd)
    task = start(agent)
    await clock.advance(10)
    await agent.handle_shadow_get({"state": {"desired": desired_doc(8, 120)}})
    t1 = clock.now()
    await clock.advance(30 * 60)
    alive(task)
    g = gaps_readings(pub, t1)
    chk("la configuración válida se aplica: readings cada 120 s", g and set(g[1:]) == {120}, sorted(set(g)), [120])
    chk("los mensajes llevan config_version 8", all(p["config_version"] == 8 for (t, p) in pub.of("readings") if t > t1 + timedelta(seconds=130)), None, 8)
    junk = [f.name for f in sd.rglob("*") if f.suffix in (".tmp", ".part", ".new")]
    chk("persistencia atómica: sin temporales huérfanos", not junk, junk, [])
    n_rep = len(reported(pub))
    bad = desired_doc(9, 5)                                    # every_s < 30: viola node-config/2
    await agent.handle_shadow_get({"state": {"desired": bad}})
    await clock.advance(30)
    r = reported(pub)[-1]
    chk("el documento inválido no se aplica (config_version sigue en 8)", r.get("config_version") == 8, r.get("config_version"), 8)
    chk("se reporta el error de configuración", isinstance(r.get("config_error"), str) and r["config_error"], r.get("config_error"), "texto no vacío")
    chk("se reportó tras recibirlo", len(reported(pub)) > n_rep, (n_rep, len(reported(pub))), "más reportes")
    await stop(task); q.close()
    # Reinicio con una configuración local por defecto: debe recuperar la persistida (8, 120 s).
    clock2 = VirtualClock(clock.now()); pub2 = RecPublisher(clock2)
    agent2, q2, _ = new_agent(tmp, clock2, pub2, NodeConfig(), state_dir=sd)
    task = start(agent2)
    t2 = clock2.now()
    await clock2.advance(30 * 60)
    alive(task)
    g2 = gaps_readings(pub2, t2)
    chk("tras reiniciar sigue con 120 s", g2 and set(g2[1:]) == {120}, sorted(set(g2)), [120])
    rr = reported(pub2)
    chk("tras reiniciar reporta config_version 8", rr and rr[-1].get("config_version") == 8, rr[-1].get("config_version") if rr else None, 8)
    await stop(task); q2.close()
run(main)
`);
});
