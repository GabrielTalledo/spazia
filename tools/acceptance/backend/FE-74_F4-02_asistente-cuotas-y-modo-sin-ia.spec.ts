// FE-74 · FE-85 · FE-84 · Asistente: consultas guiadas y propiedad de conversaciones, cuotas y presupuesto, modo sin IA (SPEC-019; 03 D-10, D-19; RNF-19; DLT-037).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención:
//  - FE-74: sin modelo, las consultas guiadas dan a cada rol solo lo que le corresponde y respetan la visibilidad de espacios;
//    una conversación es de quien la creó y borrarla no devuelve cuota.
//  - FE-85: la cuota diaria es del usuario, no de la conversación; el reinicio es a medianoche de Lima; los topes configurables tienen rango;
//    el presupuesto mensual por espacio tiene un valor por omisión, se puede ajustar y solo lo gobierna el administrador.
//  - FE-84: con la IA apagada la plataforma sigue respondiendo; apagar exige segundo factor; el cambio queda auditado y se refleja en pocos segundos.
// Ninguna prueba depende del formato del proveedor del modelo: se usa el modo sin proveedor y el estado sembrado.
// Compuerta: ACCEPT_F4=FE-74,FE-85,FE-84 (o all). Presupuesto: ≤ 6 min.
// Ejecución: ACCEPT_F4=all node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/FE-74_F4-02_asistente-cuotas-y-modo-sin-ia.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, waitFor, actor, api, scalar, ALWAYS_OPEN, type Core, type Queues } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, limaDate, limaMidnight } from "./SPEC-002_f3-support.spec.ts";
import { skipOf, gq, withSwitch, sqlRun } from "./SPEC-019_f4-support.spec.ts";

const ENV = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => {
  if (ENV) return;
  q = await createQueues();
  core = await startCore(q.url, { SPAZIA_ASSISTANT_PROVIDER: "none" });
});
after(() => core?.stop());

const A = "/api/v1/assistant";
const keysOf = (b: any): string[] => (b?.items ?? []).map((x: any) => x.guided_query_key);

test("FE-74 · cada rol ve su catálogo de consultas guiadas; las del operador no se ejecutan como usuario", { skip: skipOf("FE-74", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const user = actor("user"), op = actor("operator", [s.spaceId]);
  const mine = keysOf((await api(core!, "GET", `${A}/guided-queries`, user)).body);
  const theirs = keysOf((await api(core!, "GET", `${A}/guided-queries`, op)).body);
  assert.ok(mine.length >= 5, "el usuario tiene un catálogo propio no trivial");
  assert.ok(mine.every((k) => theirs.includes(k)), "lo del usuario también lo tiene el operador");
  const extra = theirs.filter((k) => !mine.includes(k));
  assert.ok(extra.length > 0, "el operador tiene consultas que el usuario no");
  const denied = await api(core!, "POST", `${A}/guided-queries/${extra[0]}`, user, gq(s.spaceId));
  assert.equal(denied.status, 404, "una consulta que no es de su rol no existe para él");
});

test("FE-74 · una consulta guiada devuelve un resultado citable y respeta la visibilidad del espacio (403 asignación, 404 borrador)", { skip: skipOf("FE-74", ENV), timeout: 120_000 }, async () => {
  const active = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const other = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const draft = seedSite({ status: "draft" });
  const op = actor("operator", [active.spaceId]);
  const ok = await api(core!, "POST", `${A}/guided-queries/current_conditions`, op, gq(active.spaceId));
  assert.equal(ok.status, 200);
  assert.match(ok.body.result.result_id, /^r_[0-9a-z]{6,32}$/);
  assert.equal(typeof ok.body.result.data, "object");
  assert.equal((await api(core!, "POST", `${A}/guided-queries/current_conditions`, op, gq(other.spaceId))).status, 403, "espacio activo sin asignar");
  const adm = actor("admin");
  assert.equal((await api(core!, "POST", `${A}/guided-queries/current_conditions`, adm, gq(draft.spaceId))).status, 404, "borrador");
  assert.equal((await api(core!, "POST", `${A}/guided-queries/current_conditions`, op, gq("00000000-0000-4000-8000-000000000000"))).status, 404, "inexistente");
});

test("FE-74 · una conversación es de su dueño: otro usuario y el administrador reciben 404; el dueño la borra con 204", { skip: skipOf("FE-74", ENV), timeout: 120_000 }, async () => {
  const owner = actor("user"), other = actor("user"), adm = actor("admin");
  const c = await api(core!, "POST", `${A}/conversations`, owner, {});
  assert.equal(c.status, 201);
  const id = c.body.conversation_id;
  assert.equal((await api(core!, "GET", `${A}/conversations/${id}`, other)).status, 404);
  assert.equal((await api(core!, "GET", `${A}/conversations/${id}`, adm)).status, 404);
  assert.equal((await api(core!, "DELETE", `${A}/conversations/${id}`, other)).status, 404);
  assert.equal((await api(core!, "DELETE", `${A}/conversations/${id}`, adm)).status, 404);
  assert.equal((await api(core!, "GET", `${A}/conversations/${id}`, owner)).status, 200, "los intentos ajenos no la borraron");
  assert.equal((await api(core!, "DELETE", `${A}/conversations/${id}`, owner)).status, 204);
  assert.equal((await api(core!, "GET", `${A}/conversations/${id}`, owner)).status, 404);
});

test("FE-85 · la cuota es del usuario: agotada, borrar la conversación no la devuelve y el reinicio es la próxima medianoche de Lima", { skip: skipOf("FE-85", ENV), timeout: 120_000 }, async () => {
  const u = actor("user");
  const before = (await api(core!, "GET", `${A}/quota`, u)).body;
  assert.ok(before.questions_limit >= 3 && before.questions_limit <= 10, "tope diario por omisión dentro del rango");
  const today = limaDate(Date.now());
  sqlRun(`INSERT INTO ai_user_quota(app_user_id, period, period_start, questions, committed_usd, reserved_usd, updated_at) VALUES ('${u.userId}','day','${today}',${before.questions_limit},0,0,now()) ON CONFLICT (app_user_id, period, period_start) DO UPDATE SET questions=EXCLUDED.questions`);
  const c = await api(core!, "POST", `${A}/conversations`, u, {});
  await api(core!, "DELETE", `${A}/conversations/${c.body.conversation_id}`, u);
  const after = (await api(core!, "GET", `${A}/quota`, u)).body;
  assert.equal(after.questions_remaining, 0, "borrar no devuelve cuota");
  assert.equal(after.questions_used, after.questions_limit);
  assert.equal(new Date(after.resets_at).getTime(), limaMidnight(-1), "reinicio: próxima medianoche de Lima");
  const c2 = await api(core!, "POST", `${A}/conversations`, u, {});
  const sent = await api(core!, "POST", `${A}/conversations/${c2.body.conversation_id}/messages`, u, { content: "¿Cómo está el espacio ahora?" });
  assert.ok(sent.status >= 400 && sent.status < 500, `con la cuota agotada no se acepta la pregunta (observado ${sent.status})`);
});

test("FE-85 · los topes diarios solo admiten el rango definido y los gobierna el administrador", { skip: skipOf("FE-85", ENV), timeout: 120_000 }, async () => {
  const adm = actor("admin", [], { mfa: true }), op = actor("operator");
  const cur = (await api(core!, "GET", `${A}/settings`, adm)).body;
  const put = (daily_user: number, who = adm) => api(core!, "PUT", `${A}/settings`, who, { ...cur, daily_questions: { ...cur.daily_questions, user: daily_user } });
  assert.equal((await put(2)).status, 400, "por debajo del mínimo");
  assert.equal((await put(11)).status, 400, "por encima del máximo");
  assert.equal((await put(cur.daily_questions.user, op)).status, 403, "el operador no gobierna los topes");
  assert.ok([200, 204].includes((await put(cur.daily_questions.user)).status), "el valor vigente se acepta");
});

test("FE-85 · el presupuesto mensual por espacio tiene valor por omisión, se ajusta, se restaura con null y respeta sus límites", { skip: skipOf("FE-85", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true }), op = actor("operator", [s.spaceId]);
  const P = `/api/v1/spaces/${s.spaceId}/ai-budget`;
  const d = (await api(core!, "GET", P, adm)).body;
  assert.equal(d.overridden, false);
  assert.equal(d.cap_usd, d.default_cap_usd);
  assert.equal((await api(core!, "GET", P, op)).status, 403, "el operador no ve ni cambia el presupuesto");
  assert.equal((await api(core!, "PUT", P, op, { cap_usd: 1 })).status, 403);
  const set = await api(core!, "PUT", P, adm, { cap_usd: d.default_cap_usd + 1 });
  assert.equal(set.status, 200);
  assert.equal(set.body.overridden, true);
  assert.equal(set.body.cap_usd, d.default_cap_usd + 1);
  assert.equal((await api(core!, "PUT", P, adm, { cap_usd: 51 })).status, 400, "máximo de la plataforma");
  assert.equal((await api(core!, "PUT", P, adm, { cap_usd: -1 })).status, 400);
  const back = await api(core!, "PUT", P, adm, { cap_usd: null });
  assert.equal(back.body.overridden, false);
  assert.equal(back.body.cap_usd, d.default_cap_usd);
  // el consumo comprometido se refleja como porcentaje del tope
  const month = `${limaDate(Date.now()).slice(0, 7)}-01`;
  sqlRun(`INSERT INTO ai_space_budget(space_id, month, cap_usd, committed_usd, reserved_usd, updated_at) VALUES ('${s.spaceId}','${month}',${d.default_cap_usd},${d.default_cap_usd / 2},0,now()) ON CONFLICT (space_id, month) DO UPDATE SET committed_usd=EXCLUDED.committed_usd`);
  const used = (await api(core!, "GET", P, adm)).body;
  assert.equal(used.used_pct, 50);
});

test("FE-84 · modo sin IA: la plataforma sigue respondiendo, la cuota lo dice y el asistente conversacional responde 409", { skip: skipOf("FE-84", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const u = actor("user");
  const quota = (await api(core!, "GET", `${A}/quota`, u)).body;
  assert.equal(quota.mode, "no_ai");
  assert.ok(quota.reason, "el motivo se informa");
  const c = await api(core!, "POST", `${A}/conversations`, u, {});
  const sent = await api(core!, "POST", `${A}/conversations/${c.body.conversation_id}/messages`, u, { content: "Hola" });
  assert.equal(sent.status, 409);
  assert.equal((await api(core!, "GET", "/api/v1/space-conditions", u)).status, 200, "el resto de la plataforma funciona");
  const g = await api(core!, "POST", `${A}/guided-queries/current_conditions`, u, gq(s.spaceId));
  assert.equal(g.status, 200, "las consultas guiadas no dependen del modelo");
});

test("FE-84 · apagar la IA exige segundo factor, apaga también sus funciones derivadas, se audita y se refleja en ≤ 8 s", { skip: skipOf("FE-84", ENV), timeout: 180_000 }, async () => {
  const noMfa = actor("admin"), adm = actor("admin", [], { mfa: true }), u = actor("user");
  assert.equal((await api(core!, "PUT", "/api/v1/feature-switches/ai", noMfa, { enabled: false })).status, 403, "sin segundo factor");
  assert.equal((await api(core!, "PUT", "/api/v1/feature-switches/ai", u, { enabled: false })).status, 403, "un usuario no puede");
  assert.equal((await api(core!, "PUT", "/api/v1/feature-switches/not_a_switch", adm, { enabled: false })).status, 404);
  const restore = await withSwitch(core!, adm, "ai", false);
  try {
    const list = (await api(core!, "GET", "/api/v1/feature-switches", adm)).body.items as any[];
    const get = (k: string) => list.find((x) => x.switch_key === k);
    assert.equal(list.length, 8, "ocho interruptores");
    const derived = list.filter((x) => x.switch_key.startsWith("ai_"));
    assert.ok(derived.length === 3 && derived.every((x) => x.effective === false), "las funciones de IA no son efectivas con la IA apagada");
    assert.equal(get("email").effective, get("email").enabled, "el correo no depende de la IA");
    const q = await waitFor("modo sin IA visible", async () => (await api(core!, "GET", `${A}/quota`, u)).body, (b) => b.mode === "no_ai", 8_000, 1000);
    assert.equal(q.reason, "ai_disabled");
    const rows = Number(scalar(`SELECT count(*) FROM audit_log WHERE action='identity.feature_switch_changed' AND actor_id='${adm.userId}'`));
    assert.ok(rows >= 1, "el cambio queda auditado con su autor");
  } finally {
    await restore();
  }
});
