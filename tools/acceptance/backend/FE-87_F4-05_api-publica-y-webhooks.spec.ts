// FE-87 · FE-88 · CP-23 · API pública con claves y webhooks salientes (SPEC-022; 03 D-14; RNF-17; INV-05).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención:
//  - FE-87: las claves de acceso las crea solo el administrador con segundo factor, con alcance de espacios obligatorio;
//    la clave completa se ve una sola vez y nunca vuelve a aparecer; la API pública autentica, autoriza por alcance y por espacio
//    (sin distinguir «fuera de alcance» de «inexistente»), limita el ritmo con cabeceras estándar, no se cachea y no expone datos personales.
//  - FE-88: un webhook solo apunta a destinos públicos por HTTPS (el resto se rechaza), su secreto se muestra una vez y rota,
//    solo el administrador lo gobierna y una entrega de prueba queda registrada.
// Limitación declarada: la firma, los reintentos y la idempotencia de las entregas requieren un receptor público en el puerto 443
// que este entorno no tiene; los cubre la verificación en la nube del lote 08 (PV con receptor real).
// Compuerta: ACCEPT_F4=FE-87,FE-88 (o all). Presupuesto: ≤ 8 min.
// Ejecución: ACCEPT_F4=all node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/FE-87_F4-05_api-publica-y-webhooks.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, waitFor, actor, api, scalar, run, ALWAYS_OPEN, type Core, type Queues, type Actor, type Site } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "./SPEC-002_f3-support.spec.ts";
import { skipOf, schemaErrors } from "./SPEC-019_f4-support.spec.ts";

const ENV = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => {
  if (ENV) return;
  q = await createQueues();
  core = await startCore(q.url, { SPAZIA_ASSISTANT_PROVIDER: "none", SPAZIA_INTEGRATION_PUBLIC_API_USAGE_PURGE_CRON: "*/5 * * * * *" });
});
after(() => core?.stop());

const KEY_RE = /^spz_[A-Za-z0-9_-]{8}\.[A-Za-z0-9_-]{43}$/;
const pub = async (path: string, key?: string, headers: Record<string, string> = {}) => {
  const res = await fetch(`http://127.0.0.1:${core!.port}/api/public/v1${path}`, { headers: { accept: "application/json", ...(key ? { "x-api-key": key } : {}), ...headers } });
  const text = await res.text();
  let body: any = text; try { body = text ? JSON.parse(text) : null; } catch { /* no es JSON */ }
  return { status: res.status, headers: res.headers, body };
};
const mkClient = async (adm: Actor, spaceIds: string[], over: Record<string, unknown> = {}) => {
  const r = await api(core!, "POST", "/api/v1/api-clients", adm, { name: `Cliente de prueba ${Math.random().toString(36).slice(2, 10)}`, scopes: ["space:read", "aggregates:read"], quota_per_minute: 60, space_ids: spaceIds, ...over });
  return r;
};

test("FE-87 · creación de claves: solo administrador con segundo factor, alcance obligatorio y clave mostrada una sola vez", { skip: skipOf("FE-87", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true });
  assert.equal((await mkClient(actor("operator", [s.spaceId]), [s.spaceId])).status, 403);
  assert.equal((await mkClient(actor("user"), [s.spaceId])).status, 403);
  assert.equal((await mkClient(actor("admin"), [s.spaceId])).status, 403, "sin segundo factor");
  assert.equal((await mkClient(adm, [])).status, 400, "alcance vacío");
  const ok = await mkClient(adm, [s.spaceId]);
  assert.equal(ok.status, 201);
  assert.match(ok.body.api_key, KEY_RE);
  const id = ok.body.api_client_id;
  const list = JSON.stringify((await api(core!, "GET", "/api/v1/api-clients", adm)).body);
  assert.ok(!list.includes(ok.body.api_key) && !list.includes(ok.body.api_key.split(".")[1]), "la clave no vuelve a mostrarse");
  const stored = scalar(`SELECT count(*) FROM api_client WHERE api_client_id='${id}'`);
  assert.equal(stored, "1");
  const dump = scalar(`SELECT count(*) FROM api_client WHERE api_client_id='${id}' AND row(api_client.*)::text LIKE '%${ok.body.api_key.split(".")[1].slice(0, 20)}%'`);
  assert.equal(dump, "0", "el secreto no se guarda en claro");
});

test("CP-23 · FE-87 · matriz de la API pública: autenticación, alcance, espacio y no divulgación", { skip: skipOf("FE-87", ENV), timeout: 240_000 }, async () => {
  const a = seedSite({ status: "active", openingHours: ALWAYS_OPEN }), b = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true });
  const full = (await mkClient(adm, [a.spaceId])).body;
  const readOnly = (await mkClient(adm, [a.spaceId], { scopes: ["space:read"] })).body;
  const ser = `/spaces/${a.spaceId}/series?variable=temperature&from=${new Date(Date.now() - 3600_000).toISOString()}&to=${new Date().toISOString()}`;

  assert.equal((await pub(`/spaces`)).status, 401, "sin clave");
  assert.equal((await pub(`/spaces`, "spz_aaaaaaaa." + "A".repeat(43))).status, 401, "clave desconocida");
  for (const p of ["api_key", "key", "apikey", "token"]) assert.equal((await pub(`/spaces?${p}=${full.api_key}`, full.api_key)).status, 400, `clave en la URL (${p})`);
  assert.equal((await pub(ser, readOnly.api_key)).status, 403, "falta el alcance aggregates:read");
  assert.equal((await pub(`/spaces`, readOnly.api_key)).status, 200);
  const inside = await pub(`/spaces/${a.spaceId}`, full.api_key);
  assert.equal(inside.status, 200);
  assert.match(inside.headers.get("cache-control") ?? "", /no-store/);
  for (const h of ["ratelimit-limit", "ratelimit-remaining", "ratelimit-reset"]) assert.ok(inside.headers.get(h) !== null, `cabecera ${h} en 200`);
  const out = await pub(`/spaces/${b.spaceId}`, full.api_key);
  const ghost = await pub(`/spaces/00000000-0000-4000-8000-000000000000`, full.api_key);
  assert.equal(out.status, 404);
  assert.equal(ghost.status, 404);
  assert.deepEqual(Object.keys(out.body ?? {}).sort(), Object.keys(ghost.body ?? {}).sort(), "fuera de alcance e inexistente son indistinguibles");
  const list = await pub(`/spaces`, full.api_key);
  assert.ok(!JSON.stringify(list.body).includes(b.spaceId), "el listado solo incluye su alcance");
  const all = JSON.stringify([inside.body, list.body, (await pub(`/spaces/${a.spaceId}/current`, full.api_key)).body]);
  assert.ok(!/user_id|"email"|node_id|msg_id/.test(all), "sin datos personales ni internos");
});

test("CP-23 · FE-87 · INV-05 · una ruta escrita de otra forma equivalente no salta la autenticación ni el alcance", { skip: skipOf("FE-87", ENV), timeout: 240_000 }, async () => {
  const a = seedSite({ status: "active", openingHours: ALWAYS_OPEN }), b = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const c = (await mkClient(actor("admin", [], { mfa: true }), [a.spaceId])).body;
  const raw = async (path: string, key?: string) => (await fetch(`http://127.0.0.1:${core!.port}${path}`, { headers: key ? { "x-api-key": key } : {} })).status;
  const seen: string[] = [];
  const variants = (id: string) => [
    `/api/public/v1/%73paces/${id}`, `/api/public/v1/spac%65s/${id}/current`, `/api/public/%761/spaces/${id}`,
    `/api/%70ublic/v1/spaces/${id}`, `/%61pi/public/v1/spaces/${id}`, `/api/%70ublic/v1/spaces/${id}/current`,
    `/api/public/v1/spaces/%${id.charCodeAt(0).toString(16)}${id.slice(1)}`,
    `/api/public;x=1/v1/spaces/${id}`, `/api;x/public/v1/spaces/${id}/current`, `/api/public/v1/spaces;x/${id}`,
    `/api/public/v1/spaces/${id}/`, `//api/public/v1/spaces/${id}`, `/api//public/v1/spaces/${id}`,
    `/api/public%2Fv1/spaces/${id}`, `/api/public/v1/spaces/${id}/current;x`, `/API/public/v1/spaces/${id}`,
  ];
  for (const [i, path] of variants(b.spaceId).entries()) {
    const withKey = await raw(path, c.api_key), anon = await raw(path);
    if (withKey === 200) seen.push(`variante ${i + 1} con clave ajena al espacio: 200`);
    if (anon === 200) seen.push(`variante ${i + 1} sin clave: 200`);
  }
  assert.deepEqual(seen, [], "se esperaba rechazo en toda forma de la ruta");
});

test("FE-87 · uso y revocación: last_used_at se actualiza, una clave revocada deja de servir y no hay rastro de la clave en la auditoría", { skip: skipOf("FE-87", ENV), timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true });
  const c = (await mkClient(adm, [s.spaceId])).body;
  assert.equal((await pub(`/spaces`, c.api_key)).status, 200);
  await waitFor("last_used_at", async () => ((await api(core!, "GET", "/api/v1/api-clients", adm)).body as any[]).find((x) => x.api_client_id === c.api_client_id), (x) => !!x?.last_used_at, 60_000, 2000);
  assert.equal((await api(core!, "GET", `/api/v1/api-clients/${c.api_client_id}/usage`, adm)).status, 200);
  assert.equal((await api(core!, "POST", `/api/v1/api-clients/${c.api_client_id}/revoke`, actor("operator", [s.spaceId]))).status, 403);
  const rev = await api(core!, "POST", `/api/v1/api-clients/${c.api_client_id}/revoke`, adm);
  assert.ok(rev.status < 300);
  await waitFor("revocación efectiva", async () => (await pub(`/spaces`, c.api_key)).status, (st) => st === 401, 30_000, 1000);
  const leaks = scalar(`SELECT count(*) FROM audit_log WHERE detail::text LIKE '%${c.api_key.split(".")[1].slice(0, 20)}%'`);
  assert.equal(leaks, "0");
});

test("FE-87 · el límite de ritmo responde 429 con Retry-After y cabeceras de cuota", { skip: skipOf("FE-87", ENV), timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true });
  const c = (await mkClient(adm, [s.spaceId], { quota_per_minute: 3 })).body;
  while (new Date().getSeconds() > 40) await new Promise((r) => setTimeout(r, 1000)); // evita cruzar de minuto a mitad de la ráfaga
  const seen: number[] = [];
  let limited: Awaited<ReturnType<typeof pub>> | undefined;
  for (let i = 0; i < 8; i++) {
    const r = await pub(`/spaces`, c.api_key);
    seen.push(r.status);
    if (r.status === 429) { limited = r; break; }
  }
  assert.ok(limited, `se esperaba 429 tras superar la cuota (observado ${seen.join(",")})`);
  assert.ok(Number(limited!.headers.get("retry-after")) >= 1);
  for (const h of ["ratelimit-limit", "ratelimit-remaining", "ratelimit-reset"]) assert.ok(limited!.headers.get(h) !== null, `cabecera ${h}`);
});

const SSRF = ["http://93.184.216.34/h", "https://93.184.216.34:8443/h", "https://127.0.0.1/h", "https://localhost/h", "https://10.0.0.5/h", "https://192.168.1.10/h",
  "https://169.254.169.254/latest/meta-data", "https://[::1]/h", "https://user:pass@93.184.216.34/h", "ftp://93.184.216.34/h"];

test("FE-88 · destinos de webhook: solo HTTPS público en 443; todo lo demás se rechaza con 400, también al editar", { skip: skipOf("FE-88", ENV), timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true });
  const W = `/api/v1/spaces/${s.spaceId}/webhooks`;
  for (const url of SSRF) assert.equal((await api(core!, "POST", W, adm, { url, event_types: ["alert.opened"], status: "active" })).status, 400, `rechaza ${url}`);
  assert.equal((await api(core!, "POST", W, adm, { url: "https://93.184.216.34/h", event_types: [], status: "active" })).status, 400, "sin eventos");
  assert.equal((await api(core!, "POST", W, adm, { url: "https://93.184.216.34/h", event_types: ["no.existe"], status: "active" })).status, 400, "evento desconocido");
  assert.equal((await api(core!, "POST", W, actor("operator", [s.spaceId]), { url: "https://93.184.216.34/h", event_types: ["alert.opened"], status: "active" })).status, 403);
  const ok = await api(core!, "POST", W, adm, { url: "https://93.184.216.34/h", event_types: ["alert.opened"], status: "active" });
  assert.equal(ok.status, 201);
  for (const url of SSRF.slice(0, 4)) assert.equal((await api(core!, "PATCH", `${W}/${ok.body.webhook_id}`, adm, { url })).status, 400, `al editar rechaza ${url}`);
});

test("FE-88 · secreto de webhook: se muestra una vez, rota a otro distinto, y la entrega de prueba queda registrada", { skip: skipOf("FE-88", ENV), timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true });
  const W = `/api/v1/spaces/${s.spaceId}/webhooks`;
  const c = await api(core!, "POST", W, adm, { url: "https://93.184.216.34/h", event_types: ["alert.opened", "webhook.ping"], status: "active" });
  assert.equal(c.status, 201);
  assert.ok(typeof c.body.secret === "string" && c.body.secret.length >= 16);
  const again = JSON.stringify((await api(core!, "GET", W, adm)).body);
  assert.ok(!again.includes(c.body.secret), "el secreto no vuelve a mostrarse");
  const rot = await api(core!, "POST", `${W}/${c.body.webhook_id}/rotate-secret`, adm);
  assert.equal(rot.status, 200);
  assert.notEqual(rot.body.secret, c.body.secret);
  assert.equal((await api(core!, "POST", `${W}/${c.body.webhook_id}/rotate-secret`, actor("operator", [s.spaceId]))).status, 403);
  const t = await api(core!, "POST", `${W}/${c.body.webhook_id}/test`, adm);
  assert.equal(t.status, 202);
  const deliveries = await waitFor("entrega registrada", async () => (await api(core!, "GET", `${W}/${c.body.webhook_id}/deliveries`, adm)).body?.items ?? [], (xs: any[]) => xs.length >= 1, 60_000, 2000);
  assert.ok(!JSON.stringify(deliveries).includes(rot.body.secret), "las entregas no exponen el secreto");
  const payload = JSON.parse(scalar(`SELECT payload::text FROM webhook_delivery WHERE webhook_id='${c.body.webhook_id}' LIMIT 1`));
  assert.equal(schemaErrors("urn:spazia:schema:webhook-event:1", payload), 0, "el cuerpo cumple el esquema del evento");
  // SPEC-022 §2.1 A: con entregas en curso, 409; tras pausar se puede borrar.
  assert.equal((await api(core!, "DELETE", `${W}/${c.body.webhook_id}`, adm)).status, 409, "activo con entrega en curso");
  assert.equal((await api(core!, "PATCH", `${W}/${c.body.webhook_id}`, adm, { status: "paused" })).status, 200);
  assert.equal((await api(core!, "DELETE", `${W}/${c.body.webhook_id}`, adm)).status, 204, "pausado, se puede borrar");
});

test("FE-87 · la retención del uso por hora borra lo anterior a 90 días y conserva lo reciente", { skip: skipOf("FE-87", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const c = (await mkClient(actor("admin", [], { mfa: true }), [s.spaceId])).body;
  const count = (cond: string) => scalar(`SELECT count(*) FROM api_client_usage_hour WHERE api_client_id='${c.api_client_id}' AND ${cond}`);
  for (const days of [91, 89]) run(`INSERT INTO api_client_usage_hour (api_client_id, space_id, hour, requests, throttled) VALUES ('${c.api_client_id}', '${s.spaceId}', date_trunc('hour', now() - interval '${days} days'), 1, 0)`);
  await waitFor("purga", async () => count("hour < now() - interval '90 days'"), (n) => n === "0", 60_000, 2000);
  assert.equal(count("hour > now() - interval '90 days'"), "1", "lo reciente se conserva");
});

test("FE-87 · una ráfaga concurrente de consultas autorizadas se atiende sin errores", { skip: skipOf("FE-87", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const c = (await mkClient(actor("admin", [], { mfa: true }), [s.spaceId], { quota_per_minute: 600 })).body;
  const out = await Promise.all(Array.from({ length: 80 }, () => pub(`/spaces/${s.spaceId}`, c.api_key).then((r) => r.status)));
  assert.deepEqual([...new Set(out)], [200]);
});

test("FE-88 · pausar no depende del destino actual; reactivar sí lo valida y en pausa no se reenvía", { skip: skipOf("FE-88", ENV), timeout: 180_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true });
  const W = `/api/v1/spaces/${s.spaceId}/webhooks`;
  const c = await api(core!, "POST", W, adm, { url: "https://93.184.216.34/h", event_types: ["webhook.ping"], status: "active" });
  assert.equal(c.status, 201);
  const id = c.body.webhook_id;
  assert.equal((await api(core!, "POST", `${W}/${id}/test`, adm)).status, 202);
  const items = await waitFor("entrega", async () => (await api(core!, "GET", `${W}/${id}/deliveries`, adm)).body?.items ?? [], (xs: any[]) => xs.length >= 1, 60_000, 2000);
  // El destino pasa a ser una dirección no permitida (equivale a un cambio de resolución de nombre).
  run(`UPDATE webhook SET url='https://127.0.0.1/h' WHERE webhook_id='${id}'`);
  assert.equal((await api(core!, "PATCH", `${W}/${id}`, adm, { status: "paused" })).status, 200, "se puede pausar");
  run(`UPDATE webhook_delivery SET state='dead' WHERE webhook_id='${id}'`);
  const delivery = (items as any[])[0].webhook_delivery_id;
  assert.equal((await api(core!, "POST", `${W}/${id}/deliveries/${delivery}/redeliver`, adm)).status, 409, "en pausa no se reenvía");
  assert.equal((await api(core!, "PATCH", `${W}/${id}`, adm, { status: "active" })).status, 400, "reactivar valida el destino");
});
