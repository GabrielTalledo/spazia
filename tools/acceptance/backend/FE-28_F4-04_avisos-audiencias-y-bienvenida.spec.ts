// FE-28 · FE-29 · FE-99 · CP-35 · Avisos con audiencia, vencimiento y composición de la bienvenida (SPEC-021; RF-13, RF-20; 03 D-17).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención:
//  - FE-28: un aviso llega solo a su audiencia (espacio o rango de reservas), se puede previsualizar el alcance,
//    el rango inválido y el correo sin audiencia se rechazan y los avisos creados generan notificación en la plataforma.
//  - FE-29 / CP-35: un aviso con vencimiento deja de mostrarse solo, sin intervención y sin reiniciar nada.
//  - FE-99: la bienvenida se compone de favoritos (máximo 6, solo visibles), condiciones, reservas y avisos vigentes.
// Compuerta: ACCEPT_F4=FE-28,FE-29,FE-99 (o all). Presupuesto: ≤ 8 min.
// Ejecución: ACCEPT_F4=all node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/FE-28_F4-04_avisos-audiencias-y-bienvenida.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, waitFor, actor, api, ALWAYS_OPEN, type Core, type Queues, type Actor } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "./SPEC-002_f3-support.spec.ts";
import { skipOf, isoDay } from "./SPEC-019_f4-support.spec.ts";

const ENV = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => {
  if (ENV) return;
  q = await createQueues();
  core = await startCore(q.url, { SPAZIA_ASSISTANT_PROVIDER: "none" });
});
after(() => core?.stop());

const H = 3600_000;
const notice = (over: Record<string, unknown> = {}) => ({ kind: "info", title: "Aviso de prueba", body: "Texto del aviso para las personas del espacio.", status: "published", ...over });
const mine = async (who: Actor, spaceId?: string) => ((await api(core!, "GET", `/api/v1/me/notices${spaceId ? `?space_id=${spaceId}` : ""}`, who)).body?.items ?? []) as any[];
const reserve = async (who: Actor, spaceId: string, startMs: number) =>
  api(core!, "POST", `/api/v1/spaces/${spaceId}/reservations`, who, { starts_at: new Date(startMs).toISOString(), ends_at: new Date(startMs + H).toISOString(), party_size: 2 });

test("CP-35 · FE-29 · un aviso vencido desaparece solo de «mis avisos» y del listado del espacio", { skip: skipOf("FE-29", ENV), timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [s.spaceId]), u = actor("user");
  const fav = await api(core!, "PUT", "/api/v1/me/favorite-spaces", u, { space_ids: [s.spaceId] });
  assert.equal(fav.status, 200);
  const made = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/notices`, op, notice({ expires_at: new Date(Date.now() + 45_000).toISOString(), audience: { kind: "space_users" } }));
  assert.equal(made.status, 201);
  const id = made.body.notice_id;
  assert.ok((await mine(u, s.spaceId)).some((n) => n.notice_id === id), "vigente: se ve");
  await waitFor("el aviso vence", async () => mine(u, s.spaceId), (xs) => !xs.some((n) => n.notice_id === id), 120_000, 3000);
  const listed = ((await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/notices`, u)).body?.items ?? []) as any[];
  assert.ok(!listed.some((n) => n.notice_id === id), "tampoco en el listado del espacio para usuarios");
});

test("FE-28 · la audiencia por rango de reservas alcanza solo a quien reservó dentro del rango; la de espacio, a quienes lo siguen o reservaron", { skip: skipOf("FE-28", ENV), timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [s.spaceId]);
  const fav = actor("user"), booked = actor("user"), none = actor("user"), cancelled = actor("user");
  await api(core!, "PUT", "/api/v1/me/favorite-spaces", fav, { space_ids: [s.spaceId] });
  const t0 = Date.now() + 26 * H;
  const r1 = await reserve(booked, s.spaceId, t0);
  assert.equal(r1.status, 201, "la reserva de prueba se crea");
  const r2 = await reserve(cancelled, s.spaceId, t0 + 2 * H);
  assert.equal(r2.status, 201);
  assert.ok([200, 204].includes((await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/reservations/${r2.body.reservation_id}/cancel`, cancelled)).status));
  const range = { kind: "reservation_range", from: new Date(t0 - H).toISOString(), to: new Date(t0 + 6 * H).toISOString() };
  const prev = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/notice-audience-preview`, op, { audience: range });
  assert.equal(prev.status, 200);
  assert.equal(prev.body.recipient_count, 1, "solo la reserva vigente dentro del rango");
  const created = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/notices`, op, notice({ audience: range }));
  assert.equal(created.status, 201);
  await waitFor("el aviso llega al reservante", () => mine(booked), (xs) => xs.length >= 1, 60_000, 2000);
  assert.equal((await mine(none)).length, 0, "quien no reservó no lo recibe");
  assert.equal((await mine(cancelled)).length, 0, "una reserva cancelada no cuenta");
  assert.equal((await mine(fav)).length, 0, "seguir el espacio no basta para un rango de reservas");
  const wide = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/notice-audience-preview`, op, { audience: { kind: "space_users" } });
  assert.ok(wide.body.recipient_count >= 2, "la audiencia de espacio incluye a quien lo sigue y a quien reservó");
  assert.ok(wide.body.recipient_count >= prev.body.recipient_count);
});

test("FE-28 · validaciones: rango inválido y correo sin audiencia dan 400; un usuario no publica avisos", { skip: skipOf("FE-28", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [s.spaceId]), u = actor("user");
  const now = Date.now();
  const bad = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/notice-audience-preview`, op, { audience: { kind: "reservation_range", from: new Date(now + 2 * H).toISOString(), to: new Date(now).toISOString() } });
  assert.equal(bad.status, 400);
  const mail = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/notices`, op, notice({ send_email: true }));
  assert.equal(mail.status, 400, "enviar por correo exige audiencia");
  assert.equal((await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/notices`, u, notice())).status, 403);
  assert.equal((await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/notice-audience-preview`, u, { audience: { kind: "space_users" } })).status, 403);
});

test("FE-99 · favoritos: máximo 6, sin espacios no visibles; la bienvenida reúne condiciones, reservas y avisos de esos espacios", { skip: skipOf("FE-99", ENV), timeout: 240_000 }, async () => {
  const sites = Array.from({ length: 7 }, () => seedSite({ status: "active", openingHours: ALWAYS_OPEN }));
  const draft = seedSite({ status: "draft" });
  const u = actor("user"), op = actor("operator", [sites[0].spaceId]);
  const ids = sites.map((x) => x.spaceId);
  const seven = await api(core!, "PUT", "/api/v1/me/favorite-spaces", u, { space_ids: ids });
  assert.equal(seven.status, 400);
  assert.match(JSON.stringify(seven.body), /too_many_favorites/);
  assert.equal((await api(core!, "PUT", "/api/v1/me/favorite-spaces", u, { space_ids: [draft.spaceId] })).status, 404, "un borrador no es visible");
  assert.equal((await api(core!, "PUT", "/api/v1/me/favorite-spaces", u, { space_ids: ids.slice(0, 6) })).status, 200);
  const favs = (await api(core!, "GET", "/api/v1/me/favorite-spaces", u)).body.items as any[];
  assert.deepEqual(favs.map((f) => f.space_id).sort(), ids.slice(0, 6).sort());
  assert.deepEqual(favs.map((f) => f.position).sort(), [1, 2, 3, 4, 5, 6]);
  await api(core!, "POST", `/api/v1/spaces/${sites[0].spaceId}/notices`, op, notice({ title: "Aviso para la bienvenida", audience: { kind: "space_users" } }));
  const r = await reserve(u, sites[1].spaceId, Date.now() + 30 * H);
  assert.equal(r.status, 201);
  await waitFor("aviso en la bienvenida", () => mine(u), (xs) => xs.some((n) => n.space_id === sites[0].spaceId), 60_000, 2000);
  assert.equal((await api(core!, "GET", "/api/v1/space-conditions", u)).status, 200);
  const res = (await api(core!, "GET", "/api/v1/me/reservations", u)).body;
  assert.ok(JSON.stringify(res).includes(sites[1].spaceId), "la reserva próxima aparece");
  assert.ok(isoDay(Date.now()).length === 10);
});
