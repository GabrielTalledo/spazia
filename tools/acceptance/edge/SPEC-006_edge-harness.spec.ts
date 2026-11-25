// SPEC-006 · Arnés común de los escenarios protegidos del nodo (R29 a R34). Escenario protegido: lo mantiene `qa`.
// Aporta el reloj virtual, los dobles y el ejecutor de Python; no contiene requisitos propios, salvo la prueba del arnés.
// Ejecución de todo el borde: node --experimental-strip-types --test tools/acceptance/edge/*.spec.ts
// Frontera S/R (D-06 L854): todo lo de aquí es S (simulado); la conexión real a IoT Core queda [NO VERIFICADO] en este lote.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { delimiter, join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
export const EDGE = join(ROOT, "edge");
export const CONTRACTS = join(ROOT, "contracts");

export const PY_HARNESS = String.raw`
import asyncio, contextlib, heapq, json, os, sys, tempfile, traceback, importlib.util
from datetime import datetime, timedelta, UTC
from pathlib import Path

CONTRACTS = Path(os.environ["SPAZIA_CONTRACTS"])
T0 = datetime(2026, 3, 2, 12, 0, tzinfo=UTC)   # 07:00 en Lima: inicio del horario activo por defecto
CHECKS = []


def chk(name, cond, observed=None, expected=None):
    CHECKS.append({"n": name, "ok": bool(cond), "obs": repr(observed)[:300], "exp": repr(expected)[:300]})


class VirtualClock:
    """Reloj virtual (interfaz Clock del nodo): sleep espera a que advance() lo despierte; sin esperas reales."""

    def __init__(self, start=T0):
        self._now = start
        self._timers = []
        self._seq = 0
        self.synced = True
        self.lateness = 0.0   # cada sleep despierta con este retraso, para simular deriva

    def now(self):
        return self._now

    def is_synchronized(self):
        return self.synced

    async def sleep(self, seconds):
        fut = asyncio.get_running_loop().create_future()
        self._seq += 1
        heapq.heappush(self._timers, (self._now + timedelta(seconds=max(seconds, 0) + self.lateness), self._seq, fut))
        await fut

    async def _settle(self):
        for _ in range(60):
            await asyncio.sleep(0)

    async def advance(self, seconds):
        target = self._now + timedelta(seconds=seconds)
        await self._settle()
        while self._timers and self._timers[0][0] <= target:
            when, _, fut = heapq.heappop(self._timers)
            self._now = max(self._now, when)
            if not fut.done():
                fut.set_result(None)
            await self._settle()
        self._now = target
        await self._settle()


def kind_of(topic):
    return topic.rsplit("/", 1)[-1]


class RecPublisher:
    """Publicador del nodo (interfaz Publisher) que registra lo entregado; con up=False no hay acuse."""

    def __init__(self, clock):
        self.clock = clock
        self.up = True
        self.log = []          # (instante virtual, tópico, carga)
        self.attempts = 0

    async def publish(self, topic, payload):
        self.attempts += 1
        if not self.up:
            return False
        self.log.append((self.clock.now(), topic, payload))
        return True

    def of(self, kind):
        return [(t, p) for (t, tp, p) in self.log if kind_of(tp) == kind]


def max_per_second(times):
    ts = sorted(t.timestamp() for t in times)
    best, j = 0, 0
    for i in range(len(ts)):
        while ts[i] - ts[j] >= 1.0:
            j += 1
        best = max(best, i - j + 1)
    return best


def validators():
    spec = importlib.util.spec_from_file_location("contracts_harness_run", CONTRACTS / "harness" / "run.py")
    sys.path.insert(0, str(CONTRACTS / "harness"))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    from jsonschema import Draft202012Validator
    by_id, registry = mod.load_schemas()
    return lambda kind: Draft202012Validator(mod.schema_for(kind, by_id), registry=registry)


def new_agent(tmp, clock, pub, config=None, state_dir=None, ctl_kw=None, node_id="spazia-node-01", queue=None):
    from spazia_node.agent import Agent, Controllers
    from spazia_node.config import NodeConfig
    from spazia_node.hal.simulated import (SimulatedBuzzer, SimulatedCountSource, SimulatedDisplay,
                                           SimulatedEnvironmentSensor)
    from spazia_node.queue import OutboxQueue
    kw = dict(sensor=SimulatedEnvironmentSensor(clock, 3), display=SimulatedDisplay(), buzzer=SimulatedBuzzer(),
              counter=SimulatedCountSource(3))
    kw.update(ctl_kw or {})
    ctl = Controllers(clock, kw["sensor"], kw["display"], kw["buzzer"], kw["counter"])
    q = queue or OutboxQueue(str(Path(tmp) / "queue.sqlite"))
    sd = Path(state_dir) if state_dir else Path(tmp) / "state"
    sd.mkdir(parents=True, exist_ok=True)
    agent = Agent(node_id, config or NodeConfig(), ctl, q, pub, state_dir=sd)
    return agent, q, ctl


def start(agent):
    return asyncio.get_running_loop().create_task(agent.run())


async def stop(task):
    task.cancel()
    with contextlib.suppress(asyncio.CancelledError, Exception):
        await task


def alive(task):
    if task.done() and not task.cancelled():
        task.result()   # propaga la excepción del agente


def entries(pub):
    """Todas las entradas de readings entregadas: (ts, values, reason, sent_at)."""
    out = []
    for t, p in pub.of("readings"):
        for e in p["readings"]:
            out.append((e["ts"], e["values"], p["reason"], p["sent_at"]))
    return out


def run(main):
    try:
        asyncio.run(main())
        err = None
    except BaseException:
        err = "".join(traceback.format_exc().splitlines(True)[-6:])
    print("RESULT:" + json.dumps({"checks": CHECKS, "error": err}))
`;

export function runPython(body: string, timeoutMs = 300_000): void {
  const dir = mkdtempSync(join(tmpdir(), "spazia-edge-acc-"));
  try {
    const script = join(dir, "scenario.py");
    writeFileSync(script, PY_HARNESS + "\n" + body, "utf-8");
    const env = {
      ...process.env,
      PYTHONPATH: [EDGE, process.env.PYTHONPATH].filter(Boolean).join(delimiter),
      SPAZIA_CONTRACTS: CONTRACTS,
      TMPDIR: dir,
      TEMP: dir,
      TMP: dir,
    };
    const res = spawnSync(process.env.PYTHON ?? "python", ["-X", "utf8", script], {
      cwd: dir, env, encoding: "utf-8", timeout: timeoutMs, maxBuffer: 64 * 1024 * 1024,
    });
    const line = (res.stdout || "").split("\n").find((l) => l.startsWith("RESULT:"));
    assert.ok(line, `el escenario no produjo resultado (rc=${res.status}): ${(res.stderr || "").split("\n").slice(-8).join("\n")}`);
    const out = JSON.parse(line!.slice(7)) as { checks: { n: string; ok: boolean; obs: string; exp: string }[]; error: string | null };
    assert.equal(out.error, null, `el nodo falló al ejecutar el escenario:\n${out.error}`);
    assert.ok(out.checks.length > 0, "el escenario no evaluó ninguna condición");
    const bad = out.checks.filter((c) => !c.ok);
    assert.equal(bad.length, 0, bad.map((c) => `- ${c.n}\n    observado: ${c.obs}\n    esperado: ${c.exp}`).join("\n"));
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

if (process.argv[1]?.endsWith("edge-harness.spec.ts")) test("SPEC-006 · arnés · el reloj virtual despierta en orden y respeta el retraso configurado", () => {
  runPython(String.raw`
async def main():
    clock = VirtualClock()
    seen = []
    async def worker(tag, every, n):
        for _ in range(n):
            await clock.sleep(every)
            seen.append((tag, int((clock.now() - T0).total_seconds())))
    tasks = [asyncio.create_task(worker("a", 10, 3)), asyncio.create_task(worker("b", 25, 1))]
    await clock.advance(40)
    await asyncio.gather(*tasks)
    chk("orden de despertar", seen == [("a", 10), ("a", 20), ("b", 25), ("a", 30)], seen)
    clock.lateness = 2.0
    t = asyncio.create_task(clock.sleep(5))
    await clock.advance(6)
    chk("con retraso 2 s no despierta a los 5 s", not t.done(), t.done())
    await clock.advance(2)
    chk("despierta pasado el retraso", t.done(), t.done())
run(main)
`);
});
