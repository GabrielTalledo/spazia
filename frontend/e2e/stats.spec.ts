// Estadísticas y reportes (FE-46, FE-76, FE-47, FE-111, FE-12, FE-86, FE-48; LOTE-F3-03): cada sección sin fallas graves de
// axe, sin términos vetados, con pestañas por teclado, aviso de datos insuficientes y validación de metas. La API se
// intercepta en el borde de la red; los textos esperados salen del catálogo.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { statsMessages } from "../src/features/stats/messages";
import { ESPACIO_ID, ESPACIO_SLUG, conSesion, type Rol } from "./apoyo";

registerMessages(statsMessages);
const OTRO = "00000000-0000-4000-8000-0000000000a2";

function vetados(): RegExp[] {
  const texto = readFileSync(join(process.cwd(), "..", "tools", "policy", "ui-terms.txt"), "utf8");
  return texto
    .split(/\r?\n/)
    .filter((l) => l.trim() && !l.startsWith("#"))
    .map((l) => {
      const patron = l.split("|").slice(1).join("|");
      return new RegExp(patron.replace(/\(\?-i:/g, "(?:"), patron.includes("(?-i:") ? "" : "i");
    });
}

const dias = (n: number) =>
  Array.from({ length: n }, (_, i) => new Date(Date.now() - (n - i) * 86_400_000).toISOString().slice(0, 10));
const DEFS = [
  {
    indicator_code: "IND-01",
    name: "Ocupación media",
    source: "Conteos de personas por minuto",
    operation: "Promedio diario de personas presentes",
    granularity: "day",
    chart: "line",
    decision: "Planificar turnos de mantenimiento",
    unit: "personas",
    audience: ["user", "operator", "admin"],
    provisional: false,
    available: true,
  },
  {
    indicator_code: "IND-18",
    name: "Eventos atendidos",
    source: "Registro de eventos",
    operation: "Conteo diario",
    granularity: "day",
    chart: "bar",
    decision: "Medir la carga de eventos",
    unit: null,
    audience: ["operator", "admin"],
    provisional: true,
    available: false,
  },
];
const VALORES = dias(7).map((d, i) => ({
  indicator_code: "IND-01",
  day: d,
  value: i === 3 ? null : 10 + i,
  completeness: 0.9,
}));
const PATRON = (kind: string) => ({
  space_id: ESPACIO_ID,
  variable: "temperature",
  kind,
  granularity: "hour",
  days_with_data: 5,
  min_days: 14,
  sufficient: false,
  cells:
    kind === "day_hour"
      ? [1, 2, 3, 4, 5, 6, 7].flatMap((w) =>
          Array.from({ length: 12 }, (_, h) => ({
            weekday: w,
            hour: h + 8,
            p10: 18,
            p50: 20 + w + h / 2,
            p90: 26,
            n: 4,
          })),
        )
      : Array.from({ length: 24 }, (_, h) => ({ hour: h, p10: 15 + h / 3, p50: 18 + h / 3, p90: 22 + h / 3, n: 5 })),
});

async function conEstadisticas(page: Page, rol: Rol) {
  await conSesion(page, rol);
  await page.route("**/api/v1/stream", (r) =>
    r.fulfill({ status: 200, contentType: "text/event-stream", body: "retry: 3600000\n\n" }),
  );
  await page.route("**/api/v1/indicator-definitions", (r) => r.fulfill({ json: DEFS }));
  await page.route("**/api/v1/indicator-comparison**", (r) =>
    r.fulfill({
      json: {
        indicator_code: "IND-01",
        from: "",
        to: "",
        spaces: [
          { space_id: ESPACIO_ID, space_name: "Cancha Norte", value: 12.5, days: [] },
          { space_id: OTRO, space_name: "Parque Sur", value: null, days: [] },
        ],
      },
    }),
  );
  await page.route("**/api/v1/spaces**", (r) => {
    const url = new URL(r.request().url());
    const c = url.pathname.replace("/api/v1/spaces", "");
    const res = { space_id: ESPACIO_ID, name: "Cancha Norte", slug: ESPACIO_SLUG, kind: "court", status: "active" };
    const otro = { space_id: OTRO, name: "Parque Sur", slug: "parque-sur", kind: "park", status: "active" };
    if (c === "") return r.fulfill({ json: { items: [res, otro], next_cursor: null } });
    if (c.endsWith("/variables")) return r.fulfill({ json: [{ code: "temperature", unit: "°C", enabled: true }] });
    if (c.endsWith("/indicators")) return r.fulfill({ json: VALORES });
    if (c.endsWith("/patterns")) return r.fulfill({ json: PATRON(url.searchParams.get("kind") ?? "hourly_profile") });
    if (c.endsWith("/data-quality"))
      return r.fulfill({
        json: [
          {
            node_id: "n1",
            node_name: "Nodo de la tribuna",
            window: "24h",
            from: "",
            to: "",
            completeness: 0.91,
            age_p50_s: 40,
            age_p95_s: 300,
            gap_count: 1,
            gaps: [{ from: "2026-11-26T10:00:00Z", to: "2026-11-26T10:45:00Z" }],
            hop_latency_p95_ms: { edge: 120, ingest: 340, store: null },
          },
        ],
      });
    if (c.endsWith("/reservation-stats"))
      return r.fulfill({
        json: {
          space_id: ESPACIO_ID,
          from: "",
          to: "",
          total: 14,
          by_state: { confirmed: 9, cancelled: 3, no_show: 2 },
          indicators: [{ indicator_code: "IND-01", day: dias(1)[0], value: 0.4, completeness: 1 }],
          by_weekday: [1, 2, 3, 4, 5, 6, 7].map((w) => ({ weekday: w, count: w })),
        },
      });
    if (c.endsWith("/reservation-usage/weekly"))
      return r.fulfill({
        json: [
          {
            week_start: dias(7)[0],
            reserved_hours: 20,
            used_hours: 15.5,
            no_show_count: 2,
            occupancy_during_reservation_p50: 8,
          },
        ],
      });
    if (c.endsWith("/reservation-usage"))
      return r.fulfill({
        json: {
          items: [
            {
              reservation_id: "r1",
              starts_at: "2026-11-25T15:00:00Z",
              ends_at: "2026-11-25T16:00:00Z",
              state: "completed",
              declared_people: 10,
              measured_people_p50: 8,
              measured_people_max: 12,
              coverage: 0.95,
            },
          ],
          next_cursor: null,
        },
      });
    if (c.endsWith("/indicator-goals"))
      return r.fulfill({
        json: [
          {
            indicator_code: "IND-01",
            direction: "higher_is_better",
            warn_value: 10,
            alert_value: 5,
            value: 16,
            light: "green",
            updated_at: "2026-11-26T00:00:00Z",
          },
        ],
      });
    return r.fulfill({ status: 404, json: { title: "x" } });
  });
}

async function sinFallas(page: Page) {
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(
    axe.violations
      .filter((v) => ["serious", "critical"].includes(v.impact ?? ""))
      .map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(" ")).join(", ")}`),
  ).toEqual([]);
  const texto = await page.locator("main").innerText();
  for (const re of vetados()) expect(texto, String(re)).not.toMatch(re);
}

test("el operador recorre las seis secciones sin fallas de accesibilidad ni términos vetados", async ({ page }) => {
  await conEstadisticas(page, "operator");
  await page.goto(`/ops/stats?space=${ESPACIO_SLUG}`);
  await expect(page.getByRole("heading", { level: 1, name: t("stats.heading") })).toBeVisible();
  await expect(page.getByText("Ocupación media")).toBeVisible();
  await page.getByRole("button", { name: "Ocupación media" }).click();
  await expect(page.getByText("Planificar turnos de mantenimiento")).toBeVisible();
  await expect(page.getByText(t("stats.ind.unavailable")).first()).toBeVisible();
  await sinFallas(page);

  const pestanas = ["patterns", "quality", "reservations", "goals", "export"] as const;
  let previa: string = "indicators";
  for (const p of pestanas) {
    await page.getByRole("tab", { name: t(`stats.tab.${previa}` as "stats.tab.indicators") }).focus();
    await page.keyboard.press("ArrowRight");
    previa = p;
    await expect(page.getByRole("tab", { name: t(`stats.tab.${p}`) })).toHaveAttribute("aria-selected", "true");
    await expect(page.getByRole("tab", { name: t(`stats.tab.${p}`) })).toBeFocused();
    if (p === "patterns") {
      await expect(page.getByText(t("stats.pat.insufficient", { have: 5, need: 14 }))).toBeVisible();
      await page.getByRole("button", { name: t("stats.pat.kind.dayHour") }).click();
      await expect(page.getByRole("group", { name: /Mapa de calor/ })).toBeVisible();
    }
    if (p === "quality") await expect(page.getByText("Nodo de la tribuna")).toBeVisible();
    if (p === "reservations") {
      // El rótulo se repite de forma legítima (encabezado, leyenda, filas): se comprueba cada uso por rol.
      await expect(page.getByRole("columnheader", { name: t("stats.res.colNoShow") })).toBeVisible();
      await expect(
        page.getByRole("list", { name: t("stats.res.byState") }).getByText(t("stats.res.state.noShow")),
      ).toBeVisible();
    }
    await sinFallas(page);
  }
});

test("las metas validan el orden de los umbrales antes de guardar", async ({ page }) => {
  await conEstadisticas(page, "admin");
  await page.goto(`/ops/stats?space=${ESPACIO_SLUG}&tab=goals`);
  await page.getByRole("button", { name: new RegExp(`^${t("stats.goal.edit")}`) }).click();
  await page.getByLabel(t("stats.goal.warn")).fill("3");
  await expect(page.getByText(t("stats.goal.higherOrder"))).toBeVisible();
  await expect(page.getByRole("button", { name: t("stats.goal.save") })).toBeDisabled();
});

test("el usuario solo ve indicadores de su audiencia y patrones por hora", async ({ page }) => {
  await conEstadisticas(page, "user");
  await page.goto(`/ops/stats?space=${ESPACIO_SLUG}&tab=quality`);
  await expect(page.getByRole("tab")).toHaveCount(2);
  await expect(page.getByText("Ocupación media")).toBeVisible();
  await expect(page.getByText("Eventos atendidos")).toHaveCount(0);
  await sinFallas(page);
});
