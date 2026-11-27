// Editor de reglas de alerta (LOTE-F3-05, FE-43, FE-100): pestaña «Reglas» de /ops/alerts, alta desde plantilla con aviso en
// el lugar y X-CSRF-Token, edición con rechazo del núcleo por campo en texto humano, validación en línea, teclado, axe y 390 px.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { alertsMessages } from "../src/features/alerts/messages";
import { ESPACIO_SLUG, conPanel, conSesion } from "./apoyo";

registerMessages(alertsMessages);

const vista = `/ops/alerts?space=${ESPACIO_SLUG}&tab=rules`;

function reglasIniciales() {
  return [
    {
      alert_rule_id: "00000000-0000-4000-8000-0000000000c1",
      source: "variable",
      variable: "temp_c",
      operator: "above",
      threshold_low: null,
      threshold_high: 30,
      hold_seconds: 300,
      hysteresis: 1,
      severity: "high",
      escalation_minutes: 30,
      enabled: true,
      local_alarm: "display",
    },
    {
      alert_rule_id: "00000000-0000-4000-8000-0000000000c2",
      source: "node_silence",
      variable: null,
      operator: "above",
      threshold_low: null,
      threshold_high: null,
      hold_seconds: 0,
      hysteresis: 0,
      severity: "low",
      escalation_minutes: 60,
      enabled: false,
      local_alarm: "none",
    },
  ];
}

type Envio = { method: string; body: Record<string, unknown>; csrf: string | undefined };

/** Simula las reglas del espacio; `rechazo` responde a la edición con un problema por campo. */
async function conReglas(page: Page, envios: Envio[], rechazo = false) {
  const reglas: Record<string, unknown>[] = reglasIniciales();
  await page.route("**/api/v1/spaces/*/alert-rules**", async (ruta) => {
    const pedido = ruta.request();
    if (pedido.method() === "GET") return ruta.fulfill({ json: reglas });
    const body = pedido.postDataJSON() as Record<string, unknown>;
    envios.push({ method: pedido.method(), body, csrf: pedido.headers()["x-csrf-token"] });
    if (pedido.method() === "PATCH" && rechazo) {
      return ruta.fulfill({
        status: 400,
        contentType: "application/problem+json",
        body: JSON.stringify({
          status: 400,
          code: "validation_failed",
          errors: [{ field: "threshold_high", message: "Indica el umbral superior." }],
        }),
      });
    }
    const creada = { ...body, alert_rule_id: "00000000-0000-4000-8000-0000000000c9" };
    reglas.push(creada);
    return ruta.fulfill({ status: 201, json: creada });
  });
}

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
  // Ningún identificador ni código del contrato llega a la pantalla.
  expect(medidas.texto).not.toMatch(/node_silence|display_sound|threshold_|[0-9a-f]{8}-[0-9a-f]{4}-/);
  expect(errores).toEqual([]);
}

function escuchar(page: Page) {
  const errores: string[] = [];
  page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
  page.on("pageerror", (e) => errores.push(e.message));
  return errores;
}

async function abrir(page: Page, envios: Envio[], rechazo = false, ancho = { width: 1366, height: 768 }) {
  await page.setViewportSize(ancho);
  await conSesion(page, "operator");
  await conPanel(page);
  await conReglas(page, envios, rechazo);
  await page.goto(vista);
}

for (const modo of ["light", "dark"] as const) {
  test(`crear una regla desde plantilla con aviso en el lugar en modo ${modo}`, async ({ page }) => {
    const errores = escuchar(page);
    const envios: Envio[] = [];
    await page.emulateMedia({ colorScheme: modo });
    await abrir(page, envios);
    await expect(page.getByRole("tab", { name: t("alerts.tabs.rules") })).toHaveAttribute("aria-selected", "true");
    const lista = page.getByRole("list", { name: t("alerts.rules.list.label") });
    await expect(lista.getByRole("listitem")).toHaveCount(2);
    await expect(lista).toContainText("Temperatura por encima de 30 °C");
    await expect(lista).toContainText(t("alerts.rules.disabled"));

    await page.getByRole("button", { name: t("alerts.rules.new") }).click();
    const editor = page.getByRole("article");
    await expect(editor.getByRole("heading", { name: t("alerts.rules.form.newTitle") })).toBeFocused();
    await editor.getByText(t("alerts.rules.template.uvHigh"), { exact: true }).click();
    const aviso = editor.getByRole("group", { name: t("alerts.rules.form.localAlarm") });
    await expect(aviso).toContainText(t("alerts.rules.form.localAlarmHint"));
    await expect(aviso.getByRole("radio", { name: t("alerts.localAlarm.display") })).toBeChecked();
    await aviso.getByText(t("alerts.localAlarm.displaySound"), { exact: true }).click();
    await expect(editor).toContainText("Índice UV esté por encima de 8");
    await revisar(page, errores);

    await editor.getByRole("button", { name: t("alerts.rules.form.save") }).click();
    await expect(page.getByRole("status").filter({ hasText: t("alerts.rules.done.created") })).toBeVisible();
    await expect(lista.getByRole("listitem")).toHaveCount(3);
    expect(envios).toHaveLength(1);
    expect(envios[0].method).toBe("POST");
    expect(envios[0].csrf).toBeTruthy();
    expect(envios[0].body).toMatchObject({
      source: "variable",
      variable: "uv_index",
      operator: "above",
      threshold_high: 8,
      threshold_low: null,
      hold_seconds: 600,
      severity: "high",
      local_alarm: "display_sound",
      enabled: true,
    });
    expect(envios[0].body).not.toHaveProperty("alert_rule_id");
  });
}

test("el rechazo del núcleo se muestra en el campo con texto humano", async ({ page }) => {
  const errores = escuchar(page);
  const envios: Envio[] = [];
  await abrir(page, envios, true);
  await page
    .getByRole("button", { name: t("alerts.rules.editRule", { cause: "Temperatura por encima de 30 °C" }) })
    .click();
  const editor = page.getByRole("article");
  await expect(editor.getByRole("radio", { name: t("alerts.localAlarm.display") })).toBeChecked();
  await editor.getByRole("switch", { name: t("alerts.rules.form.enabled") }).click();
  await editor.getByRole("button", { name: t("alerts.rules.form.save") }).click();
  await expect(editor.getByRole("alert")).toContainText(t("alerts.rules.problem.invalid"));
  const limite = editor.getByLabel(t("alerts.rules.form.limit"));
  await expect(limite).toHaveAttribute("aria-invalid", "true");
  await expect(limite).toBeFocused();
  await expect(editor).toContainText(t("alerts.rules.err.serverHigh"));
  await expect(editor).not.toContainText("umbral superior");
  expect(envios[0]).toMatchObject({ method: "PATCH", body: { enabled: false, local_alarm: "display" } });
  // El navegador registra el 400 simulado como recurso fallido; es la respuesta esperada, no un error de la interfaz.
  await revisar(
    page,
    errores.filter((e) => !/status of 400/.test(e)),
  );
});

test("la validación en línea evita enviar y el teclado recorre pestañas y editor a 390 px", async ({ page }) => {
  const errores = escuchar(page);
  const envios: Envio[] = [];
  await abrir(page, envios, false, { width: 390, height: 800 });
  await page.getByRole("button", { name: t("alerts.rules.new") }).click();
  await expect(page.getByRole("list", { name: t("alerts.rules.list.label") })).toHaveCount(0);
  const editor = page.getByRole("article");
  await editor.getByRole("button", { name: t("alerts.rules.form.save") }).click();
  await expect(editor.getByLabel(t("alerts.rules.form.limit"))).toBeFocused();
  await expect(editor).toContainText(t("alerts.rules.err.limitRequired"));
  expect(envios).toHaveLength(0);
  await page.keyboard.type("31,5");
  await expect(editor).not.toContainText(t("alerts.rules.err.limitRequired"));
  await revisar(page, errores);
  await editor.getByRole("button", { name: t("alerts.rules.form.cancel") }).click();

  const pestana = page.getByRole("tab", { name: t("alerts.tabs.rules") });
  await pestana.focus();
  await page.keyboard.press("ArrowLeft");
  await expect(page.getByRole("tab", { name: t("alerts.tabs.alerts") })).toBeFocused();
  await expect(page).not.toHaveURL(/tab=rules/);
  await expect(page.getByRole("heading", { level: 1, name: t("alerts.title") })).toBeVisible();
});
