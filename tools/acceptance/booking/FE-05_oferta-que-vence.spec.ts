// FE-05 · Lista de espera (SPEC-025 R8 a R12; INV-04). Escenario protegido: lo mantiene `qa`.
// Intención: orden de llegada; la franja liberada se ofrece con vencimiento y aviso; nadie se adelanta; vencida, pasa al
// siguiente; dos aceptaciones simultáneas producen una sola reserva.
// Presupuesto: ≤ 5 min. Entorno y orden de ejecución: ver SPEC-025_f5-booking-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { actor, api, waitFor, type Core } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, bookableSite, slot, reserve, myWaitlist, notices, forceTask, sql, num, overlaps, brief } from "./SPEC-025_f5-booking-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("FE-05")) core = await boot(); });
after(() => core?.stop());

test("FE-05 · la oferta respeta el orden, vence, pasa al siguiente y se acepta una sola vez", { skip: skipOf("FE-05"), timeout: 300_000 }, async () => {
  const site = await bookableSite(core!);
  const [a, b, c, d] = [actor("user"), actor("user"), actor("user"), actor("user")];
  const s = slot(3);
  const waitlist = `/api/v1/spaces/${site.spaceId}/waitlist`;
  const held = await reserve(core!, a, site.spaceId, s);
  assert.equal(held.status, 201, brief(held));

  const free = await api(core!, "POST", waitlist, d, slot(3, 15));
  assert.deepEqual([free.status, free.body?.code], [409, "slot_available"]);
  const qb = await api(core!, "POST", waitlist, b, s);
  const qc = await api(core!, "POST", waitlist, c, s);
  assert.equal(qb.status, 201, brief(qb));
  assert.equal(qc.status, 201, brief(qc));
  assert.deepEqual([qb.body.status, qb.body.position, qc.body.position], ["waiting", 1, 2]);
  const twice = await api(core!, "POST", waitlist, b, s);
  assert.deepEqual([twice.status, twice.body?.code], [409, "already_waiting"]);

  const cancel = await api(core!, "POST", `/api/v1/spaces/${site.spaceId}/reservations/${held.body.reservation_id}/cancel`, a);
  assert.ok(cancel.status < 300, brief(cancel));
  forceTask("waitlist_offers");
  const idB = qb.body.waitlist_entry_id, idC = qc.body.waitlist_entry_id;
  const offered = await waitFor("la oferta al primero", () => myWaitlist(core!, b, idB), (e) => e?.status === "offered", 90_000);
  const minutes = (Date.parse(offered.offer_expires_at) - Date.parse(offered.offered_at)) / 60_000;
  assert.ok(minutes > 29 && minutes <= 31, `vencimiento de la oferta: ${minutes} min`);
  assert.equal((await myWaitlist(core!, c, idC)).status, "waiting", "solo hay una oferta a la vez");
  await waitFor("el aviso de la oferta", () => notices(core!, b, "waitlist_offer"), (n) => n.length >= 1, 60_000);

  const jumped = await reserve(core!, d, site.spaceId, s);
  assert.deepEqual([jumped.status, jumped.body?.code], [409, "waitlist_offer_pending"]);

  sql(`UPDATE waitlist_entry SET offered_at = now() - interval '40 minutes', offer_expires_at = now() - interval '10 minutes' WHERE waitlist_entry_id='${idB}';`);
  forceTask("waitlist_offers");
  await waitFor("la oferta al segundo", () => myWaitlist(core!, c, idC), (e) => e?.status === "offered", 90_000);
  assert.equal((await myWaitlist(core!, b, idB)).status, "expired");
  const tooLate = await api(core!, "POST", `${waitlist}/${idB}/accept`, b);
  assert.equal(tooLate.status, 409, brief(tooLate));

  const url = `${waitlist}/${idC}/accept`;
  const both = await Promise.all([api(core!, "POST", url, c), api(core!, "POST", url, c)]);
  assert.deepEqual(both.map((r) => r.status), [200, 200], both.map(brief).join(" | "));
  assert.ok(both[0].body.reservation_id);
  assert.equal(both[0].body.reservation_id, both[1].body.reservation_id);
  assert.equal(num(`SELECT count(*) FROM reservation WHERE space_id='${site.spaceId}' AND status='confirmed'`), 1);
  assert.equal(overlaps(site.spaceId), 0);
});
