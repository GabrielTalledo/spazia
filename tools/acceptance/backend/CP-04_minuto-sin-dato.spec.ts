// CP-04 · Minuto sin dato: nulos con n = 0, nunca 0 (SPEC-006 R16; INV-03; RNF-05; VI-04; 03 D-05 L557–L570).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: la marca de falta es la fila con n = 0 y medidas nulas; el núcleo no inventa minutos ausentes ni escribe 0 por un nulo,
// y los agregados de hora y día llevan su n sin diluirse con ceros. La parte «la serie dice sin dato» es de LOTE-F1-05.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-04_minuto-sin-dato.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, queueTotal, readingsMsg, stat, NO_DATA, scalar, count, type Queues, type Core, type Site } from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const HOUR = 3600000;
const m = (s: Site, code: string, where = "true") =>
  `FROM reading_minute m JOIN variable_catalog v USING (variable_id) WHERE m.space_id='${s.spaceId}' AND v.code='${code}' AND ${where}`;

test("CP-04 · R16/INV-03 · un minuto sin lecturas de humedad se guarda con n = 0 y nulos, y los demás datos del mensaje no se pierden", async () => {
  const s = seedSite({ variables: ["temperature", "relative_humidity"] });
  const received = Date.now();
  const h1 = Math.floor((received - 5 * HOUR) / HOUR) * HOUR;          // una hora entera pasada
  const rule = { nodeId: s.nodeId, receivedAtMs: received };
  const mk = (ts: number, temp: ReturnType<typeof stat>, hum: ReturnType<typeof stat>) => ({
    ...readingsMsg(rule, { minutes: [[ts, temp]], extra: {} }),
    readings: [{ ts: new Date(ts).toISOString().replace(/\.\d{3}Z$/, "Z"), values: { temperature: temp, relative_humidity: hum } }],
  });
  await send(q.url, [
    mk(h1 + 0 * 60000, stat(24, 6), stat(60, 6)),
    mk(h1 + 1 * 60000, stat(25, 6), NO_DATA),            // humedad sin muestras (sensor en falla)
    mk(h1 + 3 * 60000, stat(26, 6), stat(70, 4)),        // el minuto h1+2 no se envía: es hueco, no fila
  ]);
  await waitFor("minutos guardados", () => count(`SELECT count(*) ${m(s, "temperature")}`), (n) => n === 3, 120_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 60_000);
  // La falta es una fila con n = 0 y nulos.
  assert.equal(scalar(`SELECT n||'|'||(mean IS NULL)||'|'||(min IS NULL)||'|'||(max IS NULL) ${m(s, "relative_humidity", `m.ts = to_timestamp(${(h1 + 60000) / 1000})`)}`), "0|true|true|true");
  // Nunca un cero en lugar de un nulo, en ninguna tabla de lecturas.
  assert.equal(count(`SELECT count(*) FROM reading_minute WHERE space_id='${s.spaceId}' AND (mean = 0 OR min = 0 OR max = 0)`), 0, "reading_minute sin ceros");
  assert.equal(count(`SELECT count(*) FROM reading_hour WHERE space_id='${s.spaceId}' AND (mean = 0 OR min = 0 OR max = 0)`), 0, "reading_hour sin ceros");
  assert.equal(count(`SELECT count(*) FROM reading_day WHERE space_id='${s.spaceId}' AND (mean = 0 OR min = 0 OR max = 0)`), 0, "reading_day sin ceros");
  // El núcleo no fabrica el minuto ausente.
  assert.equal(count(`SELECT count(*) ${m(s, "temperature", `m.ts = to_timestamp(${(h1 + 2 * 60000) / 1000})`)}`), 0, "el minuto no enviado no tiene fila");
  // La temperatura del mismo mensaje se guardó.
  assert.equal(scalar(`SELECT round(mean::numeric,1) ${m(s, "temperature", `m.ts = to_timestamp(${(h1 + 60000) / 1000})`)}`), "25.0");
  // La hora de humedad cuenta solo las muestras reales: n = 6 + 0 + 4 = 10 y media ponderada (60·6 + 70·4)/10 = 64, no diluida por el minuto sin dato.
  const hour = scalar(`SELECT n||'|'||round(mean::numeric,1) FROM reading_hour h JOIN variable_catalog v USING (variable_id) WHERE h.space_id='${s.spaceId}' AND v.code='relative_humidity' AND h.hour = to_timestamp(${h1 / 1000})`);
  assert.equal(hour, "10|64.0", "reading_hour de humedad: n y media sobre muestras reales");
  assert.equal(scalar(`SELECT sum(n) FROM reading_day d JOIN variable_catalog v USING (variable_id) WHERE d.space_id='${s.spaceId}' AND v.code='relative_humidity'`), "10", "reading_day.n");
});

test("CP-04 · R16/INV-03 · una hora cuyos minutos no tienen datos nunca muestra media 0", async () => {
  const s = seedSite({ variables: ["relative_humidity"] });
  const received = Date.now();
  const h = Math.floor((received - 8 * HOUR) / HOUR) * HOUR;
  const rule = { nodeId: s.nodeId, receivedAtMs: received };
  await send(q.url, [0, 1, 2].map((i) => readingsMsg(rule, { variable: "relative_humidity", minutes: [[h + i * 60000, NO_DATA]] })));
  await waitFor("tres filas sin dato", () => count(`SELECT count(*) ${m(s, "relative_humidity")}`), (n) => n === 3, 120_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 60_000);
  assert.equal(count(`SELECT count(*) ${m(s, "relative_humidity", "m.n = 0 AND m.mean IS NULL")}`), 3);
  // El agregado puede no existir o existir con n = 0 y nulos; nunca con media 0 ni con n > 0.
  assert.equal(count(`SELECT count(*) FROM reading_hour WHERE space_id='${s.spaceId}' AND (n <> 0 OR mean IS NOT NULL OR min IS NOT NULL OR max IS NOT NULL)`), 0, "reading_hour sin dato");
  assert.equal(count(`SELECT count(*) FROM reading_day WHERE space_id='${s.spaceId}' AND (n <> 0 OR mean IS NOT NULL OR min IS NOT NULL OR max IS NOT NULL)`), 0, "reading_day sin dato");
});
