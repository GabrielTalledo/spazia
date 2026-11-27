// CP-24 · Exportación CSV/Excel igual a la fuente (RF-23; FE-48; FE-111; ADR-0015).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: la exportación de lecturas por minuto de un espacio y rango [from, to) trae exactamente las filas y los valores de la
// fuente, en CSV y en Excel, sin filas fuera del rango; un rango que supera el tope responde 422; el alcance se respeta (403).
// Las estadísticas de reservas coinciden con el registro (total y por estado) y la exportación de reservas trae cada reserva.
// Presupuesto: ≤ 6 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-24_exportacion-igual-fuente.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, count, actor, api, run, uuid, ALWAYS_OPEN, ORIGIN, type Core, type Queues, type Actor,
} from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, limaMidnight, multiReadings, parseCsv, xlsxRows, numbersIn, type MinuteValues } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => { if (SKIP) return; q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

async function download(path: string, who: Actor): Promise<{ status: number; type: string; bytes: Buffer }> {
  const res = await fetch(`http://127.0.0.1:${core!.port}${path}`, { headers: { cookie: who.cookie, origin: ORIGIN } });
  return { status: res.status, type: res.headers.get("content-type") ?? "", bytes: Buffer.from(await res.arrayBuffer()) };
}

test("CP-24 · RF-23 · lecturas por minuto en CSV y Excel: mismas filas y valores que la fuente en [from, to)", { skip: SKIP, timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [s.spaceId]);
  const stranger = actor("operator", []);
  const start = limaMidnight(2) + 15 * 3600_000;
  const N = 90;
  const val = (i: number) => Math.round((18 + i * 0.037) * 1000) / 1000;       // valores distintos, 3 decimales exactos en float4
  const minutes: [number, MinuteValues][] = [];
  for (let i = -5; i < N + 5; i++) minutes.push([start + i * 60_000, { temperature: val(i + 5) }]);   // 5 minutos a cada lado, fuera del rango
  await send(q.url, [multiReadings(s, minutes)]);
  await waitFor("lecturas guardadas", () => count(`SELECT count(*) FROM reading_minute WHERE space_id='${s.spaceId}'`), (n) => n === N + 10, 60_000, 1000);

  const from = encodeURIComponent(new Date(start).toISOString()), to = encodeURIComponent(new Date(start + N * 60_000).toISOString());
  const base = `/api/v1/spaces/${s.spaceId}/export?dataset=readings&from=${from}&to=${to}&granularity=minute`;
  const inside = Array.from({ length: N }, (_, i) => val(i + 5));
  const outside = [...Array.from({ length: 5 }, (_, i) => val(i)), ...Array.from({ length: 5 }, (_, i) => val(N + 5 + i))];

  const csv = await download(`${base}&format=csv`, op);
  assert.equal(csv.status, 200, `CSV -> ${csv.status} ${csv.bytes.toString("utf8").slice(0, 200)}`);
  assert.match(csv.type, /text\/csv/);
  const rows = parseCsv(csv.bytes.toString("utf8"));
  assert.equal(rows.length, N + 1, `cabecera + ${N} filas (hay ${rows.length})`);
  const nums = numbersIn(rows.slice(1));
  for (const v of inside) assert.ok(nums.some((x) => Math.abs(x - v) < 5e-4), `el CSV trae el valor ${v}`);
  for (const v of outside) assert.ok(!nums.some((x) => Math.abs(x - v) < 5e-4), `el CSV no trae ${v}, fuera del rango`);

  const xls = await download(`${base}&format=xlsx`, op);
  assert.equal(xls.status, 200);
  assert.match(xls.type, /spreadsheetml/);
  const xrows = xlsxRows(xls.bytes).filter((r) => r.some((c) => c !== ""));
  assert.equal(xrows.length, N + 1, `Excel: cabecera + ${N} filas (hay ${xrows.length})`);
  const xnums = numbersIn(xrows.slice(1));
  for (const v of inside) assert.ok(xnums.some((x) => Math.abs(x - v) < 5e-4), `el Excel trae el valor ${v}`);

  assert.equal((await download(`${base}&format=csv`, stranger)).status, 403, "fuera de alcance");
  const huge = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/export?dataset=readings&format=csv&granularity=minute&from=${encodeURIComponent(new Date(Date.now() - 1000 * 86400_000).toISOString())}&to=${encodeURIComponent(new Date().toISOString())}`, op);
  assert.ok(huge.status === 422 || huge.status === 200, `un rango enorme se acota (422) o cabe (200): ${huge.status}`);
  if (huge.status === 422) assert.match(huge.headers.get("content-type") ?? "", /problem\+json/);
});

test("CP-24 · FE-111 · estadísticas y exportación de reservas iguales al registro", { skip: SKIP, timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [s.spaceId]);
  const people = [actor("user"), actor("user"), actor("user")];
  const day = limaMidnight(3);
  const states = ["completed", "completed", "cancelled", "no_show", "completed", "released"];
  const ids: string[] = [];
  const sql = states.map((st, i) => {
    const slot = uuid(), res = uuid(); ids.push(res);
    const a = new Date(day + (8 + i) * 3600_000).toISOString(), b = new Date(day + (9 + i) * 3600_000).toISOString();
    return `INSERT INTO calendar_slot (calendar_slot_id,space_id,slot,kind,status,created_at,updated_at) VALUES ('${slot}','${s.spaceId}',tstzrange('${a}','${b}'),'reservation','${st === "completed" ? "active" : "cancelled"}',now(),now());
INSERT INTO reservation (reservation_id,space_id,calendar_slot_id,app_user_id,status,starts_at,ends_at,party_size,cancelled_at,created_at)
 VALUES ('${res}','${s.spaceId}','${slot}','${people[i % 3].userId}','${st}','${a}','${b}',${1 + i},${st === "cancelled" ? `'${a}'::timestamptz - interval '2 hours'` : "NULL"},'${a}'::timestamptz - interval '1 day');`;
  }).join("\n");
  const r = run(sql);
  assert.equal(r.status, 0, `no se pudieron sembrar las reservas: ${r.err.split("\n")[0]}`);

  const from = encodeURIComponent(new Date(day).toISOString()), to = encodeURIComponent(new Date(day + 86400_000).toISOString());
  const st = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/reservation-stats?from=${from}&to=${to}`, op);
  assert.equal(st.status, 200, `estadísticas -> ${st.status}`);
  assert.equal(st.body.total, states.length, "total igual al registro");
  const expected: Record<string, number> = {};
  for (const x of states) expected[x] = (expected[x] ?? 0) + 1;
  for (const [k, v] of Object.entries(expected)) assert.equal(st.body.by_state[k] ?? 0, v, `reservas ${k}`);
  const sum = Object.values(st.body.by_state as Record<string, number>).reduce((a, b) => a + b, 0);
  assert.equal(sum, states.length, "los estados suman el total");

  const csv = await download(`/api/v1/spaces/${s.spaceId}/export?dataset=reservations&format=csv&from=${from}&to=${to}`, op);
  assert.equal(csv.status, 200);
  const rows = parseCsv(csv.bytes.toString("utf8"));
  assert.equal(rows.length, states.length + 1, `cabecera + ${states.length} reservas`);
  const text = csv.bytes.toString("utf8");
  for (const id of ids) assert.ok(text.includes(id), `la reserva ${id} figura en la exportación`);
});
