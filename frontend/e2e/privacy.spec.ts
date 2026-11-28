// «Privacidad» y corrección del nombre (FE-94, SPEC-018 R5 a R7): plazos en lenguaje de persona para cualquier rol, rectificación con
// validación y error en español, axe a tres anchos, sin desplazamiento horizontal y 0 errores de consola.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { registerMessages, t } from "../src/i18n";
import { accountMenuMessages } from "../src/features/identity/accountMenuMessages";
import { privacyMessages } from "../src/features/identity/privacy/messages";
import { ESPACIO_ID, conSesion } from "./apoyo";

registerMessages(privacyMessages);
registerMessages(accountMenuMessages);

const ANCHOS = [
  { width: 1366, height: 768 },
  { width: 1920, height: 1080 },
  { width: 390, height: 800 },
] as const;

const PLAZOS = {
  items: [
    {
      data_type: "account",
      description: "Correo, nombre, color de avatar y rol",
      retention_days: null,
      mechanism: "account_deletion",
    },
    {
      data_type: "reservation",
      description: "Reservas y asistencia estimada",
      retention_days: 365,
      mechanism: "scheduled_purge",
    },
    { data_type: "audit_log", description: "Registro de auditoría", retention_days: 365, mechanism: "partition_drop" },
  ],
};

async function base(page: Page, errores: string[]) {
  page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
  page.on("pageerror", (e) => errores.push(e.message));
  await conSesion(page, "user");
  await page.route("**/api/v1/stream", (r) =>
    r.fulfill({ status: 200, contentType: "text/event-stream", body: "retry: 3600000\n\n" }),
  );
  await page.route("**/api/v1/spaces**", (r) =>
    r.fulfill({
      json: {
        items: [{ space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" }],
        next_cursor: null,
      },
    }),
  );
  await page.route("**/api/v1/privacy/retention", (r) => r.fulfill({ json: PLAZOS }));
}

test("la vista de privacidad muestra los plazos en lenguaje de persona a tres anchos", async ({ page }) => {
  const errores: string[] = [];
  await base(page, errores);
  for (const a of ANCHOS) {
    await page.setViewportSize(a);
    await page.goto("/privacy");
    await expect(page.getByRole("heading", { level: 1, name: t("route.privacy") })).toBeVisible();
    const lista = page.getByRole("list", { name: t("privacy.retention.list") });
    await expect(lista.getByRole("listitem")).toHaveCount(3);
    await expect(lista).toContainText("365 días");
    await expect(lista).toContainText(t("privacy.retention.whileActive"));
    await expect(page.getByRole("button", { name: t("privacy.export.prepare") })).toBeVisible();
    const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
    expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual(
      [],
    );
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
  }
  expect(errores).toEqual([]);
});

test("el menú de la cuenta lleva a Privacidad y el nombre se corrige con validación y error en español", async ({
  page,
}) => {
  const errores: string[] = [];
  await base(page, errores);
  let respuesta = 200;
  await page.route("**/api/v1/me", (r) => {
    if (r.request().method() !== "PATCH") return r.fallback();
    if (respuesta !== 200) return r.fulfill({ status: respuesta, json: { status: respuesta } });
    const { display_name } = r.request().postDataJSON() as { display_name: string };
    return r.fulfill({
      json: { user_id: "00000000-0000-4000-8000-000000000001", display_name, role: "user" },
    });
  });
  await page.setViewportSize(ANCHOS[0]);
  await page.goto("/profile");
  await expect(page.getByRole("heading", { level: 1, name: t("route.profile") })).toBeVisible();
  await page.getByRole("button", { name: t("account.menu") }).click();
  await page.getByRole("menuitem", { name: t("account.privacy") }).click();
  await expect(page).toHaveURL(/\/privacy$/);
  await expect(page.getByRole("heading", { level: 1, name: t("route.privacy") })).toBeVisible();

  await page.goto("/profile");
  const campo = page.getByLabel(t("privacy.name.label"));
  const guardar = page.getByRole("button", { name: t("privacy.name.save") });
  await expect(guardar).toBeDisabled();
  await campo.fill("   ");
  await guardar.click();
  await expect(page.getByText(t("privacy.name.empty"))).toBeVisible();
  await campo.fill("x".repeat(81));
  await guardar.click();
  await expect(page.getByText(t("privacy.name.tooLong"))).toBeVisible();
  respuesta = 500;
  await campo.fill("Ana María Quispe");
  await guardar.click();
  await expect(page.getByText(t("privacy.name.error"))).toBeVisible();
  respuesta = 200;
  await guardar.click();
  await expect(page.getByText(t("privacy.name.saved"))).toBeVisible();
  await expect(page.getByRole("heading", { level: 2, name: "Ana María Quispe" })).toBeVisible();
  // El 500 simulado del guardado deja su línea de red en la consola; cualquier otro error sigue fallando.
  expect(errores.filter((e) => !/status of 500/.test(e))).toEqual([]);
});
