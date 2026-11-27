// INV-10 · La alerta existe y es visible antes de cualquier aviso (03 INV-10; D-17; DLT-015; RF-13).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: ninguna notificación precede a su alerta: la alerta queda registrada y visible en la plataforma aunque el correo no
// pueda salir; con el presupuesto diario de correo agotado, el aviso por correo queda pendiente de presupuesto para el día
// siguiente (Lima) con un tope de reintento acotado (24 h), y el aviso en la plataforma llega igual.
// Presupuesto: ≤ 3 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-10_alerta-antes-de-notificar.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, waitFor, actor, api, scalar, ALWAYS_OPEN, type Core, type Queues } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, alertRule, recipientRule, emailConsent, fireAlert, noticeCount, limaMidnight } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => {
  if (SKIP) return;
  q = await createQueues();
  core = await startCore(q.url, { SPAZIA_MAIL_PROVIDER: "none", SPAZIA_MAIL_DAILY_BUDGET: "0" });
});
after(() => core?.stop());

test("INV-10 · la alerta precede a todo aviso; sin presupuesto el correo espera al día siguiente y la plataforma avisa igual", { skip: SKIP, timeout: 150_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  const op = actor("operator", [s.spaceId]);
  await emailConsent(core!, op);
  await alertRule(core!, s, adm, { severity: "high" });
  await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "platform" });
  await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "email" });

  const alertId = await fireAlert(core!, q.url, s, op);
  const mine = await waitFor("aviso en la plataforma", async () => (await api(core!, "GET", "/api/v1/me/notifications?limit=50", op)).body?.items ?? [],
    (xs: any[]) => xs.some((n) => n.source_id === alertId), 60_000, 1000);
  assert.ok(mine.find((n: any) => n.source_id === alertId).title?.trim(), "el aviso tiene título legible");

  await waitFor("aviso por correo registrado", () => noticeCount(alertId, `recipient_id='${op.userId}' AND channel='email'`), (n) => n === 1, 30_000, 1000);
  assert.equal(noticeCount(alertId, `created_at < (SELECT opened_at FROM alert WHERE alert_id='${alertId}')`), 0, "ningún aviso anterior a la apertura de su alerta");
  assert.equal(noticeCount(alertId, `recipient_id='${op.userId}' AND channel='email' AND state='sent'`), 0, "sin presupuesto no se envía");
  assert.equal(noticeCount(alertId, `recipient_id='${op.userId}' AND channel='email' AND state='pending_budget'`), 1, "queda pendiente de presupuesto");

  const nextDay = new Date(limaMidnight(-1)).toISOString();
  assert.equal(noticeCount(alertId, `channel='email' AND next_attempt_at >= '${nextDay}'::timestamptz - interval '1 minute'`), 1, "se reprograma para el día siguiente de Lima");
  // El tope de 24 h se cuenta desde la creación o desde el primer intento del día siguiente: se exige que exista y esté acotado.
  const span = Number(scalar(`SELECT extract(epoch FROM retry_until - created_at) FROM notification WHERE alert_id='${alertId}' AND channel='email'`));
  assert.ok(span > 0 && span <= 48 * 3600 + 60, `reintento con tope acotado (${Math.round(span / 3600)} h desde la creación)`);
  assert.equal(noticeCount(alertId, `channel='email' AND retry_until >= next_attempt_at`), 1, "el tope no vence antes del primer reintento");
  assert.equal(noticeCount(alertId, `recipient_id='${op.userId}'`), 2, "un aviso por canal, sin duplicados");
});
