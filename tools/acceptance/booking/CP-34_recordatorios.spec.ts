// CP-34 · FE-04 · Recordatorios con series y lista de espera (SPEC-025 R23). Escenario protegido: lo mantiene `qa`.
// Intención: cada ocurrencia de una serie y la reserva nacida de una oferta aceptada tienen su recordatorio; sale una vez.
// Presupuesto: ≤ 4 min. Entorno y orden de ejecución: ver SPEC-025_f5-booking-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { actor, api, sleep, waitFor, type Core } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, bookableSite, slot, reserve, dayAhead, weeklySeries, myWaitlist, notices, forceTask, sql, num, brief } from "./SPEC-025_f5-booking-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("CP-34")) core = await boot(); });
after(() => core?.stop());

const list = (ids: string[]) => ids.map((i) => `'${i}'`).join(",");
const planned = (ids: string[]) => num(`SELECT count(*) FROM reservation_reminder WHERE reservation_id IN (${list(ids)}) AND state='scheduled'`);
const due = (ids: string[]) => sql(`UPDATE reservation_reminder SET due_at = now() - interval '1 second' WHERE state='scheduled' AND reservation_id IN (${list(ids)});`);

test("CP-34 · un recordatorio por ocurrencia de la serie, sin duplicados", { skip: skipOf("CP-34"), timeout: 180_000 }, async () => {
  const site = await bookableSite(core!);
  const u = actor("user");
  const r = await weeklySeries(core!, u, site.spaceId, dayAhead(3), 3);
  assert.equal(r.status, 201, brief(r));
  const ids: string[] = r.body.created.map((o: any) => o.reservation_id);
  assert.equal(ids.length, 3, brief(r));
  await waitFor("tres recordatorios programados", () => planned(ids), (n) => n === 3, 60_000);
  due(ids);
  const mine = async () => (await notices(core!, u, "reminder")).filter((n) => ids.includes(n.source_id)).map((n) => n.source_id);
  await waitFor("los tres recordatorios", mine, (x) => new Set(x).size === 3, 60_000);
  await sleep(9_000);
  assert.deepEqual((await mine()).sort(), [...ids].sort(), "uno por ocurrencia, también tras otros ciclos");
});

test("CP-34 · la reserva creada al aceptar una oferta tiene su recordatorio", { skip: skipOf("CP-34"), timeout: 240_000 }, async () => {
  const site = await bookableSite(core!);
  const a = actor("user"), b = actor("user");
  const s = slot(4);
  const held = await reserve(core!, a, site.spaceId, s);
  assert.equal(held.status, 201, brief(held));
  const queued = await api(core!, "POST", `/api/v1/spaces/${site.spaceId}/waitlist`, b, s);
  assert.equal(queued.status, 201, brief(queued));
  const cancel = await api(core!, "POST", `/api/v1/spaces/${site.spaceId}/reservations/${held.body.reservation_id}/cancel`, a);
  assert.ok(cancel.status < 300, brief(cancel));
  forceTask("waitlist_offers");
  const id = queued.body.waitlist_entry_id;
  await waitFor("la oferta", () => myWaitlist(core!, b, id), (e) => e?.status === "offered", 90_000);
  const ok = await api(core!, "POST", `/api/v1/spaces/${site.spaceId}/waitlist/${id}/accept`, b);
  assert.equal(ok.status, 200, brief(ok));
  const ids = [ok.body.reservation_id as string];
  await waitFor("el recordatorio programado", () => planned(ids), (n) => n === 1, 60_000);
  due(ids);
  const mine = async () => (await notices(core!, b, "reminder")).filter((n) => n.source_id === ids[0]).length;
  await waitFor("el recordatorio", mine, (n) => n === 1, 60_000);
});
