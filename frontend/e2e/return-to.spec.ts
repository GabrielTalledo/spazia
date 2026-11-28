// Sin sesión, los enlaces de los correos conservan a dónde volver, con su consulta (FE-107, FE-108).
import { expect, test } from "@playwright/test";
import { t } from "../src/i18n";
import { conPanel } from "./apoyo";

for (const destino of ["/bookings", "/ops/comms?tab=daily", "/admin/ai"]) {
  test(`tras ingresar se vuelve a ${destino}`, async ({ page }) => {
    let ingresado = false;
    await conPanel(page);
    await page.route("**/api/v1/me", (ruta) =>
      ingresado
        ? ruta.fulfill({
            json: {
              user_id: "00000000-0000-4000-8000-000000000001",
              display_name: "Ana Quispe",
              role: "admin",
              totp_enabled: true,
            },
          })
        : ruta.fulfill({ status: 401, json: { title: "x" } }),
    );
    // El núcleo vuelve de Google al camino pedido: el contrato de `return_to` no admite consulta.
    let pedido = "";
    await page.route("**/auth/login**", (ruta) => {
      ingresado = true;
      pedido = new URL(ruta.request().url()).searchParams.get("return_to") ?? "/";
      return ruta.fulfill({ contentType: "text/html", body: `<script>location.replace("${pedido}")</script>` });
    });
    await page.goto(destino);
    await expect(page).toHaveURL((u) => u.pathname === "/login" && u.searchParams.get("return_to") === destino);
    await page.getByRole("link", { name: t("login.withGoogle") }).click();
    await expect(page).toHaveURL((u) => u.pathname + u.search === destino);
    expect(pedido).toBe(destino.split("?")[0]);
  });
}

test("un destino externo se descarta en el ingreso", async ({ page }) => {
  await page.route("**/api/v1/me", (ruta) => ruta.fulfill({ status: 401, json: { title: "x" } }));
  await page.goto("/login?return_to=https%3A%2F%2Fevil.example%2Fx");
  await expect(page.getByRole("link", { name: t("login.withGoogle") })).toHaveAttribute("href", "/auth/login");
});
