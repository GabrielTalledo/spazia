// Cierre de costos (FE-93) y resumen de un reporte con cifras verificadas (FE-115, DLT-019): recorrido, axe, teclado,
// 390/1440 px, tema oscuro y términos vetados. La API se simula en el borde con cuerpos conformes al contrato.
import { expect, test, type Page } from "@playwright/test";
import { registerMessages, t } from "../src/i18n";
import { costsMessages } from "../src/features/ops/costsMessages";
import { opsMessages } from "../src/features/ops/messages";
import { reportsMessages } from "../src/features/reports/messages";
import type { components } from "../src/api/schema";
import { conPanel, conSesion } from "./apoyo";
import { MEDIDAS, capturar, enOscuro, escuchar, revisar } from "./superficies";

registerMessages(opsMessages);
registerMessages(costsMessages);
registerMessages(reportsMessages);

type Schemas = components["schemas"];

const hoy = new Date();
const ayer = new Date(Date.now() - 86_400_000).toISOString();
const MES = `${hoy.getFullYear()}-${String(hoy.getMonth() + 1).padStart(2, "0")}`;

const servicio = (name: string, amount_usd: number | null, projected_usd: number | null) => ({
  service: name,
  amount_usd,
  projected_usd,
  basis: "measured" as const,
  as_of: ayer,
});

const COSTOS: Schemas["CostSummary"] = {
  month: MES,
  items: [
    servicio("Amazon Relational Database Service", 18.75, 20.1),
    servicio("Amazon Bedrock", 4.2, 4.6),
    servicio("AWS Lambda", 1.35, 1.5),
    servicio("Amazon Simple Storage Service", null, null),
  ],
  total_usd: 24.3,
  budget_usd: 100,
  projected_total_usd: 86.4,
  ai_usd: 4.2,
  ai_reserved_usd: 0.15,
  as_of: ayer,
  days_elapsed: 28,
  days_in_month: 30,
};

const SALUD: Schemas["PlatformHealth"] = {
  generated_at: new Date().toISOString(),
  slos: [
    {
      code: "RNF-01",
      name: "Retraso de los datos",
      target: "p95 <= 5 s",
      value: 3.2,
      unit: "s",
      window: "1 h",
      met: true,
    },
  ],
  metrics: {
    api_p95_ms: 180,
    error_rate_5xx: 0.002,
    ingest_lag_p95_s: 3.2,
    nodes_online: 2,
    nodes_total: 3,
    outbox_pending: 4,
  },
  alarms: [{ name: "tesis-spazia-prod-iot-inbound", state: "ok", since: null }],
  probe: { last_ok_at: new Date(Date.now() - 180_000).toISOString(), status: "ok" },
};

for (const medida of MEDIDAS) {
  test(`/admin/costs: proyección, costo de la IA y fecha del dato a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    await conSesion(page, "admin");
    await conPanel(page);
    let lecturas = 0;
    await page.route("**/api/v1/costs**", (ruta) => {
      lecturas++;
      return ruta.fulfill({ json: COSTOS });
    });
    await page.route("**/api/v1/platform-health", (ruta) => ruta.fulfill({ json: SALUD }));
    await page.goto("/admin/costs");
    const cifras = page.getByRole("list", { name: t("costs.tiles.label") });
    await expect(cifras.getByRole("listitem")).toHaveCount(4);
    await expect(cifras.getByRole("listitem").filter({ hasText: t("costs.tile.projection") })).toContainText(
      /86[.,]40/,
    );
    await expect(cifras.getByRole("listitem").filter({ hasText: t("costs.tile.ai") })).toContainText(/4[.,]20/);
    await expect(page.getByRole("list", { name: t("costs.services.list") })).toContainText(
      t("costs.service.assistant"),
    );
    const actualizar = page.getByRole("button", { name: t("costs.refresh") });
    await actualizar.focus();
    await page.keyboard.press("Enter");
    await expect.poll(() => lecturas).toBeGreaterThan(1);
    await expect(actualizar).toBeEnabled();
    await revisar(page, errores);
    const alto = medida.width < 800 ? 2200 : 1100;
    await capturar(page, `costos-${medida.width}`, alto);
    await enOscuro(page, errores, `costos-oscuro-${medida.width}`, alto);
  });
}

const REPORTE: Schemas["Report"] = {
  report_id: "00000000-0000-4000-8000-00000000e001",
  kind: "weekly",
  period_start: "2026-11-16",
  period_end: "2026-11-22",
  format: "pdf",
  status: "ready",
  created_at: ayer,
  finished_at: ayer,
  summary_status: "none",
};

function parrafo(text: string, cifras: [string, boolean, string][]) {
  return {
    text,
    figures: cifras.map(([texto, verified, fact_label]) => {
      const start = text.indexOf(texto);
      return { text: texto, start, end: start + texto.length, verified, fact_label };
    }),
  };
}

function resumen(status: "draft" | "blocked" | "published"): Schemas["ReportSummary"] {
  const correcto = status !== "blocked";
  return {
    summary_id: "00000000-0000-4000-8000-00000000e002",
    report_id: REPORTE.report_id,
    content_hash: "a".repeat(64),
    status,
    paragraphs: [
      parrafo("La temperatura promedio de la semana fue de 24.6 °C, con un máximo de 29.8 °C el sábado.", [
        ["24.6 °C", true, "Temperatura promedio"],
        ["29.8 °C", true, "Temperatura máxima"],
      ]),
      parrafo(
        correcto
          ? "Hubo 34 reservas confirmadas y la franja más usada fue la de las 18:00."
          : "Hubo 43 reservas confirmadas y la franja más usada fue la de las 18:00.",
        [[correcto ? "34" : "43", correcto, "Reservas confirmadas"]],
      ),
    ],
    unverified_count: correcto ? 0 : 1,
    model: "modelo",
    prompt_version: "v1",
    generated_at: new Date().toISOString(),
    published_at: status === "published" ? new Date().toISOString() : null,
    cached: false,
    stale: false,
  };
}

async function conReportes(page: Page) {
  const reg = { generados: [] as unknown[], publicados: 0 };
  let actual: Schemas["ReportSummary"] | null = null;
  await conSesion(page, "operator");
  await conPanel(page);
  await page.route("**/api/v1/spaces/*/reports**", (ruta) => {
    const camino = new URL(ruta.request().url()).pathname;
    const metodo = ruta.request().method();
    if (camino.endsWith("/summary/publish")) {
      reg.publicados++;
      actual = resumen("published");
      return ruta.fulfill({ json: actual });
    }
    if (camino.endsWith("/insights")) {
      const punto = { text: "La ocupación quedó por debajo de la meta.", basis: ["Ocupación"] };
      return ruta.fulfill({ json: { findings: [punto], conclusions: [], recommendations: [], omitted_count: 0 } });
    }
    if (camino.endsWith("/summary")) {
      if (metodo === "POST") {
        reg.generados.push(ruta.request().postDataJSON());
        actual = resumen(reg.generados.length === 1 ? "blocked" : "draft");
        return ruta.fulfill({ json: actual });
      }
      return actual ? ruta.fulfill({ json: actual }) : ruta.fulfill({ status: 404, json: { title: "x", status: 404 } });
    }
    const summary_status = actual?.status ?? "none";
    return ruta.fulfill({ json: { items: [{ ...REPORTE, summary_status }], next_cursor: null } });
  });
  return reg;
}

for (const medida of MEDIDAS) {
  test(`resumen del reporte: bloqueo, nueva versión y publicación a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    const reg = await conReportes(page);
    await page.goto("/ops/reports");
    const abrir = page.getByRole("button", { name: /Abrir el resumen/ });
    await abrir.focus();
    await page.keyboard.press("Enter");
    const generar = page.getByRole("button", { name: t("reports.summary.generate") });
    await expect(page.getByText(t("reports.summary.insights.rules"))).toBeVisible();
    await generar.focus();
    await page.keyboard.press("Enter");

    await expect(page.getByText(t("reports.summary.blockedNote", { n: 1 }))).toBeVisible();
    await expect(page.getByRole("button", { name: t("reports.summary.publish") })).toBeDisabled();
    await expect(page.getByText(t("reports.summary.figure.bad"))).toHaveCount(1);
    await revisar(page, errores);
    const alto = medida.width < 800 ? 1900 : 1100;
    await capturar(page, `resumen-bloqueado-${medida.width}`, alto);
    await enOscuro(page, errores, `resumen-oscuro-${medida.width}`, alto);

    await page.getByRole("button", { name: t("reports.summary.regenerate") }).focus();
    await page.keyboard.press("Enter");
    await expect(page.getByText(t("reports.summary.verifiedOk"))).toBeVisible();
    expect(reg.generados[1]).toEqual({ force: true });
    const publicar = page.getByRole("button", { name: t("reports.summary.publish") });
    await publicar.focus();
    await page.keyboard.press("Enter");
    await expect(page.getByText(t("reports.summary.published.done"))).toBeVisible();
    await expect(publicar).toHaveCount(0);
    expect(reg.publicados).toBe(1);
    await revisar(page, errores);
    await capturar(page, `resumen-publicado-${medida.width}`, alto);
  });
}
