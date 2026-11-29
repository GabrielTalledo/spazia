// CP-41 · FE-89 · Apagada 404; al encender, auditoría y 200 en el ámbito; POST 405; valores iguales a /series (SPEC-030 R13-R16).
// Escenario protegido: lo escribe y mantiene `qa`. Datos sintéticos sembrados en los agregados horarios (24 h con un hueco).
// Compuerta: ACCEPT_F5=CP-41 (o all). Presupuesto: ≤ 5 min.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { seedSite, iso, ALWAYS_OPEN, type Site, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { skipOf, enabled, boot, sql, num, brief, adminMfa, setSwitch, sta, ext, apiKey, makePublic, STA, type Rig } from "./SPEC-030_n4-support.spec.ts";

const SKIP = skipOf("CP-41");
let rig: Rig, adm: Actor;
before(async () => { if (enabled("CP-41")) rig = await boot(); });
after(async () => {
  if (rig && adm) await setSwitch(rig, adm, "sensorthings_facade", false).catch(() => {});
  rig?.stop();
});

const HOUR = 3_600_000;
const startOf = (phenomenonTime: string) => Date.parse(phenomenonTime.split("/")[0]);
const same = (x: unknown, y: unknown) => (x === null || y === null ? x === y : Math.abs(Number(x) - Number(y)) < 1e-3);

/** Sigue @iot.nextLink (relativo o absoluto) hasta la última página. */
async function allPages(path: string, key: string): Promise<{ items: any[]; pages: number }> {
  const items: any[] = [];
  let next: string | undefined = `${STA}${path}`, pages = 0;
  while (next && pages < 20) {
    const r = await ext(rig, next, key);
    assert.equal(r.status, 200, `${next}: ${brief(r)}`);
    items.push(...r.body.value);
    pages++;
    const link: string | undefined = r.body["@iot.nextLink"];
    next = link ? link.replace(/^https?:\/\/[^/]+/, "") : undefined;
  }
  return { items, pages };
}

test("CP-41 · FE-89 · interruptor, ámbito, solo lectura e igualdad con la serie pública en 24 h", { skip: SKIP, timeout: 240_000 }, async () => {
  const a: Site = seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: ["temperature"] });
  const out: Site = seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: ["temperature"] });
  makePublic(a.spaceId); makePublic(out.spaceId);
  adm = adminMfa();
  const key = await apiKey(rig, adm, [a.spaceId]);
  const to = Math.floor(Date.now() / HOUR) * HOUR, from = to - 24 * HOUR;
  const rows: string[] = [];
  for (let i = 1; i <= 24; i++) {
    if (i === 5) continue; // hueco: hora sin datos
    const mean = 18 + i * 0.25, n = 30 + i;
    rows.push(`('${a.spaceId}',(SELECT variable_id FROM variable_catalog WHERE code='temperature'),'${iso(to - i * HOUR)}',${mean * n},${mean - 1.5},${mean + 2},${mean},${n},now())`);
  }
  sql(`INSERT INTO reading_hour (space_id,variable_id,hour,sum,min,max,mean,n,computed_at) VALUES ${rows.join(",")};`);

  assert.equal((await sta(rig, "/Things", key)).status, 404, "apagada");
  assert.equal((await sta(rig, "/Things", key, "POST")).status, 404, "apagada también para POST");
  const audit = () => num(`SELECT count(*) FROM audit_log WHERE actor_id='${adm.userId}'`);
  const before = audit();
  await setSwitch(rig, adm, "sensorthings_facade", true);
  assert.equal(audit() - before, 1, "1 fila de auditoría al encender");
  const things = await sta(rig, "/Things", key);
  assert.equal(things.status, 200, brief(things));
  assert.deepEqual(things.body.value.map((t: any) => t["@iot.id"]), [a.spaceId]);
  const post = await sta(rig, "/Things", key, "POST");
  assert.equal(post.status, 405, brief(post));
  assert.equal(post.headers.get("allow"), "GET");

  const series = await ext(rig, `/api/public/v1/spaces/${a.spaceId}/series?variable=temperature&step=hour&from=${iso(from)}&to=${iso(to)}`, key);
  assert.equal(series.status, 200, brief(series));
  const points: any[] = series.body.points;
  assert.equal(points.length, 24, "24 horas en la serie pública");
  assert.equal(points.filter((p) => p.n > 0).length, 23, "la serie ve los datos sembrados");

  const ds = `${a.spaceId}~temperature`;
  const filter = `$filter=${encodeURIComponent(`phenomenonTime ge ${iso(from)} and phenomenonTime le ${iso(to)}`)}`;
  const obs = await sta(rig, `/Datastreams('${ds}')/Observations?${filter}&$count=true`, key);
  assert.equal(obs.status, 200, brief(obs));
  const inRange: any[] = obs.body.value.filter((o: any) => startOf(o.phenomenonTime) >= from && startOf(o.phenomenonTime) < to);
  assert.equal(inRange.length, 24, "una observación por hora del intervalo, incluida la hora sin datos");
  assert.ok(obs.body.value.every((o: any) => startOf(o.phenomenonTime) >= from - HOUR && startOf(o.phenomenonTime) <= to), "el filtro acota el intervalo");
  assert.equal(obs.body["@iot.count"], obs.body.value.length, "$count coincide");
  for (const p of points) {
    const o = inRange.find((x) => startOf(x.phenomenonTime) === Date.parse(p.ts));
    assert.ok(o, `falta la hora ${p.ts}`);
    assert.equal(o.phenomenonTime.split("/").length, 2, "phenomenonTime es el intervalo de la hora");
    assert.equal(Date.parse(o.phenomenonTime.split("/")[1]) - startOf(o.phenomenonTime), HOUR);
    assert.ok(same(o.result, p.mean), `media ${p.ts}: fachada ${o.result}, serie ${p.mean}`);
    assert.ok(same(o.parameters.min, p.min), `mínimo ${p.ts}: ${o.parameters.min} / ${p.min}`);
    assert.ok(same(o.parameters.max, p.max), `máximo ${p.ts}: ${o.parameters.max} / ${p.max}`);
    assert.equal(o.parameters.n, p.n, `n ${p.ts}`);
    assert.equal(o["@iot.id"], `${ds}~${Date.parse(p.ts) / 1000}`);
  }
  const hole = inRange.find((o) => startOf(o.phenomenonTime) === to - 5 * HOUR);
  assert.deepEqual([hole.result, hole.parameters.n], [null, 0], "sin dato es nulo, nunca cero");

  const paged = await allPages(`/Datastreams('${ds}')/Observations?${filter}&$top=5&$orderby=${encodeURIComponent("phenomenonTime desc")}`, key);
  assert.ok(paged.pages >= 5, `paginación de 5 en 5; páginas ${paged.pages}`);
  const times = paged.items.map((o) => startOf(o.phenomenonTime));
  assert.deepEqual(times, [...times].sort((x, y) => y - x), "orden descendente");
  assert.equal(new Set(times).size, times.length, "sin repetidos entre páginas");
  assert.equal(times.length, obs.body.value.length, "las páginas cubren el mismo conjunto");
  const one = inRange[0];
  const single = await sta(rig, `/Observations('${one["@iot.id"]}')`, key);
  assert.equal(single.status, 200, brief(single));
  assert.ok(same(single.body.result, one.result));

  assert.equal((await sta(rig, `/Datastreams('${out.spaceId}~temperature')/Observations`, key)).status, 404, "fuera del ámbito");
  await setSwitch(rig, adm, "sensorthings_facade", false);
  assert.equal((await sta(rig, "/Things", key)).status, 404, "apagada de nuevo");
});
