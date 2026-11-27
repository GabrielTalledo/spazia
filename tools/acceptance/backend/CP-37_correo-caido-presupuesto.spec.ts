// CP-37 · Proveedor de correo caído o presupuesto agotado (03 D-17; DLT-015; SD-09; RNF-11; RF-13).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: si el proveedor de correo no responde, el núcleo sigue en pie, la alerta se ve y el aviso en la plataforma llega;
// el correo no figura como enviado, se reintenta como máximo 3 veces con espera creciente y dentro de una ventana acotada (24 h),
// sin duplicar avisos. La caída se simula dejando inalcanzable el almacén de parámetros que guarda la clave del proveedor.
// Presupuesto: ≤ 5 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-37_correo-caido-presupuesto.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, waitFor, sleep, actor, api, scalar, ALWAYS_OPEN, type Core, type Queues } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, alertRule, recipientRule, emailConsent, fireAlert, noticeCount } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => {
  if (SKIP) return;
  q = await createQueues();
  core = await startCore(q.url, {
    SPAZIA_MAIL_PROVIDER: "resend", SPAZIA_MAIL_FROM: "avisos@example.invalid", SPAZIA_MAIL_API_KEY_PARAMETER: "/tesis-spazia/test/mail/unreachable",
    SPAZIA_MAIL_DAILY_BUDGET: "80", AWS_ENDPOINT_URL_SSM: "http://127.0.0.1:9", AWS_REGION: "us-east-1",
    AWS_ACCESS_KEY_ID: "local-test-key", AWS_SECRET_ACCESS_KEY: "fake-not-a-secret", AWS_EC2_METADATA_DISABLED: "true",
  });
});
after(() => core?.stop());

test("CP-37 · D-17 · correo caído: la alerta y el aviso en la plataforma llegan; el correo se reintenta acotado y nunca figura enviado", { skip: SKIP, timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  const op = actor("operator", [s.spaceId]);
  await emailConsent(core!, op);
  await alertRule(core!, s, adm, { severity: "high" });
  await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "platform" });
  await recipientRule(core!, s, adm, { stage: "initial", target_role: "operator", channel: "email" });

  const alertId = await fireAlert(core!, q.url, s, op);
  await waitFor("aviso en la plataforma", async () => (await api(core!, "GET", "/api/v1/me/notifications?limit=50", op)).body?.items ?? [],
    (xs: any[]) => xs.some((n) => n.source_id === alertId), 60_000, 1000);

  const email = `recipient_id='${op.userId}' AND channel='email'`;
  await waitFor("primer intento de correo fallido", () => Number(scalar(`SELECT coalesce(max(attempts),0) FROM notification WHERE alert_id='${alertId}' AND ${email}`)),
    (n) => n >= 1, 90_000, 2000);
  const t1 = scalar(`SELECT next_attempt_at FROM notification WHERE alert_id='${alertId}' AND ${email}`);
  await sleep(60_000);

  assert.equal(noticeCount(alertId, `${email} AND state='sent'`), 0, "sin proveedor no hay correo enviado");
  assert.equal(noticeCount(alertId, email), 1, "un solo aviso por correo, aunque se reintente");
  const attempts = Number(scalar(`SELECT attempts FROM notification WHERE alert_id='${alertId}' AND ${email}`));
  assert.ok(attempts >= 1 && attempts <= 3, `intentos acotados (${attempts})`);
  const state = scalar(`SELECT state FROM notification WHERE alert_id='${alertId}' AND ${email}`);
  assert.ok(["pending", "pending_budget", "failed"].includes(state), `estado de reintento o fallo (${state})`);
  if (state !== "failed") {
    assert.ok(Date.parse(scalar(`SELECT next_attempt_at FROM notification WHERE alert_id='${alertId}' AND ${email}`)) >= Date.parse(t1) - 1000, "la espera no retrocede");
    const until = Number(scalar(`SELECT extract(epoch FROM retry_until - created_at) FROM notification WHERE alert_id='${alertId}' AND ${email}`));
    assert.ok(until > 0 && until <= 24 * 3600 + 60, `ventana de reintento de hasta 24 h (${Math.round(until / 3600)} h)`);
  }

  const alerts = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/alerts`, op);
  assert.equal(alerts.status, 200, "el núcleo sigue atendiendo");
  assert.ok(alerts.body.items.some((a: any) => a.alert_id === alertId), "la alerta sigue visible");
});
