// SPEC-001 R7 y R8 · Exclusión de franjas de calendario y de asignaciones de nodo (data-model §3.2 y §3.5; 03 D-04).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: la base impide por sí sola el solape (SQLSTATE 23P01), aun con solicitudes simultáneas.
// Ejecución: node --experimental-strip-types --test tools/acceptance/backend/SPEC-001_schema-exclusion.spec.ts
import { test, after } from "node:test";
import assert from "node:assert/strict";
import { expectRejected, expectAccepted, run, runAsync, uuid, space, node, assignment } from "./SPEC-001_schema-support.spec.ts";

const slot = (s: string, range: string, kind = "reservation", status = "active", id = uuid()) =>
  `INSERT INTO calendar_slot (calendar_slot_id,space_id,slot,kind,status,created_at,updated_at)
   VALUES ('${id}','${s}',${range},'${kind}','${status}',now(),now());`;
const T = (h: number) => `timestamptz '2031-06-01 ${String(h).padStart(2, "0")}:00+00'`;
const r = (a: number, b: number) => `tstzrange(${T(a)}, ${T(b)}, '[)')`;

test("SPEC-001 R7 · una franja activa que se solapa con otra del mismo espacio se rechaza con 23P01", () => {
  const s = uuid();
  expectRejected(space(s) + slot(s, r(10, 12)), slot(s, r(11, 13)), "23P01", /ex_calendar_slot_overlap/, "solape parcial");
  expectRejected(space(s) + slot(s, r(10, 12)), slot(s, r(10, 12)), "23P01", /ex_calendar_slot_overlap/, "misma franja");
});

test("SPEC-001 R7 · un cierre sobre una reserva activa se rechaza (una sola tabla de franjas)", () => {
  const s = uuid();
  expectRejected(space(s) + slot(s, r(10, 12), "reservation"), slot(s, r(9, 11), "closure"), "23P01", /ex_calendar_slot_overlap/, "cierre sobre reserva");
});

test("SPEC-001 R7 · franjas contiguas, de otro espacio o no activas no chocan", () => {
  const a = uuid(), b = uuid();
  const setup = space(a) + space(b) + slot(a, r(10, 12));
  expectAccepted(setup, slot(a, r(12, 14)), "contigua [12,14)");
  expectAccepted(setup, slot(b, r(10, 12)), "mismo horario en otro espacio");
  expectAccepted(setup, slot(a, r(11, 13), "reservation", "cancelled"), "franja cancelada solapada");
  expectAccepted(setup + slot(a, r(11, 13), "reservation", "cancelled"), slot(a, r(10, 12), "reservation", "released"), "franja liberada solapada");
});

const created: string[] = [];
after(() => {
  for (const s of created) run(`DELETE FROM calendar_slot WHERE space_id = '${s}'; DELETE FROM space WHERE space_id = '${s}';`);
});

test("SPEC-001 R7 · 20 solicitudes simultáneas por la misma franja dejan exactamente 1 activa; las otras 19 fallan con 23P01", async () => {
  const s = uuid();
  created.push(s);
  const prep = run(space(s));
  assert.equal(prep.status, 0, `no se pudo crear el espacio de prueba: ${prep.err}`);
  const go = new Date(Date.now() + 6000).toISOString(); // arranque común: todas esperan al mismo instante
  const worker = () => runAsync(`\\set VERBOSITY verbose
\\set ON_ERROR_STOP off
SELECT pg_sleep(greatest(0, extract(epoch FROM (timestamptz '${go}' - clock_timestamp()))));
${slot(s, r(10, 12))}`);
  const results = await Promise.all(Array.from({ length: 20 }, worker));
  const ok = results.filter((x) => !/ERROR:/.test(x.err)).length;
  // Con solicitudes simultáneas PostgreSQL puede resolver el choque como 23P01 o como 40P01 (deadlock entre inserciones que esperan a la ganadora); ambas son rechazos.
  const rejected = results.filter((x) => /ERROR:\s+(23P01|40P01):/.test(x.err)).length;
  assert.equal(ok, 1, "exactamente una solicitud debe tener éxito");
  assert.equal(rejected, 19, `las otras 19 deben ser rechazadas (23P01 o 40P01); errores: ${results.map((x) => x.err.match(/ERROR:\s+(\w{5})/)?.[1]).filter(Boolean).join(",")}`);
  const active = run(`SELECT count(*) FROM calendar_slot WHERE space_id = '${s}' AND status = 'active';`);
  assert.equal(active.out.trim(), "1", "debe existir una sola franja activa");
});

const open = "tstzrange(timestamptz '2031-01-01 00:00+00', NULL)";
const closed = (a: string, b: string) => `tstzrange(timestamptz '${a}+00', timestamptz '${b}+00', '[)')`;

test("SPEC-001 R8 · un nodo no puede estar en dos espacios con periodos solapados (23P01)", () => {
  const n = uuid(), a = uuid(), b = uuid();
  expectRejected(space(a) + space(b) + node(n) + assignment(n, a, open), assignment(n, b, closed("2031-02-01 00:00", "2031-03-01 00:00")), "23P01", /ex_node_assignment_node/, "nodo en dos espacios");
});

test("SPEC-001 R8 · un espacio no puede tener dos nodos a la vez (23P01)", () => {
  const n1 = uuid(), n2 = uuid(), s = uuid();
  expectRejected(space(s) + node(n1) + node(n2) + assignment(n1, s, open), assignment(n2, s, open), "23P01", /ex_node_assignment_space/, "espacio con dos nodos");
});

test("SPEC-001 R8 · periodos consecutivos sí se aceptan (reasignación sin solape)", () => {
  const n = uuid(), a = uuid(), b = uuid();
  const setup = space(a) + space(b) + node(n) + assignment(n, a, closed("2031-01-01 00:00", "2031-02-01 00:00"));
  expectAccepted(setup, assignment(n, b, "tstzrange(timestamptz '2031-02-01 00:00+00', NULL)"), "nodo pasa de A a B tras cerrar A");
});
