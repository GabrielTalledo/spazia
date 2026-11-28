// Hallazgos de la revisión (LOTE-F4-04): edición de avisos publicados, cifras del parte diario y composición del inicio y
// de Comunicaciones a 1366, 1440 y 1920 px.
import { expect, test, type Page } from "@playwright/test";
import type { components } from "../src/api/schema";
import { registerMessages, t } from "../src/i18n";
import { commsMessages } from "../src/i18n/es/comms";
import { homeMessages } from "../src/i18n/es/home";
import { ESPACIO_ID, conPanel, conSesion } from "./apoyo";

registerMessages(commsMessages);
registerMessages(homeMessages);

type Aviso = components["schemas"]["Notice"];
type Parte = components["schemas"]["DailyOpsReport"];

const en = (horas: number) => new Date(Date.now() + horas * 3_600_000).toISOString();
const AVISO: Aviso = {
  notice_id: "00000000-0000-4000-8000-0000000000b1",
  kind: "maintenance",
  title: "Riego programado en la zona sur",
  body: "El sábado por la mañana habrá riego.",
  status: "published",
  expires_at: en(24),
  published_at: en(-1),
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

async function comunicaciones(page: Page, cambios: Record<string, unknown>[] = []) {
  await conSesion(page, "operator");
  await conPanel(page);
  await page.route("**/api/v1/spaces/*/notices**", (ruta) => {
    if (ruta.request().method() === "PATCH") {
      cambios.push(ruta.request().postDataJSON() as Record<string, unknown>);
      return ruta.fulfill({ json: AVISO });
    }
    return ruta.fulfill({ json: [AVISO] });
  });
  await page.route("**/api/v1/spaces/*/message-templates**", (ruta) => ruta.fulfill({ json: { items: [] } }));
}

test("un aviso publicado se edita y se archiva sin reenviar audiencia, correo ni plantilla", async ({ page }) => {
  const cambios: Record<string, unknown>[] = [];
  await comunicaciones(page, cambios);
  await page.goto("/ops/comms");
  const abrir = () => page.getByRole("button", { name: AVISO.title, exact: true }).click();
  await abrir();
  await page.getByLabel(t("comms.form.title")).fill("Riego reprogramado");
  await page.getByRole("button", { name: t("comms.form.save"), exact: true }).click();
  await expect(page.getByText(t("comms.done.saved"))).toBeVisible();
  await abrir();
  await page.getByRole("button", { name: t("comms.form.archive") }).click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: t("comms.form.archive") })
    .click();
  await expect.poll(() => cambios.length).toBe(2);
  for (const cuerpo of cambios)
    expect(Object.keys(cuerpo).sort()).toEqual(["body", "expires_at", "kind", "status", "title"]);
  expect(cambios.map((c) => c.status)).toEqual(["published", "archived"]);
});

const PARTE: Parte = {
  report_date: "2026-11-27",
  status: "partial",
  narrative_status: "ai_disabled",
  generated_at: "2026-11-27T11:00:00Z",
  space_id: ESPACIO_ID,
  space_name: "Cancha Norte",
  sections: [
    {
      section: "yesterday",
      label: "Lo ocurrido ayer",
      facts: [
        { label: "Ocupación media", value: 12.5, unit: "personas", text: null },
        { label: "Hora pico", value: null, unit: null, text: "14:00" },
        { label: "Reservas", value: 0, unit: null, text: null },
        { label: "Datos recibidos", value: null, unit: "%", text: null },
      ],
    },
    {
      section: "today",
      label: "Lo previsto para hoy",
      facts: [{ label: "Nodos instalados", value: 3, unit: null, text: null }],
    },
  ],
  narrative: null,
};

test("parte diario: cada fila muestra su rótulo con el texto, el valor con su unidad o «Sin dato»", async ({
  page,
}) => {
  await comunicaciones(page);
  await page.route("**/api/v1/spaces/*/daily-ops-reports**", (ruta) => {
    const lista = new URL(ruta.request().url()).pathname.endsWith("/daily-ops-reports");
    return ruta.fulfill({ json: lista ? { items: [PARTE] } : PARTE });
  });
  await page.goto("/ops/comms?tab=daily");
  const fila = (rotulo: string) => page.getByRole("listitem").filter({ hasText: rotulo });
  await expect(fila("Ocupación media")).toHaveText(/^Ocupación media\s*12[.,]5\s*personas$/);
  await expect(fila("Hora pico")).toHaveText(/^Hora pico\s*14:00$/);
  await expect(fila("Reservas")).toHaveText(/^Reservas\s*0$/);
  await expect(fila("Datos recibidos")).toHaveText(new RegExp(`^Datos recibidos\\s*${t("comms.delivery.noData")}$`));
  await expect(fila("Nodos instalados")).toHaveText(/^Nodos instalados\s*3$/);
});

const PANTALLAS = [
  { width: 1366, height: 768 },
  { width: 1440, height: 900 },
  { width: 1920, height: 1080 },
];

/** Distancia entre el borde inferior del contenido principal y el del módulo pedido. */
async function huecoInferior(page: Page, modulo: string) {
  const principal = (await page.locator("main").boundingBox())!;
  const caja = (await page.getByRole("region", { name: modulo, exact: true }).boundingBox())!;
  return principal.y + principal.height - (caja.y + caja.height);
}

for (const pantalla of PANTALLAS) {
  test(`composición a ${pantalla.width} px: el inicio y Comunicaciones llenan la pantalla`, async ({ page }) => {
    await page.setViewportSize(pantalla);
    await comunicaciones(page);
    await page.route("**/api/v1/me/notices**", (ruta) => ruta.fulfill({ json: { items: [] } }));
    await page.route("**/api/v1/me/favorite-spaces", (ruta) =>
      ruta.fulfill({ json: { items: [{ space_id: ESPACIO_ID, name: "Cancha Norte", position: 1 }] } }),
    );
    await page.route("**/api/v1/space-conditions**", (ruta) =>
      ruta.fulfill({
        json: {
          items: [
            {
              space_id: ESPACIO_ID,
              variables: [{ code: "temp_c", value: 24.1, ts: en(-0.05) }],
              occupancy: { count: 7, level: "low", ts: en(-0.05) },
              version: 1,
            },
          ],
        },
      }),
    );
    await page.route("**/api/v1/me/reservations**", (ruta) => ruta.fulfill({ json: { items: [], next_cursor: null } }));

    await page.goto("/");
    await expect(page.getByText(t("home.favorites.trend"))).toBeVisible();
    await expect.poll(() => huecoInferior(page, t("home.favorites"))).toBeLessThanOrEqual(24);
    const avisos = (await page.getByRole("region", { name: t("home.notices") }).boundingBox())!;
    const reservas = (await page.getByRole("region", { name: t("home.bookings") }).boundingBox())!;
    expect(Math.abs(avisos.height - reservas.height)).toBeLessThanOrEqual(1);

    await page.goto("/ops/comms");
    await expect(page.getByText(AVISO.title).first()).toBeVisible();
    for (const modulo of [t("comms.notices.history"), t("comms.overview.latest")])
      await expect.poll(() => huecoInferior(page, modulo)).toBeLessThanOrEqual(24);
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
  });
}
