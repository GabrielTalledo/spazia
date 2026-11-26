// SPEC-006 R36 · RNF-12, INV-06, D-20, 06 §9, 03 L2135 · Alta idempotente de nodos con `scripts/provision-node`. Escenario protegido (lo mantiene `qa`).
// Ejecución: node --experimental-strip-types --test tools/acceptance/edge/SPEC-006_R36_alta-idempotente.spec.ts
// Frontera S/R: S (doble de IoT y de la API); la corrida real en `prod` es la tarea 9 del lote. Interfaz del doble: contrato del lote.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync, readFileSync, readdirSync, statSync, existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { ROOT, PY, procEnv } from "./SPEC-006_emulador-support.spec.ts";

const SCRIPT = join(ROOT, "scripts", "provision-node");
const MUTATIONS = ["create_thing", "create_certificate", "attach_policy", "attach_principal", "register_node", "assign_node"];
const SPACE_A = "11111111-1111-4111-8111-111111111111", SPACE_B = "22222222-2222-4222-8222-222222222222";

type Ctx = { dir: string; state: string; seed: string; keys: string };
function ctx(): Ctx {
  const dir = mkdtempSync(join(tmpdir(), "spazia-prov-"));
  return { dir, state: join(dir, "double.json"), seed: join(dir, "nodos.json"), keys: join(dir, "keys") };
}
const seedOf = (c: Ctx, spaces: string[]) => writeFileSync(c.seed, JSON.stringify({ nodes: spaces.map((s, i) => ({ seed_key: `acc-seed-${i + 1}`, space_id: s, emulated: true })) }));
function provision(c: Ctx, extra: Record<string, string> = {}, args: string[] = []) {
  const r = spawnSync(PY, ["-X", "utf8", SCRIPT, "--seed-file", c.seed, "--key-dir", c.keys, "--env", "prod", ...args], {
    env: procEnv({ SPAZIA_PROVISION_DOUBLE: c.state, SPAZIA_ADMIN_SESSION: "sesion-de-prueba", ...extra }), encoding: "utf-8", timeout: 60_000,
  });
  return { rc: r.status, out: (r.stdout ?? "") + (r.stderr ?? "") };
}
const state = (c: Ctx) => JSON.parse(readFileSync(c.state, "utf-8"));
const calls = (s: any, ops = MUTATIONS) => (s.calls ?? []).filter((x: any) => ops.includes(x.op)).map((x: any) => x.op);
const countOf = (s: any) => ({ things: Object.keys(s.things).length, certs: Object.keys(s.certificates).length, nodes: Object.keys(s.nodes).length });
const clean = (c: Ctx) => rmSync(c.dir, { recursive: true, force: true });

test("R36 · primera corrida: un Thing, un certificado y una política por nodo, asignado a su espacio, con el tipo y el nombre de SPEC-007", () => {
  const c = ctx();
  try {
    seedOf(c, [SPACE_A, SPACE_B, SPACE_A]);
    const r = provision(c);
    assert.equal(r.rc, 0, r.out.slice(-500));
    const s = state(c);
    assert.deepEqual(countOf(s), { things: 3, certs: 3, nodes: 3 });
    const things = Object.entries<any>(s.things);
    assert.ok(things.every(([, t]) => t.type === "tesis-spazia-prod-node" && t.attributes?.seed_key), "tipo de SPEC-007 y atributo seed_key");
    assert.equal(new Set(things.map(([, t]) => t.principals?.[0])).size, 3, "certificados distintos, uno por nodo");
    assert.ok(things.every(([, t]) => t.principals?.length === 1));
    assert.ok(Object.values<any>(s.certificates).every((x) => x.status === "ACTIVE" && x.policies?.length === 1 && x.policies[0] === "tesis-spazia-prod-node"));
    for (const [name] of things) { // INV-06: el nombre del Thing es el node_id de la API
      assert.ok(s.nodes[name], `el Thing ${name} debe ser un node_id registrado`);
      assert.equal(s.nodes[name].is_emulated, true);
    }
    assert.deepEqual(Object.values<any>(s.nodes).map((n) => n.space_id).sort(), [SPACE_A, SPACE_A, SPACE_B].sort());
  } finally { clean(c); }
});

test("R36 · segunda corrida: ni *things*, ni certificados, ni registros, ni asignaciones nuevas", () => {
  const c = ctx();
  try {
    seedOf(c, [SPACE_A, SPACE_B]);
    assert.equal(provision(c).rc, 0);
    const before = state(c), n1 = (before.calls ?? []).length;
    const r = provision(c);
    assert.equal(r.rc, 0, r.out.slice(-500));
    const after = state(c);
    assert.deepEqual({ things: after.things, certificates: after.certificates, nodes: after.nodes }, { things: before.things, certificates: before.certificates, nodes: before.nodes });
    assert.deepEqual(calls({ calls: (after.calls ?? []).slice(n1) }), [], "la segunda corrida no debe mutar nada");
  } finally { clean(c); }
});

test("R36 · cambio de espacio en la semilla: solo se reasigna; un Thing sin certificado solo recibe certificado", () => {
  const c = ctx();
  try {
    seedOf(c, [SPACE_A, SPACE_A]);
    assert.equal(provision(c).rc, 0);
    // Se quita el certificado del segundo Thing (alta interrumpida) y se cambia el espacio del primero.
    const s0 = state(c); const names = Object.keys(s0.things);
    const lost = s0.things[names[1]].principals[0];
    s0.things[names[1]].principals = []; delete s0.certificates[lost];
    writeFileSync(c.state, JSON.stringify(s0));
    seedOf(c, [SPACE_B, SPACE_A]);
    const n1 = (s0.calls ?? []).length;
    const r = provision(c);
    assert.equal(r.rc, 0, r.out.slice(-500));
    const s = state(c), ops = calls({ calls: (s.calls ?? []).slice(n1) }).sort();
    assert.deepEqual(ops, ["assign_node", "attach_policy", "attach_principal", "create_certificate"].sort());
    assert.equal(s.nodes[names[0]].space_id, SPACE_B);
    assert.equal(countOf(s).things, 2); assert.equal(countOf(s).nodes, 2); assert.equal(countOf(s).certs, 2);
  } finally { clean(c); }
});

test("R36 · la clave privada queda solo en un archivo local 0600; ni la salida (≤ 10 líneas) ni el estado ni el repositorio la contienen", () => {
  const c = ctx();
  try {
    seedOf(c, [SPACE_A, SPACE_B, SPACE_A]);
    const r = provision(c);
    assert.equal(r.rc, 0);
    assert.ok(r.out.split("\n").filter(Boolean).length <= 10, `salida de ${r.out.split("\n").length} líneas`);
    const keys = existsSync(c.keys) ? readdirSync(c.keys) : [];
    assert.equal(keys.length, 3, "una clave por nodo en --key-dir");
    for (const k of keys) {
      const text = readFileSync(join(c.keys, k), "utf-8");
      assert.match(text, /PRIVATE KEY/);
      if (process.platform !== "win32") assert.equal(statSync(join(c.keys, k)).mode & 0o777, 0o600);
      const body = text.split("\n").find((l) => l.length > 20 && !l.startsWith("-----"))!;
      assert.ok(!r.out.includes(body) && !readFileSync(c.state, "utf-8").includes(body), "la clave no debe aparecer en la salida ni en el estado");
    }
    assert.ok(!/PRIVATE KEY/.test(r.out) && !/PRIVATE KEY/.test(readFileSync(c.state, "utf-8")));
    assert.ok(!/sesion-de-prueba/.test(r.out), "la sesión de admin no se imprime");
    // La segunda corrida no regenera ni sobrescribe las claves.
    const before = keys.map((k) => readFileSync(join(c.keys, k), "utf-8"));
    assert.equal(provision(c).rc, 0);
    assert.deepEqual(keys.map((k) => readFileSync(join(c.keys, k), "utf-8")), before);
  } finally { clean(c); }
});

test("R36 · sin sesión de admin en el entorno no cambia nada y avisa; la semilla no se lee del repositorio", () => {
  const c = ctx();
  try {
    seedOf(c, [SPACE_A]);
    const r = provision(c, { SPAZIA_ADMIN_SESSION: "" });
    assert.notEqual(r.rc, 0); assert.match(r.out, /SPAZIA_ADMIN_SESSION/, "debe decir qué falta");
    assert.ok(!existsSync(c.state) || calls(state(c)).length === 0, "sin sesión no se muta nada");
    assert.equal(provision(c).rc, 0, "con sesión la misma semilla se aprovisiona");
  } finally { clean(c); }
});
