// Gráficos del asistente (FE-110 R3): los cinco tipos de `chart-spec.v1` se dibujan con su tabla alternativa y unidades,
// se recorren con el teclado y pasan axe, 390/1440 px, tema oscuro y términos vetados.
import { expect, test, type Page } from "@playwright/test";
import { registerMessages, t } from "../src/i18n";
import { assistantMessages } from "../src/i18n/es/assistant";
import type { components } from "../src/api/schema";
import { conPanel, conSesion } from "./apoyo";
import { MEDIDAS, capturar, enOscuro, escuchar, revisar } from "./superficies";

registerMessages(assistantMessages);

type Chart = components["schemas"]["ChartSpec"];
type Punto = Chart["series"][number]["points"][number];

const horas = Array.from({ length: 14 }, (_, i) => `${String(i + 7).padStart(2, "0")}h`);
const instantes = Array.from({ length: 24 }, (_, i) =>
  new Date(Date.parse("2026-11-27T05:00:00Z") + i * 3_600_000).toISOString(),
);
const serie = (name: string, xs: (string | number)[], f: (i: number) => number | null) => ({
  name,
  points: xs.map((x, i): Punto => [x, f(i)]),
});
const ocupacion = (fase: number) => (i: number) => Math.round(45 + 40 * Math.sin((i + fase) / 2.2));

const base = { version: "chart-spec.v1" as const, result_ids: ["r1"] };

const GRAFICOS: Chart[] = [
  {
    ...base,
    chart_type: "heatmap",
    x_kind: "category",
    title: "Ocupación por día y hora",
    x_label: "Hora",
    y_label: "Ocupación",
    y_unit: "%",
    series: ["Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo"].map((d, n) =>
      serie(d, horas, (i) => (n === 6 && i < 3 ? null : ocupacion(n)(i))),
    ),
  },
  {
    ...base,
    chart_type: "heatmap",
    x_kind: "category",
    title: "Ocupación por espacio y turno",
    y_label: "Ocupación",
    y_unit: "%",
    series: ["Cancha Norte", "Piscina municipal", "Losa deportiva"].map((d, n) =>
      serie(d, ["Mañana", "Tarde", "Noche"], (i) => (n === 2 && i === 2 ? null : 20 + 25 * i + n * 7)),
    ),
  },
  {
    ...base,
    chart_type: "scatter",
    x_kind: "number",
    title: "Temperatura y personas",
    x_label: "Temperatura (°C)",
    y_label: "Personas",
    series: [
      serie(
        "Fin de semana",
        Array.from({ length: 18 }, (_, i) => 18 + i * 0.7),
        (i) => 6 + ((i * 7) % 11),
      ),
      serie(
        "Entre semana",
        Array.from({ length: 18 }, (_, i) => 18.3 + i * 0.7),
        (i) => 2 + ((i * 5) % 9),
      ),
    ],
  },
  {
    ...base,
    chart_type: "bar",
    x_kind: "category",
    title: "Reservas por hora",
    x_label: "Hora",
    y_label: "Reservas",
    series: [serie("Esta semana", horas, (i) => (i * 3) % 8), serie("Semana anterior", horas, (i) => (i * 5) % 7)],
  },
  {
    ...base,
    chart_type: "area",
    x_kind: "time",
    title: "Radiación a lo largo del día",
    y_label: "Radiación",
    y_unit: "W/m²",
    series: [
      serie("Radiación", instantes, (i) => (i === 9 ? null : Math.max(0, Math.round(800 * Math.sin((i - 1) / 5))))),
    ],
  },
  {
    ...base,
    chart_type: "bar",
    x_kind: "category",
    title: "Reservas por espacio",
    y_label: "Reservas",
    series: [
      {
        name: "Reservas",
        points: [
          ["Cancha Norte", 34],
          ["Piscina municipal", 21],
          ["Losa deportiva", 12],
        ],
      },
    ],
  },
  {
    ...base,
    chart_type: "line",
    x_kind: "time",
    title: "Temperatura por hora",
    y_label: "Temperatura",
    y_unit: "°C",
    series: [serie("Sol", instantes, (i) => 20 + (i % 7)), serie("Sombra", instantes, (i) => 18 + (i % 5))],
  },
];

async function conGraficos(page: Page) {
  const estado = { actual: GRAFICOS[0]! };
  await conSesion(page, "operator");
  await conPanel(page);
  await page.route("**/api/v1/assistant/**", (ruta) => {
    const camino = new URL(ruta.request().url()).pathname.replace("/api/v1/assistant", "");
    if (camino === "/quota")
      return ruta.fulfill({
        json: {
          mode: "no_ai",
          reason: "ai_disabled",
          role: "operator",
          questions_limit: 20,
          questions_used: 0,
          questions_remaining: 20,
          resets_at: "2026-11-29T05:00:00Z",
        },
      });
    if (camino === "/guided-queries")
      return ruta.fulfill({
        json: {
          items: [
            {
              guided_query_key: "summary",
              label: "Resumen de una variable",
              description: "Promedio, mínimo y máximo entre dos fechas.",
              chartable: true,
              params: ["space_id", "from", "to", "variable"].map((name) => ({ name, required: true })),
            },
          ],
        },
      });
    if (camino === "/guided-queries/summary")
      return ruta.fulfill({
        json: {
          result: {
            result_id: "r1",
            tool: "summarize_variable",
            generated_at: new Date().toISOString(),
            data: { variable: "temp_c", mean: 24.6, min: 19.2, max: 29.8, n: 1440 },
          },
          chart: estado.actual,
        },
      });
    return ruta.fulfill({ json: { items: [], next_cursor: null } });
  });
  return estado;
}

// Un caso por gráfico y medida: cada uno pasa tres veces por axe y no comparte el tiempo límite con los demás.
for (const medida of MEDIDAS) {
  for (const [n, grafico] of GRAFICOS.entries()) {
    test(`dibuja «${grafico.title}» (${grafico.chart_type}) con su tabla a ${medida.width} px`, async ({ page }) => {
      await page.setViewportSize(medida);
      const errores = escuchar(page);
      const estado = await conGraficos(page);
      estado.actual = grafico;
      await page.goto("/assistant");
      const consultar = page.getByRole("button", { name: t("assistant.guided.run"), exact: true });
      await consultar.click();
      const figura = page.getByRole("figure").filter({ hasText: grafico.title });
      await expect(figura).toBeVisible();
      if (grafico.y_unit) await expect(figura.locator("figcaption")).toContainText(grafico.y_unit);
      // La tabla alternativa trae las mismas categorías que el gráfico.
      await expect(figura.locator("details")).toHaveCount(1);
      await expect(page.getByText("Sin valores", { exact: true })).toHaveCount(0);
      await figura.scrollIntoViewIfNeeded();
      await revisar(page, errores);
      await capturar(page, `grafico-${n}-${grafico.chart_type}-${medida.width}`, 1600);
      await enOscuro(page, errores, `grafico-oscuro-${n}-${grafico.chart_type}-${medida.width}`, 1600);

      if (grafico.chart_type === "scatter") {
        const lienzo = figura.getByRole("group", { name: t("assistant.chart.plot", { title: grafico.title }) });
        await expect(lienzo.locator('svg[data-chart="scatter"]')).toBeVisible();
        await lienzo.focus();
        await page.keyboard.press("ArrowRight");
        await expect(figura.locator('[aria-live="polite"]')).toContainText("Fin de semana");
        await page.keyboard.press("End");
        await expect(figura.locator('[aria-live="polite"]')).toContainText("Entre semana");
        await page.keyboard.press("Escape");
        await expect(figura.locator('[aria-live="polite"]')).toHaveText(t("assistant.chart.keys"));
        const leyenda = figura.getByRole("button", { name: "Entre semana" });
        await leyenda.focus();
        await page.keyboard.press("Enter");
        await expect(leyenda).toHaveAttribute("aria-pressed", "false");
        await expect(lienzo.locator('g[data-series="1"]')).toHaveCount(0);
      }
      if (grafico.chart_type === "area" || (grafico.chart_type === "bar" && grafico.series.length > 1))
        await expect(figura.locator(`svg[data-chart="${grafico.chart_type}"]`)).toBeVisible();
      if (grafico.title === "Ocupación por espacio y turno") {
        await expect(figura.locator('[data-chart="heatmap"]')).toContainText("Piscina municipal");
        await expect(figura.locator('[data-chart="heatmap"]')).toContainText(t("assistant.data.missing"));
      }
      await figura.getByText(t("chart.viewData"), { exact: true }).click();
      await expect(figura.getByRole("table", { name: grafico.title }).first()).toBeVisible();
      await revisar(page, errores);
    });
  }
}
