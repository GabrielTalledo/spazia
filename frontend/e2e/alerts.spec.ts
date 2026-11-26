// Alertas y consejos (LOTE-F2-05): sección del panel para operador y persona usuaria, vista /ops/alerts con filtros, detalle,
// acciones confirmadas con X-CSRF-Token, 409, severidad alta sin silencio, evento `alert` del flujo, axe, teclado y 390 px.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { alertsMessages } from "../src/features/alerts/messages";
import { recommendationsMessages } from "../src/features/recommendations/messages";
import {
  ESPACIO_ID,
  ESPACIO_SLUG,
  alertasDeEjemplo,
  conPanel,
  conSesion,
  type AlertaSimulada,
  type OpcionesPanel,
  type Rol,
} from "./apoyo";

registerMessages(alertsMessages);
registerMessages(recommendationsMessages);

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

async function revisar(page: Page, errores: string[]) {
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  const medidas = await page.evaluate(() => ({
    horizontal: document.documentElement.scrollWidth - window.innerWidth,
    texto: [
      document.body.innerText,
      ...[...document.querySelectorAll("[aria-label]")].map((e) => e.getAttribute("aria-label") ?? ""),
    ].join("\n"),
  }));
  expect(medidas.horizontal).toBeLessThanOrEqual(0);
  expect(
    vetados()
      .filter((re) => re.test(medidas.texto))
      .map(String),
  ).toEqual([]);
  expect(errores).toEqual([]);
}

function escuchar(page: Page) {
  const errores: string[] = [];
  page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
  page.on("pageerror", (e) => errores.push(e.message));
  return errores;
}

async function abrir(page: Page, rol: Rol, ruta: string, op: OpcionesPanel = {}) {
  await conSesion(page, rol);
  await conPanel(page, op);
  await page.goto(ruta);
}

const ALTA = "00000000-0000-4000-8000-0000000000e1";
const MEDIA = "00000000-0000-4000-8000-0000000000e2";
const vista = (extra = "") => `/ops/alerts?space=${ESPACIO_SLUG}${extra}`;

for (const ancho of [
  { width: 1366, height: 768 },
  { width: 390, height: 800 },
]) {
  test(`panel del operador con alertas y consejos a ${ancho.width} px`, async ({ page }) => {
    const errores = escuchar(page);
    await page.setViewportSize(ancho);
    await abrir(page, "operator", `/panel?space=${ESPACIO_SLUG}`, { alertas: alertasDeEjemplo() });
    const modulo = page.getByRole("region", { name: t("alerts.panel.title") });
    const aviso = modulo.getByRole("link", { name: new RegExp(t("alerts.panel.mostSevere")) });
    await expect(aviso).toContainText("Temperatura por encima de 30 °C");
    await expect(modulo.getByRole("list", { name: t("alerts.list.label") }).getByRole("listitem")).toHaveCount(2);
    const consejos = page.getByRole("region", { name: t("recs.title") });
    await expect(consejos).toContainText(t("recs.index.level.veryHigh"));
    await expect(consejos).toContainText(t("recs.index.byUv"));
    await expect(consejos.getByRole("listitem")).toHaveCount(2);
    await revisar(page, errores);
  });
}

test("la persona usuaria ve consejos sin la sección de alertas", async ({ page }) => {
  const errores = escuchar(page);
  await page.setViewportSize({ width: 1366, height: 768 });
  await abrir(page, "user", `/panel?space=${ESPACIO_SLUG}`, { indice: null, consejos: [] });
  const consejos = page.getByRole("region", { name: t("recs.title") });
  await expect(consejos).toContainText(t("recs.index.noneHint"));
  await expect(consejos).toContainText(t("recs.empty.title"));
  await expect(page.getByRole("region", { name: t("alerts.panel.title") })).toHaveCount(0);
  await revisar(page, errores);
});

test("panel sin alertas activas muestra su estado vacío", async ({ page }) => {
  const errores = escuchar(page);
  await page.setViewportSize({ width: 1366, height: 768 });
  await abrir(page, "admin", `/panel?space=${ESPACIO_SLUG}`);
  await expect(page.getByRole("region", { name: t("alerts.panel.title") })).toContainText(t("alerts.panel.none"));
  expect(errores).toEqual([]);
});

for (const modo of ["light", "dark"] as const) {
  test(`vista de alertas: resumen, filtros y detalle en modo ${modo}`, async ({ page }) => {
    const errores = escuchar(page);
    await page.emulateMedia({ colorScheme: modo });
    await page.setViewportSize({ width: 1366, height: 768 });
    await abrir(page, "operator", vista(), { alertas: alertasDeEjemplo() });
    await expect(page.getByRole("heading", { level: 1, name: t("alerts.title") })).toBeVisible();
    const lista = page.getByRole("list", { name: t("alerts.list.label") });
    await expect(lista.getByRole("listitem")).toHaveCount(3);
    await expect(page.getByRole("list", { name: t("alerts.summary.label") })).toContainText(t("alerts.summary.high"));

    await page.getByRole("button", { name: t("alerts.severity.high"), exact: true }).click();
    await expect(lista.getByRole("listitem")).toHaveCount(1);
    await expect(page).toHaveURL(/sev=high/);
    await page.getByLabel(t("alerts.filter.state")).selectOption("closed");
    await expect(page.getByRole("heading", { name: t("alerts.emptyFiltered.title") })).toBeVisible();
    await page.getByRole("button", { name: t("alerts.filter.clear") }).click();
    await expect(lista.getByRole("listitem")).toHaveCount(3);

    await lista.getByRole("button").first().click();
    const detalle = page.getByRole("article");
    await expect(detalle).toContainText(t("alerts.detail.lifecycle"));
    await expect(detalle).toContainText(t("alerts.action.silenceHighNever"));
    await expect(detalle.getByRole("button", { name: t("alerts.action.silence") })).toHaveCount(0);
    await revisar(page, errores);
  });
}

test("reconocer pide confirmación y envía el token de la sesión", async ({ page }) => {
  const errores = escuchar(page);
  await page.setViewportSize({ width: 1366, height: 768 });
  let token = "";
  await abrir(page, "operator", vista(`&alert=${MEDIA}`), {
    alertas: alertasDeEjemplo(),
    alAccion: (_a, _al, cabeceras) => {
      token = cabeceras["x-csrf-token"] ?? "";
      return null;
    },
  });
  const detalle = page.getByRole("article");
  await detalle.getByRole("button", { name: t("alerts.action.ack") }).click();
  const dialogo = page.getByRole("alertdialog");
  await expect(dialogo).toContainText(t("alerts.confirm.ack.title"));
  await expect(dialogo.getByRole("button", { name: t("alerts.action.keep") })).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(dialogo).toHaveCount(0);
  await detalle.getByRole("button", { name: t("alerts.action.ack") }).click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: t("alerts.action.ack") })
    .click();
  await expect(page.getByRole("article").getByRole("status")).toContainText(t("alerts.done.ack"));
  await expect(detalle).toContainText(t("alerts.state.acknowledged"));
  expect(token.length).toBeGreaterThan(8);
  await revisar(page, errores);
});

test("silenciar envía la duración y el motivo", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  let cuerpo: unknown = null;
  await conSesion(page, "operator");
  await conPanel(page, { alertas: alertasDeEjemplo() });
  page.on("request", (r) => {
    if (r.url().endsWith("/silence")) cuerpo = r.postDataJSON();
  });
  await page.goto(vista(`&alert=${MEDIA}`));
  await page.getByLabel(t("alerts.action.silenceFor")).selectOption("30");
  await page.getByLabel(t("alerts.action.silenceReason")).fill("Mantenimiento del sensor");
  await page
    .getByRole("article")
    .getByRole("button", { name: t("alerts.action.silence") })
    .click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: t("alerts.action.silence") })
    .click();
  await expect(page.getByRole("article").getByRole("status")).toContainText(t("alerts.done.silence"));
  expect(cuerpo).toEqual({ minutes: 30, reason: "Mantenimiento del sensor" });
});

test("un 409 se explica en español y deja ver el estado actual", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await abrir(page, "operator", vista(`&alert=${MEDIA}`), {
    alertas: alertasDeEjemplo(),
    alAccion: () => ({ status: 409, json: { title: "Conflicto", status: 409, code: "alert_not_open" } }),
  });
  await page
    .getByRole("article")
    .getByRole("button", { name: t("alerts.action.ack") })
    .click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: t("alerts.action.ack") })
    .click();
  await expect(page.getByRole("alert")).toContainText(t("alerts.problem.notOpen"));
});

test("el evento del flujo agrega una alerta nueva sin sondeo", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await conSesion(page, "operator");
  await conPanel(page, { alertas: alertasDeEjemplo() });
  const nueva: AlertaSimulada = {
    alert_id: "00000000-0000-4000-8000-0000000000e9",
    space_id: ESPACIO_ID,
    alert_rule_id: "00000000-0000-4000-8000-0000000000f2",
    state: "open",
    severity: "medium",
    opened_at: new Date().toISOString(),
    trigger_value: 10,
    variable: "uv_index",
  };
  // El evento llega cuando la lista ya está en pantalla, como ocurre con el flujo real.
  const listaCargada = page.waitForResponse((r) => r.url().includes("/alerts?") && r.url().includes("state=active"));
  await page.route("**/api/v1/stream", async (ruta) => {
    await listaCargada;
    await new Promise((r) => setTimeout(r, 300));
    await ruta.fulfill({
      status: 200,
      contentType: "text/event-stream",
      body: `retry: 3600000\n\nevent: alert\ndata: ${JSON.stringify(nueva)}\n\n`,
    });
  });
  await page.goto(vista());
  await expect(page.getByRole("list", { name: t("alerts.list.label") }).getByRole("listitem")).toHaveCount(4);
});

test("teclado y 390 px: la ficha ocupa la vista y vuelve a la lista", async ({ page }) => {
  const errores = escuchar(page);
  await abrir(page, "admin", vista(), { alertas: alertasDeEjemplo() });
  const primera = page
    .getByRole("list", { name: t("alerts.list.label") })
    .getByRole("button")
    .first();
  await primera.focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("article")).toBeVisible();
  await expect(page).toHaveURL(new RegExp(`alert=${ALTA}`));
  await revisar(page, errores);
  await page.getByRole("button", { name: t("alerts.title") }).click();
  await expect(page.getByRole("list", { name: t("alerts.list.label") })).toBeVisible();
});
