// CP-01 · Contratos de mensajes del nodo de F5 contra sus esquemas JSON (04 Anexo 04-A; SPEC-027, SPEC-030).
// Escenario protegido escrito desde la especificación: diagnóstico solo con sesión y catálogo cerrado (SPEC-030 R10–R13),
// CSR sin clave privada (RG-07, ADR-0028), modos del nodo (SPEC-027 R14) y ejemplos válidos e inválidos.
import assert from "node:assert/strict";
import { readdirSync, readFileSync, existsSync } from "node:fs";
import { join } from "node:path";
import { test } from "node:test";
import { CONTRACTS, nodeErrors, yamlJson } from "./CP-01_f5-support.spec.ts";

const EXAMPLES = join(CONTRACTS, "examples");
const read = (p: string) => JSON.parse(readFileSync(p, "utf-8"));
const clone = <T>(x: T): T => JSON.parse(JSON.stringify(x));
const CATALOG = read(join(CONTRACTS, "schemas", "command-catalog.v1.json"));

// Directorio de ejemplos → $id del esquema (los de F5 y los que F5 amplía).
const DIRS: Record<string, string> = {
  command: "urn:spazia:schema:command:1",
  ack: "urn:spazia:schema:ack:1",
  event: "urn:spazia:schema:event:1",
  "node-config": "urn:spazia:schema:node-config:2",
  "cert-csr": "urn:spazia:schema:cert-csr:1",
  "cert-issued": "urn:spazia:schema:cert-issued:1",
  "cert-rotation-job": "urn:spazia:schema:cert-rotation-job:1",
  "diagnostic-result": "urn:spazia:schema:diagnostic-result:1",
};

const SIZE: Record<string, number> = { "node-config": 8192, command: 131072, ack: 131072, event: 131072, "cert-csr": 131072, "cert-issued": 131072, "cert-rotation-job": 32768, "diagnostic-result": 8192 };
const listJson =(dir: string) => (existsSync(dir) ? readdirSync(dir).filter((f) => f.endsWith(".json")) : []);
const cmd = (name: string) => read(join(EXAMPLES, "command", "valid", name));
const secs = (a: string, b: string) => (Date.parse(b) - Date.parse(a)) / 1000;
const classOf = (type: string) => CATALOG.commands?.[type]?.class ?? CATALOG.commands?.find?.((c: any) => c.type === type)?.class;

test("CP-01 F5 · existen los esquemas nuevos del nodo y cada uno trae ejemplos válidos e inválidos", () => {
  for (const dir of ["cert-csr", "cert-issued", "cert-rotation-job", "diagnostic-result"]) {
    assert.ok(listJson(join(EXAMPLES, dir, "valid")).length >= 1, `${dir}: sin ejemplos válidos`);
  }
  for (const dir of ["cert-csr", "diagnostic-result", "command"]) {
    assert.ok(listJson(join(EXAMPLES, dir, "invalid")).length >= 1, `${dir}: sin ejemplos inválidos`);
  }
});

test("CP-01 F5 · los ejemplos válidos validan y los inválidos se rechazan (por esquema o por vigencia de su clase)", () => {
  const cases: { schema: string; doc: unknown; name: string; valid: boolean; dir: string }[] = [];
  for (const [dir, id] of Object.entries(DIRS)) {
    for (const kind of ["valid", "invalid"] as const) {
      for (const f of listJson(join(EXAMPLES, dir, kind))) {
        cases.push({ schema: id, doc: read(join(EXAMPLES, dir, kind, f)), name: `${dir}/${kind}/${f}`, valid: kind === "valid", dir });
      }
    }
  }
  const errs = nodeErrors(cases.map(({ schema, doc }) => ({ schema, doc })));
  cases.forEach((c, i) => {
    let rejected = errs[i].length > 0;
    // Tamaño máximo del mensaje (04 §3; ADR-0025: resultado de diagnóstico ≤ 8 KB).
    const size = Buffer.byteLength(JSON.stringify(c.doc), "utf-8");
    if (SIZE[c.dir] && size > SIZE[c.dir]) rejected = true;
    // Regla semántica del arnés: la vigencia de una orden no excede el validity_s de su clase (SPEC-030 R11).
    if (!rejected && c.dir === "command") {
      const d: any = c.doc;
      const cls = CATALOG.classes?.[classOf(d.type)];
      const span = secs(d.issued_at, d.expires_at);
      if (cls && !(span > 0 && span <= cls.validity_s)) rejected = true;
    }
    if (c.valid) assert.equal(rejected, false, `${c.name} debería validar: ${errs[i].join("; ")}`);
    else assert.equal(rejected, true, `${c.name} debería rechazarse`);
  });
});

test("CP-01 F5 · el catálogo define la clase de diagnóstico: 60 s, solo administración, con sesión y un reenvío", () => {
  const diag = CATALOG.classes?.diagnostic;
  assert.ok(diag, "falta la clase diagnostic");
  assert.equal(diag.validity_s, 60);
  assert.deepEqual(diag.roles, ["admin"]);
  assert.equal(diag.requires_session, true);
  assert.ok(diag.max_resends <= 1, "el diagnóstico no se reenvía más de una vez");
});

test("CP-01 F5 · el diagnóstico es una lista cerrada de siete órdenes y no hay intérprete de órdenes remoto", () => {
  const types: string[] = Array.isArray(CATALOG.commands) ? CATALOG.commands.map((c: any) => c.type) : Object.keys(CATALOG.commands);
  const diag = types.filter((t) => classOf(t) === "diagnostic").sort();
  assert.deepEqual(diag, [
    "diag_clock", "diag_network", "diag_queue_status", "diag_sensor_read", "diag_service_status", "diag_system_status", "diag_tail_logs",
  ]);
  for (const t of types) assert.doesNotMatch(t, /shell|exec|ssh|tunnel|console|terminal|eval|script/i, `orden no permitida: ${t}`);
  const sm = classOf("set_mode");
  assert.equal(sm, "interactive", "set_mode es interactiva");
  const smRoles = Array.isArray(CATALOG.commands) ? CATALOG.commands.find((c: any) => c.type === "set_mode")?.roles : CATALOG.commands.set_mode?.roles;
  assert.deepEqual([...(smRoles ?? CATALOG.classes.interactive.roles)].sort(), ["admin", "operator"]);
});

test("CP-01 F5 · la sesión de mantenimiento: solo administración, 30 min, 30 órdenes, resultado acotado y lista cerrada", () => {
  const s = CATALOG.maintenance_session;
  assert.ok(s, "falta maintenance_session en el catálogo");
  assert.deepEqual(s.opened_by, ["admin"]);
  assert.equal(s.max_duration_s, 1800);
  assert.equal(s.max_commands, 30);
  assert.ok(s.max_result_bytes > 0 && s.max_result_bytes <= 8192);
  assert.deepEqual([...s.commands].sort(), [
    "diag_clock", "diag_network", "diag_queue_status", "diag_sensor_read", "diag_service_status", "diag_system_status", "diag_tail_logs",
    "flush_queue", "restart_service", "sync_time",
  ]);
});

test("CP-01 F5 · órdenes de diagnóstico derivadas: sin sesión, con orden libre, con ruta o con más de 100 líneas se rechazan", () => {
  const base = cmd("diag-tail-logs-session.json");
  const noSession = clone(base); delete noSession.params.session_id;
  const free = clone(base); free.params.command = "cat /etc/passwd";
  const shell = clone(base); shell.type = "shell"; shell.params = { session_id: base.params.session_id, session_expires_at: base.params.session_expires_at };
  const path = clone(base); path.params.path = "/var/log/syslog";
  const many = clone(base); many.params.lines = 101;
  const ok100 = clone(base); ok100.params.lines = 100;
  const mode = cmd("set-mode-event.json"); const badMode = clone(mode); badMode.params.mode = "turbo";
  const id = DIRS.command;
  const errs = nodeErrors([noSession, free, shell, path, many, ok100, badMode].map((doc) => ({ schema: id, doc })));
  ["sin sesión", "orden libre", "tipo shell", "ruta de archivo", "101 líneas"].forEach((n, i) => assert.ok(errs[i].length > 0, `${n} debería rechazarse`));
  assert.deepEqual(errs[5], [], "100 líneas está dentro del límite");
  assert.ok(errs[6].length > 0, "un modo desconocido debería rechazarse");
});

// El sobre tolera campos desconocidos (X-02); la ausencia de clave privada en otros campos la comprueba el emulador (R7).
test("CP-01 F5 · la CSR lleva solo clave pública: un PEM con clave privada o mayor de 2048 B se rechaza", () => {
  const csr = read(join(EXAMPLES, "cert-csr", "valid", "csr-ec-p256.json"));
  const appended = clone(csr);
  // Las cabeceras se arman en ejecución para no dejar un literal con forma de clave privada (gitleaks).
  const pem = (label: string) => `${"-".repeat(5)}BEGIN ${label}${"-".repeat(5)}\nMHcCAQEEIA==\n${"-".repeat(5)}END ${label}${"-".repeat(5)}\n`;
  appended.csr_pem += pem(["EC", "PRIVATE", "KEY"].join(" "));
  const swapped = clone(csr);
  swapped.csr_pem = pem(["PRIVATE", "KEY"].join(" "));
  const big = clone(csr);
  big.csr_pem = "-----BEGIN CERTIFICATE REQUEST-----\n" + "A".repeat(2100) + "\n-----END CERTIFICATE REQUEST-----\n";
  const errs = nodeErrors([csr, appended, swapped, big].map((doc) => ({ schema: DIRS["cert-csr"], doc })));
  assert.deepEqual(errs[0], []);
  assert.ok(errs[1].length > 0, "CSR con clave privada añadida debería rechazarse");
  assert.ok(errs[2].length > 0, "clave privada en lugar de CSR debería rechazarse");
  assert.ok(errs[3].length > 0, "CSR mayor de 2048 B debería rechazarse");
});

test("CP-01 F5 · AsyncAPI ≥ 1.3.0 declara la CSR por Basic Ingest y el certificado emitido, ambos con {node_id}", () => {
  const doc = yamlJson(join(CONTRACTS, "asyncapi", "node-messaging.asyncapi.yaml"));
  const [ma, mi] = String(doc.info.version).split(".").map(Number);
  assert.ok(ma > 1 || (ma === 1 && mi >= 3), `versión ${doc.info.version}`);
  const addrs = Object.values<any>(doc.channels ?? {}).map((c) => String(c.address ?? ""));
  const csr = addrs.find((a) => a.startsWith("$aws/rules/") && a.endsWith("/csr"));
  const issued = addrs.find((a) => /\/cert\/issued$/.test(a));
  assert.ok(csr && csr.includes("{node_id}"), "falta el canal de la CSR por Basic Ingest");
  assert.ok(issued && issued.includes("{node_id}"), "falta el canal del certificado emitido");
});
