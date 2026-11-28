// Comunicaciones (LOTE-F4-04): avisos con alcance y métricas, borrador nuevo y correo por tipo; axe, teclado,
// 390 px y términos vetados.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { commsMessages } from "../src/i18n/es/comms";
import { notificationsMessages } from "../src/features/notifications/messages";
import { conPanel, conSesion } from "./apoyo";

registerMessages(commsMessages);
registerMessages(notificationsMessages);

const vetados = readFileSync(join(process.cwd(), "..", "tools", "policy", "ui-terms.txt"), "utf8")
  .split(/\r?\n/)
  .filter((l) => l.trim() && !l.startsWith("#"))
  .map((l) => l.split("|").slice(1).join("|"))
  .map((p) => new RegExp(p.replace(/\(\?-i:/g, "(?:"), p.includes("(?-i:") ? "" : "i"));

async function revisar(page: Page, errores: string[]) {
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  const medidas = await page.evaluate(() => ({
    horizontal: document.documentElement.scrollWidth - window.innerWidth,
    texto: document.body.innerText,
  }));
  expect(medidas.horizontal).toBeLessThanOrEqual(0);
  expect(vetados.filter((re) => re.test(medidas.texto)).map(String)).toEqual([]);
  expect(errores).toEqual([]);
}

function escuchar(page: Page) {
  const errores: string[] = [];
  page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
  page.on("pageerror", (e) => errores.push(e.message));
  return errores;
}

const AVISO = {
  notice_id: "00000000-0000-4000-8000-0000000000b1",
  kind: "maintenance",
  title: "Riego programado en la zona sur",
  body: "El sábado por la mañana habrá riego.",
  status: "published",
  expires_at: new Date(Date.now() + 86_400_000).toISOString(),
  published_at: new Date(Date.now() - 3_600_000).toISOString(),
  audience: { kind: "space_users" },
  send_email: true,
  delivery: {
    recipients: 40,
    platform_delivered: 40,
    platform_read: 12,
    email_sent: 30,
    email_failed: 1,
    email_bounced: null,
    email_pending: 0,
    email_skipped: 9,
  },
};

async function preparar(page: Page, creados: Record<string, unknown>[]) {
  await conSesion(page, "operator");
  await conPanel(page);
  await page.route("**/api/v1/spaces/*/notice*", (ruta) => {
    const req = ruta.request();
    if (req.url().includes("audience-preview"))
      return ruta.fulfill({ json: { recipients: 40, email_recipients: 30, over_budget: false } });
    if (req.method() === "POST") {
      const cuerpo = req.postDataJSON() as Record<string, unknown>;
      creados.push({ ...cuerpo, notice_id: "00000000-0000-4000-8000-0000000000b2" });
      return ruta.fulfill({ status: 201, json: creados.at(-1) });
    }
    return ruta.fulfill({ json: [AVISO, ...creados] });
  });
  await page.route("**/api/v1/spaces/*/message-templates**", (ruta) => ruta.fulfill({ json: { items: [] } }));
}

test("avisos: historial, borrador nuevo y secciones con teclado", async ({ page }) => {
  const errores = escuchar(page);
  const creados: Record<string, unknown>[] = [];
  await preparar(page, creados);
  await page.goto("/ops/comms");
  await expect(page.getByRole("heading", { level: 1, name: t("comms.title") })).toBeVisible();
  await expect(page.getByText(AVISO.title).first()).toBeVisible();
  await revisar(page, errores);

  await page.getByRole("button", { name: t("comms.notices.new") }).click();
  await page.getByLabel(t("comms.form.title")).fill("Cierre por mantenimiento");
  await page.getByLabel(t("comms.form.body")).fill("La cancha norte cierra el lunes.");
  await page.getByRole("button", { name: t("comms.form.saveDraft") }).click();
  await expect.poll(() => creados.length).toBe(1);
  expect(creados[0]).toMatchObject({ status: "draft", title: "Cierre por mantenimiento" });
  await revisar(page, errores);

  await page.getByRole("tab", { name: t("comms.tab.notices") }).focus();
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("tab", { name: t("comms.tab.templates") })).toHaveAttribute("aria-selected", "true");
});

test("correo por tipo: la alerta crítica queda fija y el resto se guarda", async ({ page }) => {
  const errores: string[] = [];
  page.on("pageerror", (e) => errores.push(e.message));
  const cambios: unknown[] = [];
  await conSesion(page, "user");
  await conPanel(page);
  await page.route("**/api/v1/me/notification-settings", (ruta) => {
    if (ruta.request().method() === "PUT") cambios.push(ruta.request().postDataJSON());
    return ruta.fulfill({ json: { preferred_channel: "platform", consents: [] } });
  });
  await page.goto("/profile");
  const interruptor = (kind: string) => page.getByRole("switch", { name: t("notif.email.label", { kind }) });
  await expect(interruptor(t("notif.email.alertCritical"))).toBeDisabled();
  await expect(interruptor(t("notif.email.dailyOps"))).toHaveCount(0);
  await interruptor(t("notif.email.report")).focus();
  await page.keyboard.press("Space");
  await expect.poll(() => cambios).toEqual([{ email_kinds: [{ kind: "report", enabled: false }] }]);
  expect(errores).toEqual([]);
});
