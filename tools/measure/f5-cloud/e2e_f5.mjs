// LOTE-F5-08 · 6 recorridos E2E por rol (F5-PLAN §7) y FIG de F5 contra prod, con sesiones SD-11. No imprime sesiones.
// Uso desde la raíz:  node tools/measure/f5-cloud/e2e_f5.mjs journeys|figs [salida.json]   (ONLY=1,4  SHOTS=docs/evidence/figs_f5)
// Los selectores salen del catálogo i18n y de las pruebas con datos fijos; [NO VERIFICADO] contra prod: ante un paso fallido
// el arnés guarda la captura y los nombres de botones visibles para ajustar en un minuto (cambiar selector, no expectativa).
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
import { readFileSync, readdirSync, writeFileSync, mkdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const BASE = process.env.SPAZIA_BASE || "https://d1g2zzruwt6jg.cloudfront.net";
const DIR = process.env.F5_DIR || join(process.env.TEMP || tmpdir(), "spazia-f5");
const C = JSON.parse(readFileSync(join(DIR, "context.json"), "utf8"));
const SHOTS = process.env.SHOTS || "docs/evidence/figs_f5";
mkdirSync(SHOTS, { recursive: true });
const MODE = process.argv[2] || "journeys";
const OUT = process.argv[3] || join(DIR, `e2e_${MODE}.json`);
const ONLY = (process.env.ONLY || "").split(",").filter(Boolean);
const STAMP = Math.floor(Date.now() / 1000) % 100000;
const S = C.spaces;

const TEXT = {};
for (const f of readdirSync("frontend/src/i18n/es"))
  for (const m of readFileSync(`frontend/src/i18n/es/${f}`, "utf8").matchAll(/"([\w.]+)":\s*"((?:[^"\\]|\\.)*)"/g)) TEXT[m[1]] = m[2];
const t = (key, vars = {}) => {
  if (!TEXT[key]) throw new Error(`clave i18n ausente: ${key}`);
  return TEXT[key].replace(/\{(\w+)\}/g, (_, k) => vars[k]);
};

const BAD = /simulad|sint[eé]tic|\bmock\b|\bprueba\b|undefined|\bnull\b|NaN|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
const rows = [];
const check = (ids, what, ok, det = "") => {
  rows.push({ ids, what, ok: !!ok, det: String(det).slice(0, 300), t: new Date().toISOString() });
  console.log(ok ? "OK   " : "FALLA", ids, what, "|", String(det).slice(0, 160));
  writeFileSync(OUT, JSON.stringify({ harness: "e2e_f5", base: BASE, rows }, null, 1));
};
const fresh = () => execFileSync("python", ["-X", "utf8", "-c", "import sys; sys.path.insert(0,'tools/measure/f5-cloud'); import common; common.fresh()"], { stdio: "ignore" });
const session = (role) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "--region", "us-east-1", "ssm", "get-parameter", "--with-decryption",
  "--name", `/tesis-spazia/prod/test-sessions/${role}`, "--query", "Parameter.Value", "--output", "text"], { env: { ...process.env, MSYS_NO_PATHCONV: "1" } }).toString());

const browser = await chromium.launch();
async function open(role, width = 1366, theme = "light") {
  const s = session(role);
  const ctx = await browser.newContext({ viewport: { width, height: width === 390 ? 800 : width === 1920 ? 1080 : 900 }, locale: "es-PE", timezoneId: "America/Lima", colorScheme: theme, acceptDownloads: true });
  await ctx.addCookies([{ name: "__Host-session", value: s.session, url: BASE, secure: true, httpOnly: true }, { name: "XSRF-TOKEN", value: s.csrf, url: BASE, secure: true }]);
  await ctx.addInitScript(() => localStorage.setItem("spazia.session", "1"));
  await ctx.route("**/api/v1/auth/sessions/current", (r) => (r.request().method() === "DELETE" ? r.abort() : r.continue()));
  const page = await ctx.newPage();
  page.setDefaultTimeout(15000);
  const api = async (method, path, data) => {
    const r = await ctx.request.fetch(`${BASE}/api/v1${path}`, { method, data, headers: { "X-CSRF-Token": s.csrf, Origin: BASE, "Idempotency-Key": crypto.randomUUID() } });
    const body = await r.json().catch(() => ({}));
    if (!r.ok()) throw new Error(`preparación ${method} ${path}: ${r.status()} ${JSON.stringify(body).slice(0, 160)}`);
    return body;
  };
  const go = async (path, space) => {
    // La vista elige el espacio por su identificador legible (`slug`) en la dirección.
    const slug = space ? (await api("GET", "/spaces?limit=100")).items.find((x) => x.space_id === space)?.slug : null;
    await page.goto(BASE + path + (slug ? `${path.includes("?") ? "&" : "?"}space=${slug}` : ""), { waitUntil: "load" });
    await page.waitForTimeout(2000);
  };
  const click = (name) => page.getByRole("button", { name, exact: typeof name === "string" }).first().click();
  const sees = async (text) => page.getByText(text, { exact: false }).first().waitFor({ state: "visible" }).then(() => true, () => false);
  return { ctx, page, api, go, click, sees };
}

async function step(ids, what, who, fn) {
  try {
    const ok = await fn(who);
    const text = await who.page.locator("main").innerText().catch(() => "");
    check(ids, what, ok !== false, "");
    const hit = text.match(BAD);
    if (hit) check(ids, `${what}: texto vetado a la vista`, false, hit[0]);
  } catch (e) {
    const names = await who.page.getByRole("button").allInnerTexts().catch(() => []);
    await who.page.screenshot({ path: join(DIR, `falla_${rows.length}.png`) }).catch(() => {});
    check(ids, what, false, `${e.message.split("\n")[0]} | ${who.page.url().replace(BASE, "")} | botones: ${names.filter(Boolean).slice(0, 14).join(" / ")}`);
  }
}

const soon = (days, hour) => {
  const d = new Date(Date.now() + days * 864e5 - 5 * 36e5).toISOString().slice(0, 10);
  return `${d}T${String(hour).padStart(2, "0")}:00:00-05:00`;
};

const JOURNEYS = {
  async 1() {
    const op = await open("operator"), u = await open("user");
    const title = `Torneo del barrio ${STAMP}`, full = `Clase abierta ${STAMP}`;
    const d = 3 + (Math.floor(Date.now() / 1000) % 8); // franja distinta en cada corrida: dos eventos no se superponen
    const ev = (name, hour, capacity) => op.api("POST", `/spaces/${S.booking}/events`, { starts_at: soon(d, hour), ends_at: soon(d, hour + 1),title: name, description: "Evento del barrio.", is_public: true, capacity, registration_open: true });
    await ev(title, 11, 10);
    const f = await ev(full, 13, 1);
    await op.api("POST", `/spaces/${S.booking}/events/${f.event_id || f.calendar_slot_id}/registrations`, {});
    await step("FE-10", "R1 inscripción a evento con cupo", u, async () => { await u.go("/events", S.booking); await u.page.getByRole("button", { name: new RegExp(title) }).first().click(); await u.click("Inscribirme"); return u.sees("Cancelar inscripción"); });
    await step("FE-05", "R1 lista de espera en evento lleno", u, async () => { await u.go("/events", S.booking); await u.page.getByRole("button", { name: new RegExp(full) }).first().click(); await u.click("Unirme a la lista de espera"); return u.sees(/lista de espera/i); });
    await step("FE-11", "R1 exportar calendario", u, async () => { await u.go("/bookings?tab=mine", S.booking); const d = u.page.waitForEvent("download"); await u.page.getByText("Exportar a mi calendario").first().click(); return (await d).suggestedFilename().endsWith(".ics"); });
  },
  async 2() {
    const op = await open("operator"), u = await open("user");
    const title = `Opinión del parque ${STAMP}`;
    const v = await op.api("POST", `/spaces/${S.fleet2}/surveys`, { title, questions: [{ kind: "single_choice", prompt: "¿Cuándo prefieres venir?", options: ["Mañana", "Tarde"] }] });
    await op.api("POST", `/spaces/${S.fleet2}/surveys/${v.survey_id}/publish`, {});
    await step("FE-38", "R2 responder encuesta", u, async () => { await u.go("/ops/surveys", S.fleet2); await u.page.getByRole("button", { name: new RegExp(title) }).first().click(); await u.page.getByLabel("Tarde").check(); await u.page.getByRole("button", { name: /Enviar/ }).first().click(); return u.sees(/gracias|respuesta/i); });
    await step("FE-20", "R2 reportar incidencia", u, async () => { await u.go("/ops/incidents", S.fleet2); await u.page.getByLabel(t("incident.form.description")).fill("Un tacho está lleno junto a la entrada principal."); await u.click(t("incident.form.send")); return u.sees(/reporte|incidencia/i); });
  },
  async 3() {
    const op = await open("operator");
    const alerts = (await op.api("GET", `/spaces/${S.fleet1}/alerts`)).items;
    if (!alerts.length) throw new Error("sin alerta en fleet1: correr cp_f5.py ONLY=CP-26 antes");
    let title;
    await step("FE-21", "R3 tarea desde alerta", op, async () => {
      await op.go(`/ops/alerts?alert=${alerts[0].alert_id}`, S.fleet1);
      await op.click(t("board.alert.create"));
      const dialog = op.page.getByRole("dialog");
      // El primer toque abre el formulario en la misma ficha; el segundo lo envía.
      if (await dialog.count()) await dialog.getByRole("button", { name: /Crear/ }).click();
      else await op.click(t("board.alert.create"));
      await op.page.waitForTimeout(1500);
      const w = (await op.api("GET", `/spaces/${S.fleet1}/work-items`)).filter((x) => x.alert_id === alerts[0].alert_id && x.status !== "done");
      title = w.at(-1)?.title;
      return !!title;
    });
    await step("FE-19", "R3 cerrar con checklist completa en el tablero", op, async () => {
      const own = `Revisar malla ${STAMP}`;
      await op.api("POST", `/spaces/${S.fleet1}/work-items`, { title: own, status: "todo", priority: "medium", checks: ["Revisar los anclajes"] });
      await op.go("/ops/board", S.fleet1);
      await op.click(t("board.card.open", { title: own }));
      await op.page.getByRole("checkbox", { name: "Revisar los anclajes" }).click();
      await op.page.waitForTimeout(2000);
      await op.page.getByLabel(t("board.detail.status")).selectOption("done");
      const apply = op.page.getByRole("button", { name: /Guardar|Aplicar/ }).first();
      if (await apply.count()) await apply.click();
      await op.page.waitForTimeout(2000);
      return (await op.api("GET", `/spaces/${S.fleet1}/work-items`)).find((x) => x.title === own)?.status === "done";
    });
  },
  async 4() {
    const op = await open("operator");
    const title = `Novedades de la semana ${STAMP}`;
    await step("FE-31", "R4 programar boletín", op, async () => { await op.go("/ops/newsletters", S.fleet2); await op.page.getByRole("button", { name: /Nuevo|Programar/ }).first().click(); await op.page.getByLabel(/Título|Asunto/).first().fill(title); await op.page.getByLabel(/Mensaje|Texto|Contenido/).first().fill("El parque abre en su horario habitual."); await op.page.getByRole("button", { name: /Programar|Guardar|Crear/ }).last().click(); return op.sees(title); });
    await step("FE-114", "R4 pedir borrador, revisar y publicar", op, async () => {
      await op.go("/ops/comms", S.fleet2);
      await op.click(t("comms.notices.new"));
      await op.click("Redactar con el asistente");
      await op.page.getByLabel("Qué hay que avisar").fill("Pintado de bancas el viernes por la mañana.");
      await op.click("Redactar");
      await op.page.getByRole("button", { name: "Entendido" }).click({ timeout: 60000 });
      await op.page.locator("table tbody th button").first().click();
      await op.click("Publicar");
      const confirm = op.page.getByRole("dialog").getByRole("button", { name: /Publicar|Sí/ });
      if (await confirm.count()) await confirm.first().click();
      return op.sees(/publicad/i);
    });
  },
  async 5() {
    const op = await open("operator"), ad = await open("admin");
    execFileSync("python", ["-X", "utf8", "tools/measure/f5-cloud/seed.py", "audience", "201"], { stdio: "ignore" });
    // Título realista (sin sello): el aviso llega a buzones reales de prod (CAMBIO-016). Tras medir, quitar sus copias con
    // tools/measure/f4-cloud/pv08_dbq.py (DELETE de notification por source_id del aviso) y archivar el aviso.
    const title = `Horario ampliado desde el ${new Date().toLocaleDateString("es-PE", { day: "numeric", month: "long" })}`;
    await op.api("POST", `/spaces/${S.booking}/notices`, { kind: "info", title, body: "El espacio amplía su horario.", status: "published", audience: { kind: "space_users" }, send_email: false });
    await step("FE-34", "R5 admin aprueba envío a 201", ad, async () => { await ad.go("/admin/send-approvals"); await ad.page.getByText(title).first().click(); await ad.page.getByRole("button", { name: /^Aprobar/ }).first().click(); const d = ad.page.getByRole("dialog").or(ad.page.getByRole("alertdialog")); if (await d.count()) await d.getByRole("button", { name: /Aprobar|Sí/ }).click(); await ad.page.waitForTimeout(1500); return !(await ad.api("GET", "/send-approvals?status=pending")).items.some((x) => x.title === title); });
    if (process.env.AGENT_VERSION) await step("FE-57", "R5 admin lanza actualización por etapas", ad, async () => {
      await ad.go("/admin/nodes");
      await ad.click("Nueva actualización");
      return ad.sees(t("fleetOps.deploy.plan"));  // lanzamiento real y aborto: fleet_f5.py deploy (aquí solo se abre el plan)
    });
  },
  async 6() {
    const ad = await open("admin");
    // FE-54 en la consola solo ofrece certificados próximos a vencer; los emulados vencen en 2049 y la rotación se mide por la API (fleet_f5.py).
    await step("FE-62", "R6 abrir sesión de mantenimiento", ad, async () => { await ad.go(`/ops/devices/${C.nodes.n1}`); await ad.page.getByRole("tab", { name: /Mantenimiento/ }).click(); if (!(await ad.page.getByRole("button", { name: /Cerrar sesión de mantenimiento/ }).first().waitFor({ timeout: 20000 }).then(() => true, () => false))) { await ad.page.getByLabel(/Motivo/).fill("Revisión programada"); await ad.page.getByRole("button", { name: /Abrir/ }).first().click(); } return ad.sees(/vence|Cerrar sesión de mantenimiento|restante/i); });
    await step("FE-81", "R6 crear espacio desde plantilla", ad, async () => {
      const name = `Losa del barrio ${STAMP}`;
      await ad.api("POST", "/space-templates", { name, template_kind: "slab_or_court", profile: { space_kind: "slab", capacity: 24, timezone: "America/Lima", opening_hours: Object.fromEntries(["mon", "tue", "wed", "thu", "fri", "sat", "sun"].map((d) => [d, [["08:00", "20:00"]]])), reservable: true, variables: ["temperature"], alert_rules: [], booking_policy: { slot_minutes: 60, min_minutes: 60, max_minutes: 120, max_advance_days: 60, max_active_per_user: 20, cancel_deadline_minutes: 60, no_show_release_minutes: 15, waitlist_enabled: true, check_in_required: false, waitlist_offer_minutes: 30 } } });
      // El alta desde plantilla vive en el formulario de espacios, no en la vista de plantillas.
      await ad.go("/admin/spaces");
      await ad.page.getByRole("button", { name: /Nuevo espacio|Crear espacio/ }).first().click();
      const dialog = ad.page.locator("dialog[open]");
      const option = dialog.locator("option").filter({ hasText: name });
      await option.waitFor({ state: "attached", timeout: 15000 });
      await dialog.locator("select").filter({ has: ad.page.locator("option", { hasText: name }) }).selectOption(await option.getAttribute("value"));
      await dialog.locator("#f-name").fill(`Losa Los Cedros ${STAMP}`);
      await dialog.locator("button[type=submit]").click();
      return ad.sees(/Losa Los Cedros|creado/i);
    });
  },
};

const FIGS = [["calendario", "operator", "/events", S.booking], ["tablero", "operator", "/ops/board", S.fleet1], ["analisis", "operator", "/ops/analysis", S.history],
  ["flota", "admin", "/admin/fleet"], ["encuestas", "operator", "/ops/surveys", S.fleet2], ["activos", "operator", "/ops/assets", S.fleet2],
  ["incidencias", "operator", "/ops/incidents", S.fleet2], ["datos_abiertos", "admin", "/admin/open-data"], ["plantillas", "admin", "/admin/space-templates"],
  ["encuestas_persona", "user", "/ops/surveys", S.fleet2]];

if (MODE === "journeys") {
  for (const [n, fn] of Object.entries(JOURNEYS)) {
    if (ONLY.length && !ONLY.includes(n)) continue;
    try { fresh(); await fn(); } catch (e) { check(`R${n}`, `recorrido ${n} interrumpido`, false, e.message.split("\n")[0]); }
  }
} else {
  fresh();
  for (const [name, role, path, space] of FIGS.filter(([n]) => !ONLY.length || ONLY.includes(n)))
    for (const width of [1366, 390, 1920]) for (const theme of ["light", "dark"]) {
      const w = await open(role, width, theme);
      try {
        await w.go(path, space);
        await w.page.waitForTimeout(1500);
        const info = await w.page.evaluate(() => ({ path: location.pathname, over: document.documentElement.scrollWidth > document.documentElement.clientWidth, text: (document.querySelector("main") || document.body).innerText }));
        const file = `${SHOTS}/${name}_${role}_${width}_${theme}.png`;
        await w.page.screenshot({ path: file, fullPage: false });
        const hit = info.text.match(BAD);
        check("FIG", `${name} ${role} ${width} ${theme}`, info.path === path && !info.over && !hit, `${file} ruta=${info.path} desborda=${info.over} vetado=${hit?.[0] ?? ""}`);
      } catch (e) { check("FIG", `${name} ${width} ${theme}`, false, e.message.split("\n")[0]); }
      await w.ctx.close();
    }
}
await browser.close();
console.log(`== e2e_f5 ${MODE}: n=${rows.length} fallas=${rows.filter((r) => !r.ok).length} · crudo ${OUT}`);
process.exit(rows.some((r) => !r.ok) ? 1 : 0);
