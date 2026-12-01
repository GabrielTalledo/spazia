// «Análisis» (LOTE-F5-05, SPEC-028, FE-77, FE-49) y su ampliación (CAMBIO-022): anomalías con su regla, pronóstico
// referencial u oculto, IUV frente al oficial, bloques de apoyo a la decisión, cursor de grupo, teclado, axe, 390 px y
// términos vetados. La API se simula en el borde.
import { expect, test, type Page, type Route } from "@playwright/test";
import "../src/features/identity/registerMessages";
import { registerMessages, t } from "../src/i18n";
import { analysisMessages } from "../src/i18n/es/analysis";
import { insightsMessages } from "../src/i18n/es/insights";
import type { components } from "../src/api/schema";
import { analisis, umbrales } from "./analysis-datos";
import { ESPACIO_ID, conPanel, conSesion } from "./apoyo";
import { MEDIDAS, capturar, enOscuro, escuchar, revisar } from "./superficies";

registerMessages(analysisMessages);
registerMessages(insightsMessages);

type Schemas = components["schemas"];

const id = (n: number) => `00000000-0000-4000-8000-0000000a${String(n).padStart(4, "0")}`;
const hace = (horas: number) => new Date(Date.now() - horas * 3_600_000).toISOString();

const REGLAS: [Schemas["Anomaly"]["rule"], string, string, string, number, number | null, string][] = [
  ["abrupt_jump", "Salto brusco", "temp_c", "°C", 34.8, 26.1, "Subió 8.7 °C en un minuto."],
  ["hour_of_week_deviation", "Inusual para esa hora", "occupancy", "", 58, 12, "Casi cinco veces lo habitual."],
  ["impossible_value", "Valor imposible", "rh", "%", 112, null, "La humedad no puede pasar de 100 %."],
];

const anomalias: Schemas["Anomaly"][] = Array.from({ length: 6 }, (_, i) => {
  const [rule, rule_label, variable, unit, observed, reference, explanation] = REGLAS[i % 3]!;
  return {
    anomaly_id: id(i),
    space_id: ESPACIO_ID,
    variable,
    unit: unit || null,
    rule,
    rule_label,
    started_at: hace(i * 9 + 3),
    ended_at: hace(i * 9 + 2.8),
    minutes: 4 + i * 3,
    observed,
    reference,
    threshold: 5,
    explanation,
  };
});

const horas = Array.from({ length: 24 }, (_, hour) => hour);
const sol = (h: number, tope: number) =>
  h < 6 || h > 18 ? null : Math.round(tope * Math.sin(((h - 5) / 14) * Math.PI) * 10) / 10;

const pronostico = (date: string, available: boolean): Schemas["Forecast"] => ({
  space_id: ESPACIO_ID,
  date,
  available,
  label: "Referencial, no confiable",
  days_with_data: available ? 54 : 9,
  weekday_samples: available ? 8 : 1,
  reason: available ? null : "insufficient_history",
  points: available
    ? horas.map((hour) => {
        const occupancy = hour < 7 || hour > 21 ? null : 8 + ((hour * 7) % 31);
        return {
          hour,
          occupancy,
          occupancy_level: occupancy === null ? null : occupancy > 25 ? "high" : occupancy > 15 ? "medium" : "low",
          uv_index: sol(hour, 11),
        };
      })
    : [],
});

const uvi = (date: string, oficial: boolean): Schemas["UviComparison"] => ({
  space_id: ESPACIO_ID,
  date,
  official_available: oficial,
  source: oficial ? { name: "SENAMHI", kind: "official", fetched_at: hace(2) } : null,
  hours: horas.map((hour) => {
    const measured = hour > 15 ? null : sol(hour, 10.2);
    const forecast = oficial ? sol(hour, 11.5) : null;
    return {
      hour,
      measured,
      forecast,
      difference: measured === null || forecast === null ? null : Math.round((measured - forecast) * 10) / 10,
    };
  }),
});

interface Opciones {
  historia?: boolean;
  oficial?: boolean;
  falla?: boolean;
}

async function conAnalisis(page: Page, op: Opciones = {}) {
  await conSesion(page, "operator");
  await conPanel(page);
  const consultas: URL[] = [];
  const responder = (cuerpo: (url: URL) => object) => (ruta: Route) => {
    const url = new URL(ruta.request().url());
    consultas.push(url);
    return ruta.fulfill({ json: cuerpo(url) });
  };
  await page.route("**/api/v1/spaces/*/anomalies**", (ruta) => {
    if (op.falla) return ruta.fulfill({ status: 503, json: { title: "x" } });
    return responder((url) => {
      const regla = url.searchParams.get("rule");
      const items = anomalias.filter((a) => !regla || a.rule === regla);
      return { items, total: items.length, next_cursor: null };
    })(ruta);
  });
  await page.route(
    "**/api/v1/spaces/*/forecast**",
    responder((url) => pronostico(url.searchParams.get("date")!, op.historia ?? true)),
  );
  await page.route(
    "**/api/v1/spaces/*/uvi-comparison**",
    responder((url) => uvi(url.searchParams.get("date")!, op.oficial ?? true)),
  );
  await page.route(
    /\/api\/v1\/spaces\/[^/]+\/analysis(\?|$)/,
    responder((url) => analisis(url.searchParams.get("from")!, url.searchParams.get("to")!)),
  );
  await page.route(/\/api\/v1\/spaces\/[^/]+\/analysis-thresholds$/, (ruta) =>
    ruta.fulfill({ json: { items: umbrales() } satisfies Schemas["AnalysisThresholds"] }),
  );
  return consultas;
}

const modulo = (page: Page, nombre: string) => page.getByRole("region", { name: nombre, exact: true });

for (const medida of MEDIDAS)
  test(`análisis a ${medida.width} px: hallazgos, regla de cada episodio y pronóstico rotulado`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    await conAnalisis(page);
    await page.goto("/ops/analysis");
    await expect(page.getByRole("heading", { level: 1, name: t("analysis.title") })).toBeVisible();
    await expect(page.getByText("Referencial, no confiable").first()).toBeVisible();
    await expect(page.getByText(anomalias[0]!.explanation).filter({ visible: true }).first()).toBeVisible();
    await expect(page.getByRole("img", { name: t("analysis.uvi.chart") }).first()).toBeVisible();
    await expect(page.getByText(t("analysis.uvi.official")).first()).toBeVisible();
    for (const bloque of ["summary", "episodes", "calendar", "exposure", "profile", "occupancy", "decide"] as const) {
      await expect(modulo(page, t(`insights.${bloque}.title`))).toBeVisible();
    }
    await revisar(page, errores);
    await capturar(page, `analisis-${medida.width}`, 6000);
    await enOscuro(page, errores, `analisis-${medida.width}-oscuro`, 6000);
  });

test("análisis: filtros, periodo y salto desde un hallazgo con el teclado", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const errores = escuchar(page);
  const consultas = await conAnalisis(page);
  await page.goto("/ops/analysis");
  await page.getByLabel(t("analysis.anomalies.rule"), { exact: true }).selectOption("abrupt_jump");
  await expect(page.getByText(t("analysis.anomalies.count", { shown: 2, total: 2 }))).toBeVisible();

  await page.getByText(t("insights.controls.28"), { exact: true }).click();
  await expect
    .poll(() =>
      consultas.some((u) => {
        const desde = u.searchParams.get("from");
        return u.pathname.endsWith("/analysis") && desde !== null && Date.now() - Date.parse(desde) > 26 * 86_400_000;
      }),
    )
    .toBe(true);

  const salto = page.getByRole("button", { name: new RegExp(`^${t("analysis.findings.go")}`) }).first();
  await salto.focus();
  await page.keyboard.press("Enter");
  await expect(page.locator("[id^=analysis-]:focus")).toHaveCount(1);
  await revisar(page, errores);
});

test("análisis: el cursor marca la misma hora en todo su grupo y se recorre con el teclado", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const errores = escuchar(page);
  await conAnalisis(page);
  await page.goto("/ops/analysis");
  const perfil = modulo(page, t("insights.profile.title"));
  const graficos = perfil.locator("[tabindex='0']").filter({ has: page.locator("svg[role=img]") });
  await graficos.first().scrollIntoViewIfNeeded();
  await graficos.first().focus();
  await page.keyboard.press("ArrowRight");
  expect(await graficos.count()).toBeGreaterThan(1);
  const detalles = perfil.locator("p[aria-live]").filter({ hasText: /00:00 a 01:00/ });
  await expect(detalles).toHaveCount(await graficos.count());
  await page.keyboard.press("Escape");
  await expect(detalles).toHaveCount(0);
  await page.keyboard.press("ArrowRight");
  await revisar(page, errores);
  await capturar(page, "analisis-cursor", 900);
});

test("análisis: los umbrales se ven con su origen y se pueden cambiar sin salir de la vista", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const errores = escuchar(page);
  await conAnalisis(page);
  await page.goto("/ops/analysis");
  await page.getByRole("button", { name: t("insights.threshold.open") }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "analisis-umbrales", 900);
});

test("análisis: sin historia el pronóstico se oculta y sin fuente oficial no se muestra un error", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const errores = escuchar(page);
  await conAnalisis(page, { historia: false, oficial: false });
  await page.goto("/ops/analysis");
  await expect(page.getByText(t("analysis.forecast.hidden"))).toBeVisible();
  await expect(page.getByText(t("analysis.forecast.hiddenHint", { days: 9, weeks: 1 }))).toBeVisible();
  await expect(page.getByRole("img", { name: t("analysis.uvi.chart") }).first()).toBeVisible();
  await expect(page.getByText(t("analysis.uvi.official"))).toHaveCount(0);
  await expect(page.getByRole("alert")).toHaveCount(0);
  await revisar(page, errores);
  await capturar(page, "analisis-sin-historia", 2000);
});

test("análisis: una falla se anuncia con reintento y nunca como «sin episodios»", async ({ page }) => {
  await conAnalisis(page, { falla: true });
  await page.goto("/ops/analysis");
  await expect(page.getByRole("alert").filter({ hasText: t("analysis.error.title") })).toBeVisible();
  await expect(page.getByRole("button", { name: t("state.retry") }).first()).toBeVisible();
  await expect(page.getByText(t("analysis.anomalies.empty"))).toHaveCount(0);
});

test("análisis: la fuente de respaldo se compara y se rotula como tal", async ({ page }) => {
  await conAnalisis(page, {});
  await page.route("**/api/v1/spaces/*/uvi-comparison**", (ruta) =>
    ruta.fulfill({
      json: {
        ...uvi(new URL(ruta.request().url()).searchParams.get("date")!, true),
        official_available: false,
        source: { name: "Open-Meteo (CC BY 4.0)", kind: "fallback", fetched_at: hace(2) },
      },
    }),
  );
  await page.goto("/ops/analysis");
  await expect(page.getByText(t("analysis.uvi.fallback")).first()).toBeVisible();
  await expect(page.getByText(/Open-Meteo/).first()).toBeVisible();
  await expect(page.getByText(t("analysis.uvi.official"))).toHaveCount(0);
});
