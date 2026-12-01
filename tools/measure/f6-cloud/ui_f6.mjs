// LOTE-F6-01 · vistas principales en la nube tras el pulido: accesibilidad, desbordes, textos vetados, formatos,
// fondos y capturas. Sesiones SD-11 sin imprimirlas; restaura las preferencias al terminar.
// Uso desde la raíz:  node tools/measure/f6-cloud/ui_f6.mjs [salida.json]   (SHOTS=docs/evidence/figs_f6)
import { createRequire } from "node:module";
import { execFileSync } from "node:child_process";
import { writeFileSync, mkdirSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
const require = createRequire(process.cwd() + "/frontend/package.json");
const { chromium } = require("@playwright/test");
const { default: AxeBuilder } = require("@axe-core/playwright");
const BASE = process.env.SPAZIA_BASE || "https://d1g2zzruwt6jg.cloudfront.net";
const SHOTS = process.env.SHOTS || "docs/evidence/figs_f6";
mkdirSync(SHOTS, { recursive: true });
const OUT = process.argv[2] || join(tmpdir(), "spazia-ui-f6.json");
const BAD = /simulad|sint[eé]tic|\bmock\b|undefined|\bnull\b|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;
const NAN = /\bNaN\b/; // sensible a mayúsculas: «nan» dentro de una palabra no es un valor roto
const VIEWS = {
  user: ["/panel", "/map", "/bookings", "/events", "/notices", "/profile"],
  operator: ["/panel", "/ops/alerts", "/ops/alarm-performance", "/ops/board", "/ops/incidents", "/ops/stats", "/ops/analysis", "/ops/devices"],
  admin: ["/admin/fleet", "/admin/spaces", "/admin/users", "/admin/costs", "/admin/audit"],
};
const rows = [];
const check = (what, ok, det = "") => {
  rows.push({ what, ok: !!ok, det: String(det).slice(0, 300), t: new Date().toISOString() });
  console.log(ok ? "OK   " : "FALLA", what, "|", String(det).slice(0, 200));
  writeFileSync(OUT, JSON.stringify({ harness: "ui_f6", base: BASE, rows }, null, 1));
};
const session = (role) => JSON.parse(execFileSync("aws", ["--profile", "spazia-deploy", "--region", "us-east-1", "ssm", "get-parameter", "--with-decryption",
  "--name", `/tesis-spazia/prod/test-sessions/${role}`, "--query", "Parameter.Value", "--output", "text"], { env: { ...process.env, MSYS_NO_PATHCONV: "1" } }).toString());

const browser = await chromium.launch();
async function open(role, width, height) {
  const s = session(role);
  const ctx = await browser.newContext({ viewport: { width, height }, locale: "es-PE", timezoneId: "America/Lima", colorScheme: process.env.THEME || "light" });
  await ctx.addCookies([{ name: "__Host-session", value: s.session, url: BASE, secure: true, httpOnly: true }, { name: "XSRF-TOKEN", value: s.csrf, url: BASE, secure: true }]);
  await ctx.addInitScript(() => localStorage.setItem("spazia.session", "1"));
  await ctx.route("**/api/v1/auth/sessions/current", (r) => (r.request().method() === "DELETE" ? r.abort() : r.continue()));
  const page = await ctx.newPage();
  page.setDefaultTimeout(20000);
  const errors = [];
  page.on("console", (m) => m.type() === "error" && errors.push(m.text().slice(0, 160)));
  page.on("pageerror", (e) => errors.push(e.message.slice(0, 160)));
  const headers = { "X-CSRF-Token": s.csrf, Origin: BASE };
  const go = async (path) => {
    await page.goto(BASE + path, { waitUntil: "load" });
    await page.locator("main h1").first().waitFor({ timeout: 20000 }).catch(() => {});
    await page.waitForTimeout(2500);
  };
  return { ctx, page, go, errors, headers };
}

for (const [role, views] of Object.entries(VIEWS)) {
  for (const [width, height] of [[1366, 768], [1920, 1080], [390, 844]]) {
    const who = await open(role, width, height);
    for (const path of views) {
      const label = `${role} ${path} ${width}`;
      try {
        who.errors.length = 0;
        await who.go(path);
        const title = await who.page.locator("main h1").first().innerText().catch(() => "");
        const text = await who.page.locator("main").innerText().catch(() => "");
        const wide = await who.page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
        const axe = await new AxeBuilder({ page: who.page }).withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa"]).analyze();
        const grave = axe.violations.filter((v) => ["serious", "critical"].includes(v.impact)).map((v) => `${v.id}×${v.nodes.length}`);
        const bad = text.match(BAD)?.[0] || text.match(NAN)?.[0];
        const name = `${role}${path.replaceAll("/", "_")}_${width}.png`;
        await who.page.screenshot({ path: join(SHOTS, name) });
        check(label, title && wide <= 1 && !grave.length && !bad && !who.errors.length,
          `título=${title} desborde=${wide} axe=${grave.join(",") || 0} vetado=${bad || "no"} consola=${who.errors.slice(0, 2).join(" / ") || 0}`);
      } catch (e) {
        check(label, false, e.message.split("\n")[0]);
      }
    }
    await who.ctx.close();
  }
}

// Preferencias: 12 h con fecha larga, un fondo y una fuente, en pantalla grande; al final se restauran.
const who = await open("user", 1920, 1080);
const url = `${BASE}/api/v1/me/preferences`;
const before = await who.ctx.request.get(url);
const values = (await before.json()).values;
const put = async (next) => {
  const { version } = await (await who.ctx.request.get(url)).json();
  return who.ctx.request.put(url, { data: { values: next, expected_version: version }, headers: who.headers });
};
try {
  for (const backdrop of ["nodes", "contours", "halos", "daylight"]) {
    const r = await put({ ...values, hour_format: "12h", date_format: "long", backdrop });
    who.errors.length = 0;
    await who.go("/bookings");
    await who.page.waitForTimeout(1500);
    const live = await who.page.evaluate(() => document.documentElement.hasAttribute("data-backdrop-live"));
    await who.page.screenshot({ path: join(SHOTS, `fondo_${backdrop}_1920.png`) });
    check(`fondo ${backdrop}`, r.ok() && live && !who.errors.length, `guardado=${r.status()} activo=${live} consola=${who.errors[0] || 0}`);
  }
  // El buzón puede estar vacío (sin fechas): se leen también reservas y eventos, que muestran fechas absolutas.
  let text = "";
  for (const path of ["/notices", "/bookings", "/events"]) {
    await who.go(path);
    await who.page.waitForLoadState("networkidle").catch(() => {});
    text += "\n" + (await who.page.locator("main").innerText());
  }
  const long = /\d{1,2} de [a-záéíóú]+/i.test(text);
  const h24 = text.match(/\b(1[3-9]|2[0-3]):[0-5]\d\b/)?.[0];
  check("formatos 12 h y fecha larga en avisos, reservas y eventos", long && !h24, `fecha_larga=${long} hora_24=${h24 || "no"}`);
} finally {
  const r = await put(values);
  check("preferencias restauradas", r.ok(), r.status());
}
await browser.close();
const bad = rows.filter((r) => !r.ok).length;
console.log(`== ui_f6: n=${rows.length} fallas=${bad} · crudo ${OUT}`);
process.exit(bad ? 1 : 0);
