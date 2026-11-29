// FE-10 · Eventos con cupo (SPEC-025 R1 a R4, R13). Escenario protegido: lo mantiene `qa`.
// Intención: el aforo no se excede ni con solicitudes simultáneas; no hay doble inscripción; la baja ofrece el cupo a la
// espera y lo retiene; los nombres de inscritos solo los ve quien gestiona el espacio.
// Presupuesto: ≤ 5 min. Entorno y orden de ejecución: ver SPEC-025_f5-booking-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { actor, api, scalar, waitFor, type Core, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, bookableSite, slot, myWaitlist, forceTask, num, brief, type Site } from "./SPEC-025_f5-booking-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("FE-10")) core = await boot(); });
after(() => core?.stop());

async function event(site: Site, daysAhead: number, capacity: number): Promise<string> {
  const r = await api(core!, "POST", `/api/v1/spaces/${site.spaceId}/events`, site.op,
    { ...slot(daysAhead), title: `Encuentro ${daysAhead}`, is_public: true, capacity, registration_open: true });
  assert.equal(r.status, 201, `alta de evento: ${brief(r)}`);
  return r.body.event_id;
}
const base = (spaceId: string, eventId: string) => `/api/v1/spaces/${spaceId}/events/${eventId}/registrations`;
const join = (who: Actor, spaceId: string, eventId: string) => api(core!, "POST", base(spaceId, eventId), who, {});
const counters = (eventId: string) => scalar(`SELECT registered_count || '/' || held_count FROM event WHERE event_id='${eventId}'`);
const rows = (eventId: string) => num(`SELECT count(*) FROM event_registration WHERE event_id='${eventId}' AND status='registered'`);

test("FE-10 · 20 inscripciones simultáneas sobre el último cupo: una sola entra, el aforo no se excede", { skip: skipOf("FE-10"), timeout: 240_000 }, async () => {
  const site = await bookableSite(core!);
  const early = [actor("user"), actor("user")];
  const rush = Array.from({ length: 20 }, () => actor("user"));
  for (let rep = 0; rep < 5; rep++) {
    const ev = await event(site, 2 + rep, 3);
    for (const u of early) assert.equal((await join(u, site.spaceId, ev)).status, 201);
    const res = await Promise.all(rush.map((u) => join(u, site.spaceId, ev)));
    const ok = res.filter((r) => r.status === 201).length;
    const full = res.filter((r) => r.status === 409 && r.body?.code === "event_full").length;
    assert.deepEqual([ok, full], [1, 19], `repetición ${rep}: ${JSON.stringify(res.map((r) => `${r.status}:${r.body?.code ?? ""}`))}`);
    assert.equal(counters(ev), "3/0");
    assert.equal(rows(ev), 3);
  }
});

test("FE-10 · sin doble inscripción; la baja ofrece el cupo a la espera, lo retiene y aceptar no excede el aforo", { skip: skipOf("FE-10"), timeout: 180_000 }, async () => {
  const site = await bookableSite(core!);
  const a = actor("user"), b = actor("user"), w = actor("user"), late = actor("user");
  const ev = await event(site, 10, 2);
  const waitlist = `/api/v1/spaces/${site.spaceId}/waitlist`;
  const first = await join(a, site.spaceId, ev);
  assert.equal(first.status, 201, brief(first));
  const dup = await join(a, site.spaceId, ev);
  assert.deepEqual([dup.status, dup.body?.code], [409, "already_registered"]);
  assert.equal(counters(ev), "1/0");
  const early = await api(core!, "POST", waitlist, w, { event_id: ev });
  assert.deepEqual([early.status, early.body?.code], [409, "seats_available"]);
  assert.equal((await join(b, site.spaceId, ev)).status, 201);

  const queued = await api(core!, "POST", waitlist, w, { event_id: ev });
  assert.equal(queued.status, 201, brief(queued));
  assert.equal((await api(core!, "GET", base(site.spaceId, ev), a)).status, 403, "un usuario no lista inscritos");
  const listed = await api(core!, "GET", base(site.spaceId, ev), site.op);
  assert.equal(listed.status, 200, brief(listed));
  assert.equal(listed.body.items.filter((i: any) => i.status === "registered").length, 2);

  const cancel = await api(core!, "POST", `${base(site.spaceId, ev)}/${first.body.registration_id}/cancel`, a);
  assert.equal(cancel.status, 200, brief(cancel));
  forceTask("waitlist_offers");
  const id = queued.body.waitlist_entry_id;
  await waitFor("la oferta del cupo", () => myWaitlist(core!, w, id), (e) => e?.status === "offered", 90_000);
  assert.equal(counters(ev), "1/1", "el cupo ofrecido queda retenido");
  const jumped = await join(late, site.spaceId, ev);
  assert.deepEqual([jumped.status, jumped.body?.code], [409, "event_full"], "nadie se adelanta a la oferta");

  const accepted = await api(core!, "POST", `${waitlist}/${id}/accept`, w);
  assert.equal(accepted.status, 200, brief(accepted));
  assert.ok(accepted.body.event_registration_id, "la aceptación entrega la inscripción");
  assert.equal(counters(ev), "2/0");
  assert.equal(rows(ev), 2);
});
