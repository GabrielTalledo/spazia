// CP-01 · Mensajes del nodo frente a los contratos v1 (SPEC-002 R1–R7; INV-02, INV-03, INV-06, INV-08; X-02).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/contracts/CP-01_node-messages.spec.ts
// Requiere Python con jsonschema y PyYAML (los mismos que usa el arnés de contratos); PYTHON elige el intérprete.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const CONTRACTS = join(ROOT, "contracts");

// Valida un lote de documentos contra los esquemas por $id; devuelve el número de errores de cada uno.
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
    schema = by_id[case["schema"]]
    out.append(len(list(Draft202012Validator(schema, registry=registry).iter_errors(case["doc"]))))
print(json.dumps(out))
`;

type Case = { schema: string; doc: unknown };

function errorsOf(cases: Case[]): number[] {
  const run = spawnSync(process.env.PYTHON ?? "python", ["-X", "utf8", "-c", VALIDATOR, CONTRACTS], {
    input: JSON.stringify(cases),
    encoding: "utf-8",
  });
  assert.equal(run.status, 0, `el validador no pudo ejecutarse: ${run.stderr}`);
  return JSON.parse(run.stdout);
}

const accepted = (schema: string, doc: unknown) => errorsOf([{ schema, doc }])[0] === 0;
const id = (kind: string, major = 1) => `urn:spazia:schema:${kind}:${major}`;

const envelope = (extra: Record<string, unknown> = {}) => ({
  v: 1,
  msg_id: "0193a5b8-7c1e-7d3a-9f2b-4e6a8c0d1f23",
  sent_at: "2026-11-14T15:04:01Z",
  config_version: 7,
  reason: "periodic",
  ...extra,
});

// Ejemplo del documento 03 (D-05, sobre del mensaje), tal cual.
const readingsD05 = () =>
  envelope({
    readings: [
      {
        ts: "2026-11-14T15:03:00Z",
        values: {
          temperature: { mean: 24.6, min: 24.4, max: 24.9, n: 6 },
          relative_humidity: { mean: 71.2, min: 70.8, max: 71.9, n: 6 },
          uv_index: { mean: 8.3, min: 8.1, max: 8.6, n: 6 },
        },
      },
    ],
  });

const countEntry = (quality: string, count: number | null, skip: string | null = null) => ({
  seq: 41,
  zone_id: "0193a5b8-7c1e-7d3a-9f2b-4e6a8c0d1f99",
  zone_version: 3,
  ts: "2026-11-14T15:03:00Z",
  count,
  count_low: count === null ? null : Math.max(0, count - 1),
  count_high: count === null ? null : count + 1,
  quality,
  skip_reason: skip,
  age_s: 2,
  model_version: "people@1.2.0",
});

const bodies: Record<string, () => Record<string, unknown>> = {
  readings: readingsD05,
  occupancy: () => envelope({ counts: [countEntry("ok", 12)] }),
  heartbeat: () =>
    envelope({
      ts: "2026-11-14T15:04:00Z", uptime_s: 3600, cpu_pct: 12.5, mem_pct: 40, disk_pct: 22, soc_temp_c: 51,
      throttled: false, queue_depth: 0, link_type: "wifi", rssi_dbm: -61, agent_version: "1.0.0",
      model_version: null, inference_p95_ms: null, valid_capture_ratio: null,
    }),
  event: () => envelope({ code: "sensor_fault", ts: "2026-11-14T15:04:00Z", detail: { sensor: "uv" } }),
  ack: () =>
    envelope({
      reason: "on_demand", command_id: "0193a5c1-2f4e-7b10-8a55-0c9d3e7f1a42", attempt: 1,
      state: "received", code: null, detail: null,
    }),
};

test("CP-01 · R1 · los cinco tipos de mensaje válidos se aceptan", () => {
  for (const [kind, body] of Object.entries(bodies)) {
    assert.ok(accepted(id(kind), body()), `${kind} válido rechazado`);
  }
});

test("CP-01 · R1/X-02 · un campo desconocido en el sobre o en el cuerpo se tolera", () => {
  const doc = readingsD05() as Record<string, unknown>;
  doc.firmware_hint = "x";
  assert.ok(accepted(id("readings"), doc));
});

test("CP-01 · R1/INV-06 · identidad o metadatos de la ingesta en el cuerpo se rechazan en todo tipo", () => {
  const intruders: Record<string, unknown> = {
    space_id: "0193a5b8-7c1e-7d3a-9f2b-4e6a8c0d1f24",
    node_id: "0193a5b8-7c1e-7d3a-9f2b-4e6a8c0d1f25",
    kind: "readings",
    received_at: "2026-11-14T15:04:02Z",
  };
  const cases: Case[] = [];
  for (const [kind, body] of Object.entries(bodies)) {
    for (const [field, value] of Object.entries(intruders)) {
      cases.push({ schema: id(kind), doc: { ...body(), [field]: value } });
    }
  }
  errorsOf(cases).forEach((n, i) => assert.ok(n > 0, `aceptado con campo prohibido: caso ${i}`));
});

test("CP-01 · R1/INV-02/RNF-20 · msg_id UUIDv7 obligatorio y traceparent con formato W3C", () => {
  const [noId, v4, badTrace, goodTrace] = errorsOf([
    { schema: id("event"), doc: (({ msg_id, ...rest }) => rest)(bodies.event()) },
    { schema: id("event"), doc: { ...bodies.event(), msg_id: "3f2b6c1e-9a4d-4c3b-8e2f-1a2b3c4d5e6f" } },
    { schema: id("event"), doc: { ...bodies.event(), traceparent: "trace-123" } },
    { schema: id("event"), doc: { ...bodies.event(), traceparent: "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01" } },
  ]);
  assert.ok(noId > 0, "sin msg_id aceptado");
  assert.ok(v4 > 0, "msg_id no v7 aceptado");
  assert.ok(badTrace > 0, "traceparent mal formado aceptado");
  assert.equal(goodTrace, 0, "traceparent W3C rechazado");
});

test("CP-01 · R2/INV-03 · variable sin muestras: nulos sí, ceros no", () => {
  const withStat = (stat: Record<string, unknown>) => {
    const doc = readingsD05() as any;
    doc.readings[0].values.uv_index = stat;
    return { schema: id("readings"), doc };
  };
  const [nulls, zeros, nullWithSamples] = errorsOf([
    withStat({ mean: null, min: null, max: null, n: 0 }),
    withStat({ mean: 0, min: 0, max: 0, n: 0 }),
    withStat({ mean: null, min: null, max: null, n: 4 }),
  ]);
  assert.equal(nulls, 0, "n = 0 con nulos rechazado");
  assert.ok(zeros > 0, "n = 0 con ceros aceptado");
  assert.ok(nullWithSamples > 0, "nulos con muestras aceptado");
});

test("CP-01 · R3/INV-03 · conteo nulo si y solo si la calidad es skipped o error", () => {
  const occ = (entry: unknown) => ({ schema: id("occupancy"), doc: envelope({ counts: [entry] }) });
  const [skippedNull, errorNull, skippedZero, okNull, lowConf] = errorsOf([
    occ(countEntry("skipped", null, "dark")),
    occ(countEntry("error", null, "camera_timeout")),
    occ(countEntry("skipped", 0, "dark")),
    occ(countEntry("ok", null)),
    occ(countEntry("low_confidence", 3)),
  ]);
  assert.equal(skippedNull, 0);
  assert.equal(errorNull, 0);
  assert.ok(skippedZero > 0, "omitido con 0 aceptado");
  assert.ok(okNull > 0, "ok sin conteo aceptado");
  assert.equal(lowConf, 0);
});

test("CP-01 · R4/INV-08 · acuse vencido sin código se acepta; estado desconocido se rechaza", () => {
  const [expired, unknown] = errorsOf([
    { schema: id("ack"), doc: { ...bodies.ack(), state: "expired", code: null } },
    { schema: id("ack"), doc: { ...bodies.ack(), state: "done" } },
  ]);
  assert.equal(expired, 0, "acuse expired sin código rechazado");
  assert.ok(unknown > 0, "estado de acuse desconocido aceptado");
});

test("CP-01 · R4/D-05 · el cruce de umbral viaja como evento con variable, valor, umbral y ts", () => {
  const crossing = (detail: Record<string, unknown>) => ({
    schema: id("event"),
    doc: envelope({ reason: "on_change", code: "threshold_crossed", ts: "2026-11-14T15:03:20Z", detail }),
  });
  const full = { variable: "uv_index", value: 8.4, threshold: 8, direction: "above", reading_ts: "2026-11-14T15:03:20Z" };
  const [ok, missing] = errorsOf([crossing(full), crossing({ value: 8.4, threshold: 8 })]);
  assert.equal(ok, 0);
  assert.ok(missing > 0, "cruce sin variable aceptado");
});

// --- órdenes (R6, DLT-016, SD-04, CFL-003) ---
const catalog = JSON.parse(readFileSync(join(CONTRACTS, "schemas", "command-catalog.v1.json"), "utf-8"));

function commandAccepted(cmd: any): boolean {
  if (!accepted(id("command"), cmd)) return false;
  const spec = catalog.commands[cmd.type];
  if (!spec) return false;
  const validity = (Date.parse(cmd.expires_at) - Date.parse(cmd.issued_at)) / 1000;
  return validity > 0 && validity <= catalog.classes[spec.class].validity_s;
}

const command = (type: string, params: Record<string, unknown>, seconds: number, attempt = 1) => {
  const issued = Date.parse("2026-11-14T15:10:00Z");
  return {
    v: 1,
    command_id: "0193a5c1-2f4e-7b10-8a55-0c9d3e7f1a42",
    type,
    issued_at: new Date(issued).toISOString().replace(".000", ""),
    expires_at: new Date(issued + seconds * 1000).toISOString().replace(".000", ""),
    attempt,
    params,
  };
};

test("CP-01 · R6/SD-04 · vigencia por clase: 60 s interactiva y 300 s mantenimiento", () => {
  assert.equal(catalog.classes.interactive.validity_s, 60);
  assert.equal(catalog.classes.maintenance.validity_s, 300);
  const message = { text: "Cierre por mantenimiento 16:00", severity: "info", ttl_s: 600 };
  assert.ok(commandAccepted(command("display_message", message, 60)), "aviso con 60 s rechazado");
  assert.ok(!commandAccepted(command("display_message", message, 300)), "orden interactiva con 300 s aceptada");
  assert.ok(commandAccepted(command("restart_service", { service: "agent" }, 300)), "mantenimiento con 300 s rechazado");
});

test("CP-01 · R6/SD-04 · hasta 3 reenvíos: attempt 4 se acepta y 5 se rechaza", () => {
  const message = { text: "Aviso", severity: "info", ttl_s: 30 };
  assert.ok(commandAccepted(command("display_message", message, 60, 4)));
  assert.ok(!commandAccepted(command("display_message", message, 60, 5)));
});

test("CP-01 · R6/CFL-003 · update_config es un aviso con versión y nunca lleva la configuración", () => {
  assert.ok(commandAccepted(command("update_config", { version: 8 }, 300)), "aviso con versión rechazado");
  const body = { version: 8, publishing: { every_s: 120 } };
  assert.ok(!commandAccepted(command("update_config", body, 300)), "update_config con cuerpo aceptado");
});

// --- configuración por Shadow (R5, X-02) ---
// Ejemplo del documento 02 (§8.2), tal cual.
const configDoc02 = {
  schema: "node-config/2", version: 7,
  sampling: { read_every_s: 10 },
  publishing: { every_s: 60, on_change: true, heartbeat_every_s: 300 },
  schedule: { active: "07:00-22:00", tz: "America/Lima" },
  variables: ["temperature", "relative_humidity", "uv_index"],
  alarms: { local_display: true, local_sound: true, offline_rules: [{ var: "uv_index", gte: 8 }] },
  display: { pages: ["now", "alerts", "status"], page_every_s: 8 },
  vision: { enabled: true, every_s: 60, model: "people@1.2.0", zones_version: 3 },
};

test("CP-01 · R5 · la configuración del documento 02 y sus documentos reales del Shadow se aceptan", () => {
  const [config, delta, full] = errorsOf([
    { schema: id("node-config", 2), doc: configDoc02 },
    {
      schema: id("shadow-config"),
      doc: {
        version: 51, timestamp: 1763133600,
        state: { version: 8, publishing: { every_s: 120 } },
        metadata: { version: { timestamp: 1763133600 }, publishing: { every_s: { timestamp: 1763133600 } } },
      },
    },
    {
      schema: id("shadow-config"),
      doc: {
        state: { desired: configDoc02 },
        metadata: { desired: { version: { timestamp: 1763133000 } } },
        version: 50, timestamp: 1763133601, clientToken: "core-7",
      },
    },
  ]);
  assert.equal(config, 0, "configuración del documento 02 rechazada");
  assert.equal(delta, 0, "documento update/delta real rechazado");
  assert.equal(full, 0, "documento completo del Shadow rechazado");
});

test("CP-01 · R5 · un esquema de configuración anterior se rechaza", () => {
  assert.ok(!accepted(id("node-config", 2), { ...configDoc02, schema: "node-config/1" }));
});
