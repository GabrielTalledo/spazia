// Tablero de bienvenida (LOTE-F4-04, FE-99): avisos vigentes, favoritos con «Sin dato», reservas y orden con teclado.
import AxeBuilder from "@axe-core/playwright";
import { expect, test } from "@playwright/test";
import { registerMessages, t } from "../src/i18n";
import { homeMessages } from "../src/i18n/es/home";
import { ESPACIO_ID, conPanel, conSesion } from "./apoyo";

registerMessages(homeMessages);

const OTRO = "00000000-0000-4000-8000-0000000000a2";
const en = (horas: number) => new Date(Date.now() + horas * 3_600_000).toISOString();

const aviso = (id: number, title: string, expires_at: string) => ({
  notice_id: `00000000-0000-4000-8000-00000000000${id}`,
  space_id: ESPACIO_ID,
  space_name: "Cancha Norte",
  kind: "info",
  title,
  body: "Detalle del aviso.",
  published_at: en(-48),
  expires_at,
});

test("inicio: lo vigente se muestra, lo vencido no, y los favoritos se reordenan", async ({ page }) => {
  const errores: string[] = [];
  page.on("pageerror", (e) => errores.push(e.message));
  let guardado: unknown;
  const favoritos = [
    { space_id: ESPACIO_ID, name: "Cancha Norte", position: 1 },
    { space_id: OTRO, name: "Losa Sur", position: 2 },
  ];
  await conSesion(page, "user");
  await conPanel(page);
  await page.route("**/api/v1/me/notices**", (ruta) =>
    ruta.fulfill({ json: { items: [aviso(1, "Riego del sábado", en(24)), aviso(2, "Aviso ya vencido", en(-1))] } }),
  );
  await page.route("**/api/v1/me/favorite-spaces", (ruta) => {
    if (ruta.request().method() === "PUT") guardado = ruta.request().postDataJSON();
    return ruta.fulfill({ json: { items: favoritos } });
  });
  const condicion = {
    space_id: ESPACIO_ID,
    variables: [{ code: "temperature", value: null, ts: en(-0.05) }],
    occupancy: { count: 7, level: "low", ts: en(-0.05) },
    version: 1,
  };
  await page.route("**/api/v1/space-conditions**", (ruta) => ruta.fulfill({ json: { items: [condicion] } }));
  await page.route("**/api/v1/me/reservations**", (ruta) => ruta.fulfill({ json: { items: [], next_cursor: null } }));

  await page.goto("/");
  await expect(page.getByRole("heading", { level: 1, name: t("home.greeting", { name: "Ana Quispe" }) })).toBeVisible();
  await expect(page.getByText("Riego del sábado")).toBeVisible();
  await expect(page.getByText("Aviso ya vencido")).toHaveCount(0);
  await expect(page.getByText(t("home.occupancy.count", { n: 7 }))).toBeVisible();
  await expect(page.getByText(t("home.favorites.noDataHint"))).toBeVisible();
  await expect(page.getByText(t("home.bookings.empty"))).toBeVisible();
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);

  await page.getByRole("button", { name: t("home.favorites.edit") }).press("Enter");
  await page.getByRole("button", { name: t("home.edit.up", { name: "Losa Sur" }) }).press("Enter");
  await page.getByRole("button", { name: t("home.edit.save") }).click();
  await expect.poll(() => guardado).toEqual({ space_ids: [OTRO, ESPACIO_ID] });
  await expect(page.getByText(t("home.edit.saved"))).toBeVisible();
  expect(errores).toEqual([]);
});
