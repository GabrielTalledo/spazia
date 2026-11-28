// Baja pública de correos (LOTE-F4-04, FE-202): sin sesión, confirmación expresa, enlace ya usado, vencido o incompleto.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { registerMessages, t } from "../src/i18n";
import { unsubscribeMessages } from "../src/i18n/es/unsubscribe";

registerMessages(unsubscribeMessages);

async function revisar(page: Page) {
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
}

test("abrir el enlace no da de baja; confirmar con teclado sí", async ({ page }) => {
  const envios: (string | null)[] = [];
  await page.route("**/api/v1/email-unsubscribe**", (ruta) => {
    if (ruta.request().method() !== "POST") return ruta.fulfill({ json: { kind: "report", already_applied: false } });
    envios.push(ruta.request().postData());
    return ruta.fulfill({ status: 204 });
  });
  await page.goto("/email/unsubscribe?token=abc");
  const boton = page.getByRole("button", { name: t("unsub.action") });
  await expect(boton).toBeVisible();
  expect(envios).toEqual([]);
  await revisar(page);
  await boton.press("Enter");
  await expect(page.getByRole("heading", { name: t("unsub.title.done") })).toBeVisible();
  expect(envios).toEqual(["List-Unsubscribe=One-Click"]);
  await revisar(page);
});

test("enlace ya usado, vencido o incompleto", async ({ page }) => {
  await page.route("**/api/v1/email-unsubscribe**", (ruta) =>
    ruta.request().url().includes("token=usado")
      ? ruta.fulfill({ json: { kind: "notice", already_applied: true } })
      : ruta.fulfill({ status: 401, json: { code: "token_expired" } }),
  );
  await page.goto("/email/unsubscribe?token=usado");
  await expect(page.getByRole("heading", { name: t("unsub.title.already") })).toBeVisible();
  await expect(page.getByRole("button")).toHaveCount(0);
  await page.goto("/email/unsubscribe?token=viejo");
  await expect(page.getByRole("heading", { name: t("unsub.title.expired") })).toBeVisible();
  await revisar(page);
  await page.goto("/email/unsubscribe");
  await expect(page.getByRole("heading", { name: t("unsub.title.invalid") })).toBeVisible();
});
