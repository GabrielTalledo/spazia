// FE-62 · Diagnósticos de la sesión en el nodo emulado (SPEC-030 R10, R11; ADR-0025; INV-06, INV-07, INV-08).
// Escenario protegido: lo escribe y mantiene `qa`. Sin contenedores. Compuerta: ACCEPT_F5=FE-62 (o all). Presupuesto: ≤ 3 min.
// Costura de prueba exigida (anunciada en el análisis del lote): el atributo `agent.log_source`, invocable
// `(service, lines, level) -> [{"ts": datetime UTC, "level": str, "message": str}]`, se lee al ejecutar diag_tail_logs.
// Frontera S/R: S (simulado).
import { test } from "node:test";
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { runPython, EDGE } from "../edge/SPEC-006_edge-harness.spec.ts";
import { gateClosed } from "./SPEC-030_n4-support.spec.ts";

const SKIP = gateClosed("FE-62");

const HEAD = String.raw`
import json as _json, re, uuid as _uuid
NODE = "spazia-node-01"
SID = "7f0c2a4e-9d1b-4c36-8a21-3b5e0f9d6c11"
FINAL = ("succeeded", "failed", "expired")
TYPES = {"diag_system_status": {}, "diag_service_status": {"service": "agent"}, "diag_network": {}, "diag_queue_status": {},
         "diag_tail_logs": {"service": "agent", "lines": 100, "level": "warning"}, "diag_sensor_read": {"variable": "temperature"}, "diag_clock": {}}
_n = [0]

def z(t):
    return t.strftime("%Y-%m-%dT%H:%M:%SZ")

def command(clock, ctype, params=None, session_in=1500, session=True, valid_s=60, command_id=None):
    _n[0] += 1
    p = dict(params or {})
    if session:
        p.update({"session_id": SID, "session_expires_at": z(clock.now() + timedelta(seconds=session_in))})
    return {"v": 1, "command_id": command_id or "0193a5c1-2f4e-7b10-8a55-%012x" % (0xf62000 + _n[0]), "type": ctype,
            "issued_at": z(clock.now() + timedelta(seconds=min(valid_s - 60, 0))), "expires_at": z(clock.now() + timedelta(seconds=valid_s)),
            "attempt": 1, "params": p}

async def deliver(agent, clock, pub, cmd, node=NODE):
    before = len(pub.of("ack"))
    t = asyncio.create_task(agent.handle_message(f"tesis-spazia/test/v1/{node}/commands", _json.dumps(cmd).encode()))
    for _ in range(40):
        await clock.advance(1)
        mine = [p for (_, p) in pub.of("ack")[before:] if p["command_id"] == cmd["command_id"]]
        if t.done() and (node != NODE or any(a["state"] in FINAL for a in mine)):
            break
    if t.done():
        t.result()
    else:
        t.cancel()
    return [p for (_, p) in pub.of("ack")[before:] if p["command_id"] == cmd["command_id"]]

def final(acks):
    f = [a for a in acks if a["state"] in FINAL]
    return (f[-1]["state"], f[-1]["code"]) if f else (None, None)

def ran(acks):
    return any(a["state"] == "succeeded" or "result" in a for a in acks)

class Logs:
    def __init__(self, clock, lines):
        self.clock, self.lines, self.calls = clock, lines, []
    def __call__(self, service, lines, level):
        self.calls.append((service, lines, level))
        return [{"ts": self.clock.now() - timedelta(seconds=i), "level": "error", "message": m} for i, m in enumerate(self.lines[:lines])]

async def boot():
    tmp = tempfile.mkdtemp()
    clock = VirtualClock(); pub = RecPublisher(clock)
    agent, q, ctl = new_agent(tmp, clock, pub)
    task = start(agent)
    await clock.advance(5)
    return agent, q, clock, pub, task
`;

test("FE-62 · R11, INV-07 · los siete diagnósticos responden un resultado tipado, ≤ 8 KiB y sin direcciones", { skip: SKIP }, () => {
  runPython(HEAD + String.raw`
async def main():
    agent, q, clock, pub, task = await boot()
    val = validators()
    agent.log_source = Logs(clock, ["enlace caido con el broker"])
    for ctype, params in TYPES.items():
        acks = await deliver(agent, clock, pub, command(clock, ctype, params))
        alive(task)
        chk(f"{ctype}: termina succeeded", final(acks)[0] == "succeeded", final(acks), "succeeded")
        bad = [e.message[:160] for a in acks for e in list(val("ack").iter_errors(a))[:1]]
        chk(f"{ctype}: acuses válidos contra ack.v1", not bad, bad, [])
        res = next((a["result"] for a in acks if "result" in a), None)
        chk(f"{ctype}: el acuse final trae resultado", res is not None, acks[-1:] if acks else acks, "result")
        if res is None:
            continue
        chk(f"{ctype}: el resultado es del tipo pedido", res.get("type") == ctype, res.get("type"), ctype)
        err = [e.message[:160] for e in list(val("diagnostic-result").iter_errors(res))[:2]]
        chk(f"{ctype}: válido contra diagnostic-result.v1", not err, err, [])
        wire = _json.dumps(res, separators=(",", ":"), ensure_ascii=False)
        chk(f"{ctype}: ≤ 8192 bytes", len(wire.encode()) <= 8192, len(wire.encode()), "<= 8192")
        chk(f"{ctype}: sin direcciones IPv4", not re.search(r"\b(\d{1,3}\.){3}\d{1,3}\b", wire), wire[:200], "sin IP")
        if ctype == "diag_sensor_read" and err == []:
            chk("lectura de la variable pedida", res["data"]["variable"] == "temperature", res["data"], "temperature")
    await stop(task); q.close()
run(main)
`);
});

test("FE-62 · R11 · los registros salen con secretos y direcciones internas enmascarados y recortados a 8 KiB", { skip: SKIP }, () => {
  runPython(HEAD + String.raw`
async def main():
    agent, q, clock, pub, task = await boot()
    val = validators()
    secrets = {"clave": "Zq7" + "Hunter2Valor", "token": "tk" + "9f8e7d6c5b4a39281706", "aws": "AK" + "IA" + "QWERTYUIOP123456",
               "bearer": "eyJ" + "hbGciOiJIUzI1NiJ9abcdef", "pem": "MIIEvQIBADAN" + "BgkqhkiG9w0BAQ"}
    ips = ["192.168." + "40.17", "10." + "20.30.40", "172.16." + "5.9"]
    dash = "-" * 5
    special = [f"fallo al conectar password={secrets['clave']}", f"reintento token={secrets['token']}",
               f"credencial {secrets['aws']} rechazada", f"cabecera Authorization: Bearer {secrets['bearer']}",
               f"{dash}BEGIN PRIVATE KEY{dash} {secrets['pem']} {dash}END PRIVATE KEY{dash}",
               f"sin ruta a {ips[0]} ni a {ips[1]}", f"puerta {ips[2]}:8883 no responde"]
    long = special + [("línea %03d señal débil " % i) + "ñ" * 200 for i in range(93)]
    src = Logs(clock, [m[:240] for m in long])
    agent.log_source = src
    cmd = command(clock, "diag_tail_logs", {"service": "agent", "lines": 100, "level": "error"})
    acks = await deliver(agent, clock, pub, cmd)
    res = next((a["result"] for a in acks if "result" in a), None)
    chk("termina succeeded con resultado", final(acks)[0] == "succeeded" and res is not None, final(acks), "succeeded")
    if res is not None:
        wire = _json.dumps(res, separators=(",", ":"), ensure_ascii=False)
        chk("≤ 8192 bytes en UTF-8", len(wire.encode()) <= 8192, len(wire.encode()), "<= 8192")
        chk("truncated verdadero", res["truncated"] is True, res["truncated"], True)
        chk("válido contra diagnostic-result.v1", not list(val("diagnostic-result").iter_errors(res)), [e.message[:160] for e in list(val("diagnostic-result").iter_errors(res))[:2]], [])
    # Las mismas líneas sensibles solas, para que el recorte no oculte la falta de enmascarado.
    agent.log_source = Logs(clock, special)
    acks2 = await deliver(agent, clock, pub, command(clock, "diag_tail_logs", {"service": "agent", "lines": 20, "level": "warning"}))
    res2 = next((a["result"] for a in acks2 if "result" in a), None)
    chk("segunda lectura con resultado", res2 is not None, final(acks2), "succeeded")
    if res2 is not None:
        n = len(res2["data"]["lines"])
        chk("devuelve las líneas sensibles (enmascaradas, no omitidas todas)", n >= 5, n, ">= 5")
        everything = _json.dumps([acks, acks2], ensure_ascii=False)
        for name, value in secrets.items():
            chk(f"secreto enmascarado: {name}", value not in everything, name, "ausente")
        for ip in ips:
            chk(f"dirección interna enmascarada: {ip.split('.')[0]}.x", ip not in everything, ip, "ausente")
    await stop(task); q.close()
run(main)
`);
});

test("FE-62 · R10, INV-06, INV-08 · sin sesión vigente, a otro nodo, vencida o repetida no se ejecuta", { skip: SKIP }, () => {
  runPython(HEAD + String.raw`
async def main():
    agent, q, clock, pub, task = await boot()
    val = validators()
    src = Logs(clock, ["fallo de prueba"])
    agent.log_source = src
    tail = {"service": "agent", "lines": 5, "level": "error"}
    seen = []
    for name, kw in (("sin session_id", {"session": False}), ("sesión vencida hace 90 s", {"session_in": -90})):
        acks = await deliver(agent, clock, pub, command(clock, "diag_tail_logs", tail, **kw)); seen += acks
        chk(f"{name}: failed session_invalid", final(acks) == ("failed", "session_invalid"), final(acks), ("failed", "session_invalid"))
        chk(f"{name}: nada ejecutado", not ran(acks) and not src.calls, src.calls, [])
    for ctype, params in (("restart_service", {"service": "agent"}), ("sync_time", {}), ("flush_queue", {})):
        acks = await deliver(agent, clock, pub, command(clock, ctype, params, session_in=-90)); seen += acks
        chk(f"{ctype} con sesión vencida: session_invalid", final(acks) == ("failed", "session_invalid"), final(acks), ("failed", "session_invalid"))
    chk("el reinicio con sesión vencida no se programa", agent.restart_requested is False, agent.restart_requested, False)
    acks = await deliver(agent, clock, pub, command(clock, "sync_time", {})); seen += acks
    chk("sync_time dentro de una sesión vigente", final(acks)[0] == "succeeded", final(acks), "succeeded")
    acks = await deliver(agent, clock, pub, command(clock, "sync_time", {}, session=False, valid_s=300)); seen += acks
    chk("sync_time fuera de sesión sigue admitido", final(acks)[0] == "succeeded", final(acks), "succeeded")

    other = command(clock, "diag_tail_logs", tail)
    acks = await deliver(agent, clock, pub, other, node="spazia-node-02"); seen += acks
    chk("destino distinto: nada ejecutado", not ran(acks) and not src.calls, (acks, src.calls), "sin ejecución")
    chk("destino distinto: si hay acuse, es failed wrong_target", all((a["state"], a["code"]) == ("failed", "wrong_target") for a in acks), [(a["state"], a["code"]) for a in acks], "wrong_target o silencio")

    acks = await deliver(agent, clock, pub, command(clock, "diag_tail_logs", tail, valid_s=-5)); seen += acks
    chk("orden vencida: expired", final(acks)[0] == "expired", final(acks), "expired")
    chk("orden vencida: no se ejecuta", not src.calls, src.calls, [])
    for name, bad in (("tipo shell", command(clock, "shell", {})),
                      ("params.command", command(clock, "diag_system_status", {"command": "id"})),
                      ("ruta de archivo", command(clock, "diag_tail_logs", dict(tail, path="/etc/shadow"))),
                      ("101 líneas", command(clock, "diag_tail_logs", dict(tail, lines=101))),
                      ("servicio libre", command(clock, "diag_tail_logs", dict(tail, service="sshd"))),
                      ("cámara", command(clock, "diag_sensor_read", {"variable": "camera"}))):
        acks = await deliver(agent, clock, pub, bad); seen += acks
        chk(f"{name}: failed sin resultado", final(acks)[0] == "failed" and not ran(acks), final(acks), "failed")
    chk("ningún rechazo leyó registros", not src.calls, src.calls, [])

    acks = await deliver(agent, clock, pub, command(clock, "diag_tail_logs", tail, session_in=-30)); seen += acks
    chk("dentro de la tolerancia de 60 s se admite", final(acks)[0] == "succeeded", final(acks), "succeeded")
    src.calls.clear()
    once = command(clock, "diag_tail_logs", tail)
    first = await deliver(agent, clock, pub, once)
    again = await deliver(agent, clock, pub, dict(once, attempt=2))
    seen += first + again
    chk("la orden repetida se ejecuta una sola vez", len(src.calls) == 1, len(src.calls), 1)
    chk("la repetida recibe el acuse final", final(again)[0] == "succeeded", final(again), "succeeded")
    bad = [e.message[:160] for a in seen for e in list(val("ack").iter_errors(a))[:1]]
    chk("todos los acuses validan contra ack.v1", not bad, bad[:3], [])
    alive(task)
    await stop(task); q.close()
run(main)
`);
});

test("FE-62 · R10 · el ejecutor de diagnósticos no abre consola, túnel ni puertos de entrada", { skip: SKIP }, () => {
  const file = join(EDGE, "spazia_node", "maintenance.py");
  assert.ok(existsSync(file), "falta el módulo de diagnósticos que fija la especificación (§2.2)");
  for (const f of [file, join(EDGE, "spazia_node", "dispatch.py")]) {
    const src = readFileSync(f, "utf-8");
    for (const re of [/shell\s*=\s*True/, /\bos\.system\b/, /\bos\.popen\b/, /\bparamiko\b/, /\bstart_server\s*\(/, /\.listen\s*\(/, /\bpty\.spawn\b/])
      assert.ok(!re.test(src), `${f}: patrón prohibido ${re}`);
  }
});
