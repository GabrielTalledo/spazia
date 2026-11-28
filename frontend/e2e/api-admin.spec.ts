// «API y webhooks» (LOTE-F4-05, SPEC-022, FE-87, FE-88): clave mostrada una sola vez, alcance y cuota, uso por hora,
// revocación con segundo factor; webhooks con destino rechazado, secreto una vez, pausa, comprobación, reenvío y borrado
// bloqueado; rol, teclado, axe, 390 px, términos vetados y CLS. La API se simula en el borde de la red.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import "../src/features/identity/registerMessages";
import { registerMessages, t } from "../src/i18n";
import { integrationMessages } from "../src/i18n/es/integration";
import { ESPACIO_ID, conPanel, conSesion, medirCls, type Rol } from "./apoyo";

registerMessages(integrationMessages);

function vetados(): RegExp[] {
  const texto = readFileSync(join(process.cwd(), "..", "tools", "policy", "ui-terms.txt"), "utf8");
  return texto
    .split(/\r?\n/)
    .filter((l) => l.trim() && !l.startsWith("#"))
    .map((l) => {
      const patron = l.split("|").slice(1).join("|");
      return new RegExp(patron.replace(/\(\?-i:/g, "(?:"), patron.includes("(?-i:") ? "" : "i");
    });
}

async function revisar(page: Page) {
  await page.evaluate(() =>
    Promise.all(
      document
        .getAnimations()
        .filter((a) => a.effect?.getTiming().iterations !== Infinity)
        .map((a) => a.finished.catch(() => undefined)),
    ),
  );
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(
    axe.violations
      .filter((v) => v.impact === "serious" || v.impact === "critical")
      .map((v) => [v.id, v.nodes.map((n) => `${n.html} ${n.failureSummary}`)]),
  ).toEqual([]);
  const medidas = await page.evaluate(() => ({
    horizontal: document.documentElement.scrollWidth - window.innerWidth,
    texto: document.body.innerText,
  }));
  expect(medidas.horizontal).toBeLessThanOrEqual(0);
  expect(medidas.texto).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-/i);
  expect(
    vetados()
      .filter((re) => re.test(medidas.texto))
      .map(String),
  ).toEqual([]);
}

const id = (grupo: string, n: number) => `00000000-0000-4000-8000-000000000${grupo}${n}`;
const hace = (min: number) => new Date(Date.now() - min * 60_000).toISOString();
const ESPACIO_2 = id("a", 2).slice(0, -2) + "a2";
const CLAVE = `spz_k7m2q9xa.${"Zq3".repeat(14)}x`;
const SECRETO = `whsec${"Rb7".repeat(14)}`;

type Registro = Record<string, unknown>;
interface Escenario {
  clientes: Registro[];
  webhooks: Registro[];
  entregas: Registro[];
  enviado: { metodo: string; ruta: string; cuerpo: unknown }[];
  pedirCodigo: boolean;
  borradoBloqueado: boolean;
}

const cliente = (n: number, p: object = {}): Registro => ({
  api_client_id: id("0d", n),
  name: n === 1 ? "Campus virtual" : "Pantalla del gimnasio",
  key_prefix: n === 1 ? "spz_ab12cd34" : "spz_ef56gh78",
  scopes: n === 1 ? ["space:read", "aggregates:read"] : ["space:read"],
  quota_per_minute: n === 1 ? 120 : 30,
  status: "active",
  last_used_at: hace(12),
  space_ids: n === 1 ? [ESPACIO_ID, ESPACIO_2] : [ESPACIO_ID],
  created_at: hace(60 * 24 * 10),
  revoked_at: null,
  ...p,
});

const webhook = (n: number, p: object = {}): Registro => ({
  webhook_id: id("0e", n),
  url: n === 1 ? "https://campus.example.edu/avisos" : "https://mesa.example.org/eventos",
  event_types: n === 1 ? ["alert.opened", "alert.closed"] : ["report.ready"],
  status: n === 1 ? "active" : "disabled",
  description: n === 1 ? "Avisos al campus virtual" : undefined,
  consecutive_failures: n === 1 ? 0 : 10,
  created_at: hace(60 * 24 * 5),
  last_delivery_at: hace(30),
  ...p,
});

const entrega = (n: number, p: object = {}): Registro => ({
  webhook_delivery_id: id("0f", n),
  event_id: id("1f", n),
  event_type: "alert.opened",
  state: "delivered",
  attempts: 1,
  last_status: 200,
  delivered_at: hace(30 + n),
  next_attempt_at: null,
  last_error: null,
  created_at: hace(31 + n),
  redelivery_of: null,
  ...p,
});

function escenario(): Escenario {
  return {
    clientes: [cliente(1), cliente(2, { status: "revoked", revoked_at: hace(60), last_used_at: null })],
    webhooks: [webhook(1), webhook(2)],
    entregas: [
      entrega(1),
      entrega(2, { state: "dead", attempts: 4, last_status: 500, last_error: "http_status", delivered_at: null }),
      entrega(3, {
        event_type: "alert.closed",
        state: "retrying",
        attempts: 2,
        last_error: "connection",
        last_status: null,
        delivered_at: null,
        next_attempt_at: new Date(Date.now() + 300_000).toISOString(),
      }),
    ],
    enviado: [],
    pedirCodigo: false,
    borradoBloqueado: false,
  };
}

async function conIntegracion(page: Page, rol: Rol, e: Escenario = escenario(), demora = 0) {
  await conSesion(page, rol);
  await conPanel(page);
  const espacios = {
    items: [
      { space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" },
      { space_id: ESPACIO_2, name: "Losa Sur", slug: "losa-sur", kind: "court", status: "active" },
    ],
    next_cursor: null,
  };
  await page.route("**/api/v1/spaces**", async (r) => {
    if (demora) await new Promise((ok) => setTimeout(ok, demora));
    return r.fulfill({ json: espacios });
  });
  await page.route("**/api/v1/auth/sessions/totp", (r) => r.fulfill({ status: 204, body: "" }));
  const anotar = (r: import("@playwright/test").Route) => {
    const req = r.request();
    const cuerpo = req.postData() ? (req.postDataJSON() as Registro) : null;
    const ruta = new URL(req.url()).pathname.replace("/api/v1/", "");
    if (req.method() !== "GET") e.enviado.push({ metodo: req.method(), ruta, cuerpo });
    return { metodo: req.method(), ruta, cuerpo };
  };
  const exigir = () => {
    if (!e.pedirCodigo) return null;
    e.pedirCodigo = false;
    return { status: 403, json: { title: "x", status: 403, code: "totp_required" } };
  };

  await page.route("**/api/v1/api-clients**", async (r) => {
    const { metodo, ruta, cuerpo } = anotar(r);
    if (demora) await new Promise((ok) => setTimeout(ok, demora));
    const [, clave, accion] = ruta.split("/");
    if (!clave) {
      if (metodo === "GET") return r.fulfill({ json: e.clientes });
      const no = exigir();
      if (no) return r.fulfill(no);
      const nuevo = cliente(3, {
        ...cuerpo,
        key_prefix: `spz_${"k7m2".concat("q9xa")}`,
        last_used_at: null,
        created_at: hace(0),
      });
      e.clientes.push(nuevo);
      return r.fulfill({ status: 201, json: { ...nuevo, api_key: CLAVE } });
    }
    const c = e.clientes.find((x) => x.api_client_id === clave)!;
    if (accion === "usage") {
      const fin = Math.floor(Date.now() / 3_600_000) * 3_600_000;
      const buckets = [1, 2, 5, 9].map((h, i) => ({
        hour: new Date(fin - h * 3_600_000).toISOString(),
        requests: 40 + i * 25,
        throttled: i === 2 ? 6 : 0,
      }));
      return r.fulfill({ json: { api_client_id: clave, from: hace(24 * 60), to: new Date().toISOString(), buckets } });
    }
    if (accion === "revoke") {
      const no = exigir();
      if (no) return r.fulfill(no);
      Object.assign(c, { status: "revoked", revoked_at: hace(0) });
    }
    return r.fulfill({ json: c });
  });

  await page.route("**/api/v1/spaces/*/webhooks**", async (r) => {
    const { metodo, ruta, cuerpo } = anotar(r);
    const partes = ruta.split("/");
    const [espacio, , hookId, accion, entregaId] = partes.slice(1);
    const propios = e.webhooks.filter((w) => (espacio === ESPACIO_ID ? true : w.space === espacio));
    if (!hookId) {
      if (metodo === "GET") return r.fulfill({ json: espacio === ESPACIO_ID ? propios : [] });
      const no = exigir();
      if (no) return r.fulfill(no);
      const url = String(cuerpo?.url);
      if (url.includes("169.254.169.254"))
        return r.fulfill({
          status: 400,
          json: { title: "x", status: 400, errors: [{ field: "url", message: "x", code: "destination_not_allowed" }] },
        });
      const nuevo = webhook(3, { ...cuerpo, consecutive_failures: 0, last_delivery_at: null, created_at: hace(0) });
      e.webhooks.push(nuevo);
      return r.fulfill({ status: 201, json: { ...nuevo, secret: SECRETO } });
    }
    const w = e.webhooks.find((x) => x.webhook_id === hookId)!;
    if (accion === "deliveries" && !entregaId)
      return r.fulfill({ json: { items: hookId === id("0e", 1) ? e.entregas : [], next_cursor: null } });
    if (accion === "deliveries") {
      const original = e.entregas.find((d) => d.webhook_delivery_id === entregaId)!;
      const copia = entrega(9, {
        event_id: original.event_id,
        event_type: original.event_type,
        state: "pending",
        attempts: 0,
        last_status: null,
        delivered_at: null,
        redelivery_of: entregaId,
        created_at: hace(0),
      });
      e.entregas = [copia, ...e.entregas];
      return r.fulfill({ status: 202, json: copia });
    }
    if (accion === "test") {
      const ping = entrega(8, {
        event_type: "webhook.ping",
        state: "pending",
        attempts: 0,
        last_status: null,
        delivered_at: null,
        created_at: hace(0),
      });
      e.entregas = [ping, ...e.entregas];
      return r.fulfill({ status: 202, json: ping });
    }
    if (accion === "rotate-secret") return r.fulfill({ json: { ...w, secret: `${SECRETO}n` } });
    if (metodo === "DELETE") {
      if (e.borradoBloqueado) return r.fulfill({ status: 409, json: { title: "x", status: 409 } });
      e.webhooks = e.webhooks.filter((x) => x !== w);
      return r.fulfill({ status: 204, body: "" });
    }
    if (metodo === "PATCH") {
      const no = exigir();
      if (no) return r.fulfill(no);
      Object.assign(w, cuerpo);
    }
    return r.fulfill({ json: w });
  });
  return e;
}

const titulo = (page: Page) => page.getByRole("heading", { level: 1, name: t("apiadm.title") });
const pestana = (page: Page, clave: "apiadm.tab.keys" | "apiadm.tab.hooks") =>
  page.getByRole("tab", { name: t(clave) });

test("/admin/api: claves con alcance, cuota y uso por hora", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await conIntegracion(page, "admin");
  await page.goto("/admin/api");
  await expect(titulo(page)).toBeVisible();
  const resumen = page.getByRole("list", { name: t("apiadm.sum.label") });
  await expect(resumen.getByRole("listitem").filter({ hasText: t("apiadm.sum.keys") })).toContainText("1");
  await expect(resumen.getByRole("listitem").filter({ hasText: t("apiadm.sum.revoked") })).toContainText("1");
  const tabla = page.getByRole("table", { name: t("apiadm.keys.title") });
  await expect(tabla).toContainText("ab12cd34");
  await expect(tabla).toContainText("120/min");
  await expect(tabla).toContainText(t("apiadm.spaces.other", { n: 2 }));
  await expect(page.getByRole("img", { name: /Peticiones por hora: 310 en total, 6 rechazadas/ })).toBeVisible();
  await expect(page.getByText("Losa Sur")).toBeVisible();
  await revisar(page);
});

test("/admin/api: la clave nueva se muestra una sola vez y se puede revocar con segundo factor", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = escenario();
  e.pedirCodigo = true;
  await conIntegracion(page, "admin", e);
  await page.goto("/admin/api");
  await page.getByRole("button", { name: t("apiadm.keys.new") }).click();
  const dialogo = page.getByRole("dialog", { name: t("apiadm.new.title") });
  await dialogo.getByRole("button", { name: t("apiadm.new.submit") }).click();
  await expect(dialogo.getByText(t("apiadm.new.spacesError"))).toBeVisible();
  await dialogo.getByLabel(t("apiadm.new.name")).fill("Tablero de la facultad");
  await dialogo.getByLabel(t("apiadm.new.quota")).fill("700");
  await dialogo.getByLabel("Cancha Norte").check();
  await dialogo.getByRole("button", { name: t("apiadm.new.submit") }).click();
  await expect(dialogo.getByText(t("apiadm.new.quotaError"))).toBeVisible();
  await dialogo.getByLabel(t("apiadm.new.quota")).fill("30");
  await dialogo.getByRole("button", { name: t("apiadm.new.submit") }).click();
  await page.getByRole("textbox", { name: /código/i }).fill("123456");
  await page.keyboard.press("Enter");

  const revelar = page.getByRole("dialog", { name: t("apiadm.reveal.keyTitle") });
  await expect(revelar.getByLabel(t("apiadm.reveal.keyLabel"))).toHaveValue(CLAVE);
  const listo = revelar.getByRole("button", { name: t("apiadm.reveal.done") });
  await expect(listo).toBeDisabled();
  await page.keyboard.press("Escape");
  await expect(revelar).toBeVisible();
  await revisar(page);
  await revelar.getByLabel(t("apiadm.reveal.saved")).check();
  await listo.click();
  await expect(revelar).toHaveCount(0);
  const alta = e.enviado.find((x) => x.metodo === "POST" && x.ruta === "api-clients")!;
  expect(alta.cuerpo).toEqual({
    name: "Tablero de la facultad",
    space_ids: [ESPACIO_ID],
    scopes: ["space:read"],
    quota_per_minute: 30,
  });
  expect(await page.content()).not.toContain(CLAVE);
  await expect(
    page.getByRole("button", { name: t("apiadm.select", { name: "Tablero de la facultad" }) }),
  ).toHaveAttribute("aria-pressed", "true");

  e.pedirCodigo = true;
  await page.getByRole("button", { name: t("apiadm.revoke") }).click();
  await page
    .getByRole("dialog", { name: t("apiadm.revoke.title", { name: "Tablero de la facultad" }) })
    .getByRole("button", { name: t("apiadm.revoke") })
    .click();
  await page.getByRole("textbox", { name: /código/i }).fill("123456");
  await page.keyboard.press("Enter");
  await expect(page.getByText(t("apiadm.revoke.done"))).toBeVisible();
  expect(e.enviado.filter((x) => x.ruta.endsWith("/revoke"))).toHaveLength(2);
});

test("/admin/api: webhook con destino rechazado, secreto una vez, pausa, comprobación y reenvío", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const e = await conIntegracion(page, "admin");
  await page.goto("/admin/api?tab=hooks");
  await expect(pestana(page, "apiadm.tab.hooks")).toHaveAttribute("aria-selected", "true");
  const ficha = page.getByRole("group", { name: t("apiadm.hook.detail", { host: "campus.example.edu" }) });
  await expect(ficha).toContainText(t("apiadm.event.alertOpened"));
  const entregas = page.getByRole("table", { name: t("apiadm.dl.title") });
  await expect(entregas).toContainText(t("apiadm.fail.status", { code: 500 }));
  await expect(entregas).toContainText(t("apiadm.dl.retrying"));
  await expect(entregas).toContainText(t("apiadm.dl.attempts", { n: 4 }));
  await revisar(page);

  await entregas
    .getByRole("button", { name: /^Reenviar la entrega de Alerta abierta/ })
    .nth(1)
    .click();
  await expect(page.getByText(t("apiadm.dl.resent"))).toBeVisible();
  await expect(entregas.getByText(t("apiadm.dl.copyOf"))).toBeVisible();
  expect(e.enviado.some((x) => x.ruta.endsWith(`${id("0f", 2)}/redeliver`))).toBe(true);

  await ficha.getByRole("button", { name: t("apiadm.hook.ping") }).click();
  await expect(page.getByText(t("apiadm.hook.pingDone"))).toBeVisible();
  await expect(entregas).toContainText(t("apiadm.event.ping"));

  await ficha.getByRole("switch", { name: t("apiadm.hook.enabled") }).click();
  await expect(ficha.getByRole("switch", { name: t("apiadm.hook.enabled") })).toHaveAttribute("aria-checked", "false");
  expect(e.enviado.find((x) => x.metodo === "PATCH")?.cuerpo).toMatchObject({ status: "paused" });
  await expect(ficha.getByRole("button", { name: t("apiadm.hook.ping") })).toBeDisabled();

  await page.getByRole("button", { name: t("apiadm.hooks.new") }).click();
  const form = page.getByRole("dialog", { name: t("apiadm.form.newTitle") });
  await form.getByLabel(t("apiadm.form.url")).fill("http://mesa.example.org/eventos");
  await form.getByRole("button", { name: t("apiadm.form.submitNew") }).click();
  await expect(form.getByText(t("apiadm.form.urlError"))).toBeVisible();
  await form.getByLabel(t("apiadm.form.url")).fill("https://169.254.169.254/latest");
  await form.getByRole("button", { name: t("apiadm.form.submitNew") }).click();
  await expect(form.getByText(t("apiadm.form.urlBlocked"))).toBeVisible();
  await form.getByLabel(t("apiadm.form.url")).fill("https://avisos.example.net/spazia");
  await form.getByLabel(t("apiadm.event.reportReady")).check();
  await form.getByRole("button", { name: t("apiadm.form.submitNew") }).click();
  const secreto = page.getByRole("dialog", { name: t("apiadm.reveal.secretTitle") });
  await expect(secreto.getByLabel(t("apiadm.reveal.secretLabel"))).toHaveValue(SECRETO);
  await secreto.getByLabel(t("apiadm.reveal.savedSecret")).check();
  await secreto.getByRole("button", { name: t("apiadm.reveal.done") }).click();
  expect(e.enviado.filter((x) => x.metodo === "POST" && x.ruta.endsWith("/webhooks")).at(-1)?.cuerpo).toEqual({
    url: "https://avisos.example.net/spazia",
    event_types: ["alert.opened", "alert.closed", "report.ready"],
    status: "active",
  });
  await expect(
    page.getByRole("group", { name: t("apiadm.hook.detail", { host: "avisos.example.net" }) }),
  ).toBeVisible();
  expect(await page.content()).not.toContain(SECRETO);
});

test("/admin/api: webhook detenido se reactiva y el borrado con entregas en curso se explica", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = escenario();
  e.borradoBloqueado = true;
  await conIntegracion(page, "admin", e);
  await page.goto("/admin/api?tab=hooks");
  await page.getByRole("button", { name: t("apiadm.hook.select", { host: "mesa.example.org" }) }).click();
  const ficha = page.getByRole("group", { name: t("apiadm.hook.detail", { host: "mesa.example.org" }) });
  await expect(ficha).toContainText(t("apiadm.hook.disabledHint"));
  await expect(ficha.getByRole("button", { name: t("apiadm.hook.rotate") })).toBeDisabled();
  await ficha.getByRole("button", { name: t("apiadm.hook.delete") }).click();
  await page
    .getByRole("dialog", { name: t("apiadm.hook.deleteTitle") })
    .getByRole("button", { name: t("apiadm.hook.delete") })
    .click();
  await expect(ficha.getByText(t("apiadm.hook.deleteBlocked"))).toBeVisible();
  await ficha.getByRole("button", { name: t("apiadm.hook.reactivate") }).click();
  await expect(ficha.getByRole("switch", { name: t("apiadm.hook.enabled") })).toHaveAttribute("aria-checked", "true");
  await revisar(page);
});

test("/admin/api a 390 px con teclado: pestañas, ficha y diálogo sin desplazamiento horizontal", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 });
  await conIntegracion(page, "admin");
  await page.goto("/admin/api");
  await expect(titulo(page)).toBeVisible();
  await revisar(page);
  await pestana(page, "apiadm.tab.keys").focus();
  await page.keyboard.press("ArrowRight");
  await expect(pestana(page, "apiadm.tab.hooks")).toBeFocused();
  await expect(pestana(page, "apiadm.tab.hooks")).toHaveAttribute("aria-selected", "true");
  await expect(page).toHaveURL(/tab=hooks/);
  await revisar(page);
  await page.getByRole("button", { name: t("apiadm.hooks.new") }).focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog", { name: t("apiadm.form.newTitle") })).toBeVisible();
  await revisar(page);
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toHaveCount(0);
});

test("/admin/api: vacío y fallo de lectura con reintento", async ({ page }) => {
  const e = escenario();
  e.clientes = [];
  await conIntegracion(page, "admin", e);
  await page.goto("/admin/api");
  await expect(page.getByText(t("apiadm.keys.empty"))).toBeVisible();
  await revisar(page);
  await page.route("**/api/v1/api-clients", (r) => r.fulfill({ status: 500, json: { title: "x", status: 500 } }));
  await page.reload();
  await expect(page.getByText(t("apiadm.keys.error"))).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole("button", { name: t("state.retry") })).toBeVisible();
});

test("/admin/api: un operador no la ve", async ({ page }) => {
  await conIntegracion(page, "operator");
  await page.goto("/admin/api");
  await expect(titulo(page)).toHaveCount(0);
});

for (const [ancho, alto] of [
  [390, 800],
  [1366, 768],
] as const) {
  test(`CLS de /admin/api a ${ancho} px con datos tardíos`, async ({ page }) => {
    await page.setViewportSize({ width: ancho, height: alto });
    await conIntegracion(page, "admin", escenario(), 400);
    const leer = await medirCls(page);
    await page.goto("/admin/api");
    await expect(page.getByRole("list", { name: t("apiadm.sum.label") })).toBeVisible();
    expect(await leer()).toBeLessThanOrEqual(0.1);
  });
}
