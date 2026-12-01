// Comparación de modelos (FE-71): campañas, intervalo, tolerancia sin muestras, teclado, axe y 390 px. La API se simula
// en el borde.
import { expect, test, type Page } from "@playwright/test";
import "../src/features/identity/registerMessages";
import { registerMessages, t } from "../src/i18n";
import { analysisMessages } from "../src/i18n/es/analysis";
import { modelsMessages } from "../src/i18n/es/models";
import type { components } from "../src/api/schema";
import { ESPACIO_ID, conPanel, conSesion } from "./apoyo";
import { MEDIDAS, capturar, escuchar, revisar } from "./superficies";

registerMessages(analysisMessages);
registerMessages(modelsMessages);

type Schemas = components["schemas"];

const id = (n: number) => `00000000-0000-4000-8000-0000000a${String(n).padStart(4, "0")}`;
const hace = (horas: number) => new Date(Date.now() - horas * 3_600_000).toISOString();
const modulo = (page: Page, nombre: string) => page.getByRole("region", { name: nombre, exact: true });

const campana = (n: number, name: string): Partial<Schemas["ValidationCampaign"]> => ({
  campaign_id: id(100 + n),
  space_id: ESPACIO_ID,
  name,
  state: "completed",
  sessions_with_manual: 6 + n,
});

// La comparación acompaña a las versiones registradas: basta una para que la vista la muestre.
const VERSION: Partial<Schemas["ModelVersion"]> = {
  model_version_id: id(200),
  name: "conteo-personas",
  version: "1.2.0",
  sha256: "a".repeat(64),
  size_bytes: 6_400_000,
  input_size: 640,
  min_agent_version: "1.4.0",
  format: "ncnn",
  status: "approved",
  artifact_status: "verified",
  signature_status: "valid",
  active_nodes: 2,
  created_at: hace(72),
};

const fila = (model_version: string, accuracy: number): Schemas["ModelComparison"]["rows"][number] => ({
  model_version,
  campaigns: 2,
  sessions: 13,
  n: 390,
  hits: Math.round(390 * accuracy),
  accuracy,
  ci_low: accuracy - 0.04,
  ci_high: accuracy + 0.03,
  mae: 0.84,
  coverage: 0.93,
});

for (const medida of MEDIDAS)
  test(`comparación de modelos a ${medida.width} px: campañas, intervalo y sin muestras`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    await conSesion(page, "admin");
    await conPanel(page);
    await page.route("**/api/v1/model-**", (ruta) =>
      ruta.fulfill({
        json: ruta.request().url().includes("deployments") ? { items: [], next_cursor: null } : [VERSION],
      }),
    );
    await page.route("**/api/v1/nodes**", (ruta) => ruta.fulfill({ json: { items: [], next_cursor: null } }));
    await page.route("**/api/v1/spaces/*/validation-campaigns**", (ruta) =>
      ruta.fulfill({ json: { items: [campana(1, "Fin de semana"), campana(2, "Tarde de lunes")] } }),
    );
    await page.route("**/api/v1/validation/model-comparison**", (ruta) => {
      const url = new URL(ruta.request().url());
      if (url.searchParams.get("tolerance") === "0")
        return ruta.fulfill({ status: 422, json: { title: "x", status: 422 } });
      return ruta.fulfill({
        json: {
          comparable: url.searchParams.getAll("campaign_id").length < 2,
          tolerance: 1,
          confidence: 0.95,
          rows: [fila("conteo-personas@1.2.0", 0.91), fila("conteo-personas@1.1.0", 0.83)],
        } satisfies Schemas["ModelComparison"],
      });
    });
    await page.goto("/admin/models");
    const comparacion = modulo(page, t("analysis.compare.title"));
    await expect(comparacion.getByRole("rowheader", { name: "conteo-personas 1.2.0" })).toBeVisible();
    await expect(comparacion.getByText(t("analysis.compare.notComparable"))).toBeVisible();
    await comparacion.scrollIntoViewIfNeeded();
    await revisar(page, errores);
    await capturar(page, `comparacion-${medida.width}`, 1400);

    await comparacion.getByRole("checkbox").first().focus();
    await page.keyboard.press("Space");
    await expect(comparacion.getByText(t("analysis.compare.notComparable"))).toHaveCount(0);
    await comparacion.getByLabel(t("analysis.compare.tolerance")).selectOption("0");
    await expect(comparacion.getByText(t("analysis.compare.noSamples"))).toBeVisible();
    errores.length = 0; // El 422 esperado queda anotado por el navegador.
    await revisar(page, errores);
  });
