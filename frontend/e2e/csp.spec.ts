// La vista previa sirve la CSP del archivo único (SPEC-003 §2.6, R35) y la web corre bajo ella sin violaciones.
import { expect, test, type Page } from "@playwright/test";
import { readPolicy, serialize } from "../csp/policy.mjs";
import { t } from "../src/i18n";

async function conSesion(page: Page) {
  await page.route("**/api/v1/me", (ruta) =>
    ruta.fulfill({
      json: {
        user_id: "00000000-0000-4000-8000-000000000001",
        display_name: "Ana Quispe",
        role: "admin",
        totp_enabled: false,
      },
    }),
  );
}

test("la respuesta lleva exactamente la cabecera del archivo de la política", async ({ page }) => {
  await conSesion(page);
  const respuesta = await page.goto("/panel");
  expect(respuesta?.headers()["content-security-policy"]).toBe(serialize(readPolicy()));
});

test("el guion previo al pintado corre y no hay violaciones de la política", async ({ page }) => {
  await page.addInitScript(() => {
    const w = window as unknown as { violaciones: string[] };
    w.violaciones = [];
    document.addEventListener("securitypolicyviolation", (e) =>
      w.violaciones.push(`${e.effectiveDirective}: ${e.blockedURI || "en línea"}`),
    );
  });
  await conSesion(page);
  for (const ruta of ["/panel", "/map", "/admin/users"]) {
    await page.goto(ruta);
    await expect(page.locator("html")).toHaveAttribute("data-mode", /^(light|dark)$/);
    await expect(page.locator("main, [role=main]").first()).toBeVisible();
    const violaciones = await page.evaluate(() => (window as unknown as { violaciones: string[] }).violaciones);
    expect(violaciones, ruta).toEqual([]);
  }
  await page.goto("/panel");
  await expect(page.getByRole("heading", { name: t("route.panel") })).toBeVisible();
});
