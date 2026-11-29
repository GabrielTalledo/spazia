// FE-07 · RF-10 · Reservas semanales (SPEC-025 R5, R7; INV-04). Escenario protegido: lo mantiene `qa`.
// Intención: cada ocurrencia pasa por la restricción de exclusión; la respuesta informa creadas y conflictos; cancelar la
// serie cancela solo lo futuro y libera la franja; un tercero no puede cancelar la serie ajena.
// Presupuesto: ≤ 3 min. Entorno y orden de ejecución: ver SPEC-025_f5-booking-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { actor, api, type Core } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, bookableSite, dayAhead, addDays, weeklySeries, slot, reserve, startedAgo, sql, num, overlaps, brief } from "./SPEC-025_f5-booking-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("FE-07")) core = await boot(); });
after(() => core?.stop());

test("FE-07 · seis ocurrencias con la tercera ocupada por un cierre: cinco creadas, un conflicto, ninguna superposición", { skip: skipOf("FE-07"), timeout: 180_000 }, async () => {
  const site = await bookableSite(core!);
  const u = actor("user"), other = actor("user");
  const first = dayAhead(1), third = addDays(first, 14);
  const closure = await api(core!, "POST", `/api/v1/spaces/${site.spaceId}/closures`, site.op,
    { ...slot(15), reason: "maintenance", description: "Mantenimiento programado", notify_affected: false });
  assert.equal(closure.status, 201, `cierre: ${brief(closure)}`);

  const r = await weeklySeries(core!, u, site.spaceId, first, 6);
  assert.equal(r.status, 201, `serie: ${brief(r)}`);
  assert.equal(r.body.created.length, 5, brief(r));
  assert.equal(r.body.conflicts.length, 1, brief(r));
  assert.equal(r.body.pending.length, 0);
  assert.deepEqual([r.body.conflicts[0].occurs_on, r.body.conflicts[0].conflict_code], [third, "slot_taken"]);
  assert.equal(r.body.series.occurrences.length, 6);
  const id = r.body.series.series_id;
  assert.ok(r.body.created.every((o: any) => o.reservation_id));
  assert.equal(num(`SELECT count(*) FROM reservation WHERE series_id='${id}' AND status='confirmed'`), 5);
  assert.equal(overlaps(site.spaceId), 0);

  const url = `/api/v1/spaces/${site.spaceId}/reservation-series/${id}/cancel`;
  const intruder = await api(core!, "POST", url, other);
  assert.ok([403, 404].includes(intruder.status), `un tercero no cancela la serie: ${brief(intruder)}`);

  const done = r.body.created[0];
  startedAgo(done.reservation_id, 24 * 60);
  sql(`UPDATE reservation_series_occurrence o SET starts_at = r.starts_at, ends_at = r.ends_at FROM reservation r
        WHERE r.reservation_id = o.reservation_id AND r.reservation_id='${done.reservation_id}';`);
  const c = await api(core!, "POST", url, u);
  assert.equal(c.status, 200, brief(c));
  assert.equal(c.body.cancelled.length, 4, brief(c));
  assert.deepEqual(c.body.kept.map((k: any) => k.reason), ["past"], brief(c));
  assert.equal(num(`SELECT count(*) FROM reservation WHERE series_id='${id}' AND status='confirmed'`), 1);
  const second = r.body.created[1];
  const again = await reserve(core!, other, site.spaceId, { starts_at: second.starts_at, ends_at: second.ends_at });
  assert.equal(again.status, 201, `la franja cancelada vuelve a estar libre: ${brief(again)}`);
  assert.equal(overlaps(site.spaceId), 0);
});
