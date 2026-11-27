// CP-11 · Un aviso por episodio, agrupación, horario silencioso y escalamiento (RF-13; 02 §5.5; DLT-015; FE-30, FE-31, FE-36).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: cruces repetidos del mismo episodio producen un solo aviso por persona y canal; los avisos por correo de una misma
// persona en varios espacios se agrupan en un mensaje; en horario silencioso la severidad baja no sale por correo y la alta sí;
// una alerta no reconocida escala, pasado su plazo, a la persona de la etapa de escalamiento; leer todo deja la bandeja en cero.
// Presupuesto: ≤ 10 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-11_aviso-por-episodio.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, sleep, actor, api, scalar, ALWAYS_OPEN, type Core, type Queues } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, alertRule, recipientRule, emailConsent, fireAlert, noticeCount, crossingMsg, limaHHMM } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => { if (SKIP) return; q = await createQueues(); core = await startCore(q.url, { SPAZIA_MAIL_PROVIDER: "none", SPAZIA_MAIL_DAILY_BUDGET: "80" }); });
after(() => core?.stop());

const inbox = async (who: any) => (await api(core!, "GET", "/api/v1/me/notifications?limit=100", who)).body?.items ?? [];

test("CP-11 · RF-13 · cruces repetidos del mismo episodio: un aviso por persona y canal; leer todo deja la bandeja en cero", { skip: SKIP, timeout: 150_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  const op = actor("operator", [s.spaceId]);
  await alertRule(core!, s, adm, { severity: "medium" });
  await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "platform" });
  const alertId = await fireAlert(core!, q.url, s, op);
  for (let i = 0; i < 4; i++) { await send(q.url, [crossingMsg(s, 34 + i, 30)]); await sleep(1500); }
  await sleep(10_000);
  assert.equal(noticeCount(alertId, `recipient_id='${op.userId}' AND channel='platform'`), 1, "un aviso por persona, canal y episodio");
  assert.equal((await inbox(op)).filter((n: any) => n.source_id === alertId).length, 1, "y una sola entrada en la bandeja");

  const r = await api(core!, "POST", "/api/v1/me/notifications/read-all", op, { before: new Date(Date.now() + 1000).toISOString() });
  assert.equal(r.status, 200);
  assert.ok(r.body.updated >= 1);
  const unread = await api(core!, "GET", "/api/v1/me/notifications?unread=true&limit=100", op);
  assert.equal(unread.body.items.length, 0, "sin avisos sin leer");
});

test("CP-11 · FE-30 · correo de una persona con alertas en dos espacios: un solo mensaje agrupado", { skip: SKIP, timeout: 150_000 }, async () => {
  const a = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const b = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  const op = actor("operator", [a.spaceId, b.spaceId]);
  await emailConsent(core!, op);
  for (const s of [a, b]) {
    await alertRule(core!, s, adm, { severity: "high" });
    await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "email" });
  }
  await send(q.url, [crossingMsg(a, 33, 30), crossingMsg(b, 33, 30)]);
  const ids = await waitFor("dos avisos por correo", () =>
    scalar(`SELECT string_agg(coalesce(digest_id::text,'-'), ',') FROM notification WHERE recipient_id='${op.userId}' AND channel='email'`) || "",
    (v) => v.split(",").filter(Boolean).length === 2 && !v.includes("-"), 120_000, 2000);
  const [d1, d2] = ids.split(",");
  assert.equal(d1, d2, "ambos avisos comparten el mismo mensaje agrupado");
});

test("CP-11 · 02 §5.5 · horario silencioso: la severidad baja no sale por correo y la alta sí", { skip: SKIP, timeout: 180_000 }, async () => {
  const now = Date.now();
  const quiet = { quiet_enabled: true, quiet_start: limaHHMM(now - 3600_000), quiet_end: limaHHMM(now + 3600_000) };
  const adm = actor("admin");
  const run = async (severity: "low" | "high") => {
    const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
    const op = actor("operator", [s.spaceId]);
    await emailConsent(core!, op);
    await alertRule(core!, s, adm, { severity });
    await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "email", ...quiet });
    await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "platform", ...quiet });
    return { op, alertId: await fireAlert(core!, q.url, s, op) };
  };
  const low = await run("low");
  const high = await run("high");
  await waitFor("correo de la alerta alta enviado", () => noticeCount(high.alertId, `recipient_id='${high.op.userId}' AND channel='email' AND state='sent'`),
    (n) => n === 1, 90_000, 2000);
  await sleep(15_000);
  assert.equal(noticeCount(low.alertId, `channel='email' AND state='sent'`), 0, "la severidad baja no sale por correo en silencio");
  assert.equal(noticeCount(low.alertId, `channel='email' AND state IN ('pending','pending_budget') AND next_attempt_at < now() + interval '30 minutes'`), 0,
    "si espera, espera al fin del silencio");
  assert.ok((await inbox(low.op)).some((n: any) => n.source_id === low.alertId), "la alerta baja sigue visible en la plataforma");
});

test("CP-11 · FE-31 · alerta no reconocida escala a la persona de la etapa de escalamiento pasado su plazo", { skip: SKIP, timeout: 600_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  const boss = actor("admin");
  const op = actor("operator", [s.spaceId]);
  await alertRule(core!, s, adm, { severity: "high", escalationMinutes: 5 });
  await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "platform" });
  await recipientRule(core!, s, adm, { stage: "escalation", target_role: "admin", target_user_id: boss.userId, channel: "platform" });
  const alertId = await fireAlert(core!, q.url, s, op);
  const opened = Date.parse(scalar(`SELECT opened_at FROM alert WHERE alert_id='${alertId}'`));
  await sleep(2 * 60_000);
  assert.equal(noticeCount(alertId, `stage='escalation'`), 0, "no escala antes del plazo");
  await waitFor("aviso de escalamiento", () => noticeCount(alertId, `stage='escalation' AND recipient_id='${boss.userId}'`), (n) => n === 1, 6 * 60_000, 5000);
  const at = Date.parse(scalar(`SELECT min(created_at) FROM notification WHERE alert_id='${alertId}' AND stage='escalation'`));
  assert.ok(at - opened >= 5 * 60_000 - 5000, `escala tras 5 min (${Math.round((at - opened) / 1000)} s)`);
  const mine = (await inbox(boss)).find((n: any) => n.source_id === alertId);
  assert.ok(mine && mine.stage === "escalation", "la persona de escalamiento lo ve en su bandeja");
});
