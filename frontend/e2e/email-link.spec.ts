// Enlace del correo de avisos (RF-13, FE-108): «/notificaciones» abre la bandeja de avisos; sin sesión pasa por el ingreso
// y conserva a dónde volver.
import { expect, test } from "@playwright/test";
import { conPanel, conSesion } from "./apoyo";

test("con sesión, el enlace del correo abre la bandeja de avisos", async ({ page }) => {
  await conSesion(page, "operator");
  await conPanel(page);
  await page.goto("/notificaciones");
  await expect(page).toHaveURL(/\/notices$/);
  await expect(page.getByRole("heading", { level: 1, name: "Avisos" })).toBeVisible();
});

test("sin sesión, el enlace del correo pasa por el ingreso y recuerda el destino", async ({ page }) => {
  await page.goto("/notificaciones");
  await expect(page).toHaveURL(/\/login\?return_to=%2Fnotificaciones$/);
});
