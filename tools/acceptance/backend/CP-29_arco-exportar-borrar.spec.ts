// CP-29 · Derechos ARCO: exportar y eliminar mis datos (Ley 29733; 03 §8; RNF-05; FE-38).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: una persona descarga en un solo archivo, por enlace de vida corta, sus datos personales (perfil, reservas,
// preferencias y consentimientos); al eliminar su cuenta pierde la sesión y no queda en la base dato que la identifique: sesiones,
// preferencias, consentimientos, avisos, conversaciones, segundo factor y asignaciones desaparecen, y la cuenta se borra o se
// anonimiza; lo que se conserva por interés legítimo (reservas pasadas para estadística) ya no apunta a sus datos.
// Presupuesto: ≤ 2 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-29_arco-exportar-borrar.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, actor, api, run, count, scalar, uuid, ALWAYS_OPEN, type Core, type Queues } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, emailConsent, limaMidnight, unzip } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => { if (SKIP) return; q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

test("CP-29 · ARCO · exportar mis datos y eliminar mi cuenta sin dejar datos que me identifiquen", { skip: SKIP, timeout: 90_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const me = actor("user");
  const email = scalar(`SELECT email FROM app_user WHERE app_user_id='${me.userId}'`);
  const name = scalar(`SELECT display_name FROM app_user WHERE app_user_id='${me.userId}'`);
  await emailConsent(core!, me, "platform");
  const slot = uuid(), res = uuid();
  const a = new Date(limaMidnight(2) + 10 * 3600_000).toISOString(), b = new Date(limaMidnight(2) + 11 * 3600_000).toISOString();
  const seeded = run(`INSERT INTO calendar_slot (calendar_slot_id,space_id,slot,kind,status,created_at,updated_at) VALUES ('${slot}','${s.spaceId}',tstzrange('${a}','${b}'),'reservation','active',now(),now());
INSERT INTO reservation (reservation_id,space_id,calendar_slot_id,app_user_id,status,starts_at,ends_at,party_size,created_at) VALUES ('${res}','${s.spaceId}','${slot}','${me.userId}','completed','${a}','${b}',2,'${a}'::timestamptz - interval '1 day');`);
  assert.equal(seeded.status, 0, `no se pudo sembrar la reserva: ${seeded.err.split("\n")[0]}`);

  // Exportar: un solo archivo, enlace de vida corta, con mis datos.
  assert.equal((await api(core!, "GET", "/api/v1/me/data-export", null)).status, 401, "sin sesión no se exporta");
  const ex = await api(core!, "GET", "/api/v1/me/data-export", me);
  assert.equal(ex.status, 200, `exportar -> ${ex.status} ${JSON.stringify(ex.body)?.slice(0, 160)}`);
  const ttl = Date.parse(ex.body.expires_at) - Date.now();
  assert.ok(ttl > 0 && ttl <= 60 * 60_000, `enlace de vida corta (${Math.round(ttl / 1000)} s)`);
  const url = /^https?:/.test(ex.body.url) ? ex.body.url : `http://127.0.0.1:${core!.port}${ex.body.url}`;
  const file = await fetch(url, { headers: { cookie: me.cookie } });
  assert.equal(file.status, 200);
  const bytes = Buffer.from(await file.arrayBuffer());
  const text = bytes.subarray(0, 2).toString("latin1") === "PK"
    ? [...unzip(bytes).values()].map((x) => x.toString("utf8")).join("\n") : bytes.toString("utf8");
  assert.ok(text.includes(email), "incluye mi correo");
  assert.ok(text.includes(res), "incluye mis reservas");
  assert.ok(/consent|consentimiento/i.test(text), "incluye mis consentimientos");

  // Eliminar: la sesión muere y no queda dato que me identifique.
  assert.equal((await api(core!, "DELETE", "/api/v1/me", null)).status, 401);
  const del = await api(core!, "DELETE", "/api/v1/me", me);
  assert.equal(del.status, 204, `eliminar -> ${del.status} ${JSON.stringify(del.body)?.slice(0, 160)}`);
  assert.equal((await api(core!, "GET", "/api/v1/me", me)).status, 401, "la sesión ya no sirve");
  for (const t of ["user_session", "user_preference", "channel_preference", "notification_consent", "totp_factor", "ai_conversation", "space_assignment"]) {
    assert.equal(count(`SELECT count(*) FROM ${t} WHERE app_user_id='${me.userId}'`), 0, `sin filas en ${t}`);
  }
  assert.equal(count(`SELECT count(*) FROM notification WHERE recipient_id='${me.userId}'`), 0, "sin avisos dirigidos a mí");
  assert.equal(count(`SELECT count(*) FROM app_user WHERE email='${email.replace(/'/g, "''")}' OR display_name='${name.replace(/'/g, "''")}'`), 0, "ni mi correo ni mi nombre quedan en la cuenta");
  const left = count(`SELECT count(*) FROM app_user WHERE app_user_id='${me.userId}'`);
  if (left) assert.equal(scalar(`SELECT status FROM app_user WHERE app_user_id='${me.userId}'`), "anonymized", "la cuenta que queda está anonimizada");
  const kept = count(`SELECT count(*) FROM reservation r JOIN app_user u ON u.app_user_id=r.app_user_id WHERE r.reservation_id='${res}' AND u.status<>'anonymized'`);
  assert.equal(kept, 0, "la reserva conservada no apunta a una cuenta identificable");
});
