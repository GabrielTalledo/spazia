// CP-01 · Salida del emulador frente a los contratos v1 (SPEC-005 R17, R18, C11; INV-02, INV-03, INV-06; RF-03).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/contracts/CP-01_emulator-output.spec.ts
// Ejecuta `python -m spazia_node.emulator --nodes 3 --minutes 5 --seed 7 --out <tmp>` desde edge/ (SPEC-005 §2.6).
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, readdirSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, delimiter } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const EDGE = join(ROOT, "edge");
const CONTRACTS = join(ROOT, "contracts");
const KINDS = ["readings", "occupancy", "heartbeat", "event", "ack"];
const TOPIC = /^\$aws\/rules\/tesis_spazia_[a-z0-9]+_ingest\/v1\/([^/]+)\/(readings|occupancy|heartbeat|event|ack)$/;
const FORBIDDEN = ["space_id", "node_id", "kind", "received_at"];

const VALIDATOR = `
import json, pathlib, sys
from jsonschema import Draft202012Validator
from referencing import Registry, Resource
root = pathlib.Path(sys.argv[1])
schemas = [json.loads(p.read_text(encoding="utf-8")) for p in (root / "schemas").glob("*.schema.json")]
registry = Registry().with_resources((s["$id"], Resource.from_contents(s)) for s in schemas)
by_id = {s["$id"]: s for s in schemas}
out = []
for case in json.load(sys.stdin):
    out.append(len(list(Draft202012Validator(by_id[case["schema"]], registry=registry).iter_errors(case["doc"]))))
print(json.dumps(out))
`;

const python = () => process.env.PYTHON ?? "python";
let out = "";
let lines: Record<string, { topic: string; payload: any }[]> = {};

before(() => {
  assert.ok(existsSync(join(EDGE, "spazia_node")) && existsSync(join(EDGE, "pyproject.toml")), "no existe edge/pyproject.toml: el esqueleto del nodo no está construido");
  out = mkdtempSync(join(tmpdir(), "spazia-emu-"));
  const env = { ...process.env, PYTHONPATH: [EDGE, process.env.PYTHONPATH].filter(Boolean).join(delimiter) };
  const run = spawnSync(python(), ["-X", "utf8", "-m", "spazia_node.emulator", "--nodes", "3", "--minutes", "5", "--seed", "7", "--out", out], { cwd: EDGE, env, encoding: "utf-8" });
  assert.equal(run.status, 0, `el emulador falló (rc=${run.status}): ${(run.stderr || run.stdout).split("\n").slice(-12).join("\n")}`);
  for (const f of readdirSync(out).filter((n) => n.endsWith(".jsonl"))) {
    lines[f.replace(/\.jsonl$/, "")] = readFileSync(join(out, f), "utf-8").split("\n").filter(Boolean).map((l) => JSON.parse(l));
  }
});
after(() => { if (out) rmSync(out, { recursive: true, force: true }); });

const all = () => Object.values(lines).flat();

test("CP-01 · R18/C11 · el emulador escribe un archivo por nodo (3) con mensajes", () => {
  assert.equal(Object.keys(lines).length, 3, `archivos: ${Object.keys(lines)}`);
  for (const [node, msgs] of Object.entries(lines)) assert.ok(msgs.length > 0, `${node} sin mensajes`);
});

test("CP-01 · INV-06 · tópico con node_id y kind; el node_id del tópico es el del archivo; tipos mínimos presentes", () => {
  const seen = new Set<string>();
  for (const [node, msgs] of Object.entries(lines)) {
    for (const m of msgs) {
      const t = TOPIC.exec(m.topic);
      assert.ok(t, `tópico fuera de forma: ${m.topic}`);
      assert.equal(t[1], node, "el node_id del tópico no coincide con el del archivo");
      seen.add(t[2]);
    }
  }
  for (const k of ["readings", "heartbeat"]) assert.ok(seen.has(k), `el emulador no produjo ${k} en 5 minutos`);
  for (const k of seen) assert.ok(KINDS.includes(k));
});

test("CP-01 · R17/C11 · todos los mensajes validan contra su esquema v1", () => {
  const cases = all().map((m) => ({ schema: `urn:spazia:schema:${TOPIC.exec(m.topic)![2]}:1`, doc: m.payload }));
  const run = spawnSync(python(), ["-X", "utf8", "-c", VALIDATOR, CONTRACTS], { input: JSON.stringify(cases), encoding: "utf-8" });
  assert.equal(run.status, 0, run.stderr);
  const errors: number[] = JSON.parse(run.stdout);
  const bad = errors.map((n, i) => (n > 0 ? i : -1)).filter((i) => i >= 0);
  const first = bad.length ? JSON.stringify(all()[bad[0]]?.payload ?? null).slice(0, 300) : "";
  assert.deepEqual(bad, [], `${bad.length} de ${errors.length} mensajes no validan (primero: ${first})`);
});

test("CP-01 · INV-06 · ningún cuerpo trae space_id, node_id, kind ni received_at", () => {
  for (const m of all()) for (const f of FORBIDDEN) assert.ok(!(f in m.payload), `campo prohibido ${f} en ${m.topic}`);
});

test("CP-01 · INV-02 · msg_id único en toda la corrida", () => {
  const ids = all().map((m) => m.payload.msg_id);
  assert.equal(new Set(ids).size, ids.length, "msg_id repetido");
});

test("CP-01 · INV-03 · variable sin muestras: nulos con n = 0, nunca ceros; con muestras, n > 0 y valores numéricos", () => {
  for (const m of all().filter((x) => TOPIC.exec(x.topic)![2] === "readings")) {
    for (const r of m.payload.readings) {
      for (const [name, s] of Object.entries<any>(r.values)) {
        if (s.n === 0) assert.deepEqual([s.mean, s.min, s.max], [null, null, null], `${name}: n=0 con valores`);
        else assert.ok(typeof s.mean === "number" && s.n > 0, `${name}: muestras sin media`);
      }
    }
  }
});
