// FE-34 · Aprobación de envíos masivos (SPEC-026 R1 a R3). Escenario protegido: lo mantiene `qa`.
// Intención: hasta 200 destinatarios reales sale sin aprobación; con 201 nada se encola hasta que un `admin` aprueba, una sola
// vez y con rastro de auditoría; al rechazar vuelve a borrador; publicar editando un borrador no esquiva la regla.
// Presupuesto: ≤ 5 min. Entorno y orden de ejecución: ver SPEC-026_f5-comms-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { seedSite, actor, api, scalar, sleep, waitFor, ALWAYS_OPEN, type Core, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, sql, num, brief } from "./SPEC-026_f5-comms-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("FE-34")) core = await boot(); });
after(() => core?.stop());

const AUDIENCE = { kind: "space_users" };
const preview = async (op: Actor, space: string): Promise<number> => {
  const r = await api(core!, "POST", `/api/v1/spaces/${space}/notice-audience-preview`, op, AUDIENCE);
  assert.equal(r.status, 200, brief(r));
  return r.body.recipient_count;
};
function addFavorites(space: string, n: number): void {
  const tag = randomBytes(5).toString("hex");
  sql(`
INSERT INTO app_user (app_user_id,issuer,subject,email,display_name,avatar_color,role,status,created_at,updated_at)
 SELECT gen_random_uuid(),'acc','bulk-${tag}-'||i,'bulk-${tag}-'||i||'@example.invalid','Persona de prueba','#336699','user','active',now(),now()
   FROM generate_series(1,${n}) i;
INSERT INTO favorite_space (app_user_id,space_id,position,created_at)
 SELECT app_user_id,'${space}',1,now() FROM app_user WHERE issuer='acc' AND subject LIKE 'bulk-${tag}-%';`);
}
/** Espacio cuya audiencia real (la que calcula el servidor) es exactamente `target`. */
async function audienceOf(target: number): Promise<{ space: string; op: Actor }> {
  const space = seedSite({ status: "active", openingHours: ALWAYS_OPEN }).spaceId;
  const op = actor("operator", [space]);
  addFavorites(space, target - 5);
  const have = await preview(op, space);
  assert.ok(have < target, `audiencia de partida inesperada: ${have}`);
  addFavorites(space, target - have);
  assert.equal(await preview(op, space), target);
  return { space, op };
}
const notice = (title: string, status: string) => ({ kind: "info", title, body: "Texto del aviso de prueba.", status, audience: AUDIENCE, send_email: false });
const queued = (id: string) => num(`SELECT count(*) FROM notification WHERE source_kind='notice' AND source_id='${id}'`);
const delivered = (id: string) => num(`SELECT count(*) FROM notification WHERE source_kind='notice' AND source_id='${id}' AND channel='platform'`);
const pendingFor = async (admin: Actor, subject: string) => {
  const r = await api(core!, "GET", "/api/v1/send-approvals?status=pending", admin);
  assert.equal(r.status, 200, brief(r));
  return r.body.items.find((a: any) => a.subject_id === subject);
};

test("FE-34 · con 200 destinatarios el aviso sale sin aprobación", { skip: skipOf("FE-34"), timeout: 240_000 }, async () => {
  const { space, op } = await audienceOf(200);
  const r = await api(core!, "POST", `/api/v1/spaces/${space}/notices`, op, notice("Aviso a doscientas personas", "published"));
  assert.equal(r.status, 201, brief(r));
  assert.equal(r.body.status, "published", brief(r));
  const id = r.body.notice_id;
  await waitFor("las 200 notificaciones", () => delivered(id), (n) => n === 200, 120_000);
  assert.equal(num(`SELECT count(*) FROM send_approval WHERE subject_id='${id}'`), 0);
});

test("FE-34 · con 201 nada se encola sin aprobación; aprueba solo el administrador y una sola vez", { skip: skipOf("FE-34"), timeout: 240_000 }, async () => {
  const { space, op } = await audienceOf(201);
  const admin = actor("admin", [], { mfa: true });
  const r = await api(core!, "POST", `/api/v1/spaces/${space}/notices`, op, notice("Aviso masivo", "published"));
  assert.equal(r.status, 201, brief(r));
  assert.equal(r.body.status, "pending_approval", brief(r));
  const id = r.body.notice_id;
  await sleep(8_000);
  assert.equal(queued(id), 0, "nada encolado antes de aprobar");
  const approval = await pendingFor(admin, id);
  assert.ok(approval, "la solicitud aparece en la bandeja del administrador");
  assert.deepEqual([approval.subject_kind, approval.audience_count, approval.status], ["notice", 201, "pending"]);

  const url = `/api/v1/send-approvals/${approval.approval_id}/approve`;
  assert.equal((await api(core!, "POST", url, op)).status, 403, "el operador no aprueba");
  assert.equal(queued(id), 0);
  const both = await Promise.all([api(core!, "POST", url, admin), api(core!, "POST", url, admin)]);
  assert.deepEqual(both.map((x) => x.status).sort(), [200, 409], both.map(brief).join(" | "));
  assert.equal(both.find((x) => x.status === 409)!.body?.code, "approval_not_pending");
  await waitFor("las 201 notificaciones", () => delivered(id), (n) => n === 201, 120_000);
  await sleep(5_000);
  assert.equal(delivered(id), 201, "una sola vez por destinatario");
  assert.ok(num(`SELECT count(*) FROM audit_log WHERE actor_id='${admin.userId}' AND entity_id IN ('${approval.approval_id}','${id}')`) >= 1, "la decisión queda en auditoría");
});

test("FE-34 · publicar editando un borrador también pide aprobación; al rechazar vuelve a borrador y no sale", { skip: skipOf("FE-34"), timeout: 240_000 }, async () => {
  const { space, op } = await audienceOf(201);
  const admin = actor("admin", [], { mfa: true });
  const draft = await api(core!, "POST", `/api/v1/spaces/${space}/notices`, op, notice("Borrador masivo", "draft"));
  assert.equal(draft.status, 201, brief(draft));
  const id = draft.body.notice_id;
  const pub = await api(core!, "PATCH", `/api/v1/spaces/${space}/notices/${id}`, op, notice("Borrador masivo", "published"));
  assert.equal(pub.status, 200, brief(pub));
  assert.equal(pub.body.status, "pending_approval", brief(pub));
  assert.equal(queued(id), 0);
  const approval = await pendingFor(admin, id);
  assert.ok(approval);
  const rej = await api(core!, "POST", `/api/v1/send-approvals/${approval.approval_id}/reject`, admin, { reason: "Revisar el alcance del mensaje" });
  assert.equal(rej.status, 200, brief(rej));
  assert.equal(scalar(`SELECT status FROM notice WHERE notice_id='${id}'`), "draft");
  assert.equal((await api(core!, "POST", `/api/v1/send-approvals/${approval.approval_id}/approve`, admin)).status, 409);
  await sleep(6_000);
  assert.equal(queued(id), 0, "un envío rechazado no sale");
});
