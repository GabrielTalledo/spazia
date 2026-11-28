// Panel de IA del administrador (LOTE-F4-03, FE-116, R9): recorrido, motivos de bloqueo en palabras, cuotas con segundo
// factor, interruptores, axe, teclado, 390/1440 px, tema oscuro y términos vetados. Datos conformes al contrato.
import { expect, test, type Page } from "@playwright/test";
import "../src/features/identity/registerMessages";
import { registerMessages, t } from "../src/i18n";
import { aiAdminMessages } from "../src/features/ai-admin/messages";
import type { components } from "../src/api/schema";
import { conPanel, conSesion, type Rol } from "./apoyo";
import { MEDIDAS, capturar, enOscuro, escuchar, revisar } from "./superficies";

registerMessages(aiAdminMessages);

type Schemas = components["schemas"];

const dia = (n: number) => new Date(Date.now() - n * 86_400_000).toISOString();

const cubeta = (n: number): Schemas["AiUsageBucket"] => ({
  questions: 12 * n,
  calls: 30 * n,
  input_tokens: 18_400 * n,
  output_tokens: 3_150 * n,
  cache_read_tokens: 6_000 * n,
  cache_hit_ratio: 0.31,
  response_cache_hits: 4 * n,
  cost_usd: 0.42 * n,
  reserved_usd: 0.01,
  p95_latency_ms: 4200,
  blocks_by_layer: { prefilter: 2, intent: 1, authorization: 1, output: 3 },
  refusals: 1,
  omitted_figures: 2,
});

const bloqueo = (
  n: number,
  layer: Schemas["AiBlockPage"]["items"][number]["layer"],
  reason_code: string,
): Schemas["AiBlockPage"]["items"][number] => ({
  ts: dia(n / 10),
  feature: "assistant",
  layer,
  reason_code,
  role: "user",
  space_name: "Cancha Norte",
});

const llamada = (n: number, p: Partial<Schemas["AiCallPage"]["items"][number]> = {}) => ({
  question_id: `00000000-0000-4000-8000-00000000a00${n}`,
  created_at: dia(n / 10),
  feature: "assistant" as const,
  role: "operator" as const,
  space_name: "Cancha Norte",
  status: "answered" as const,
  steps: 2,
  tool_calls: 2,
  tools: [],
  model: null,
  prompt_version: "v3",
  input_tokens: 1800,
  output_tokens: 260,
  cache_read_tokens: 900,
  cost_usd: 0.0042,
  latency_ms: 3100,
  block_layer: null,
  omitted_figures: 0,
  ...p,
});

async function conPanelIa(page: Page, rol: Rol = "admin") {
  const reg = { usos: [] as string[], ajustes: [] as unknown[], interruptores: [] as unknown[], codigo: false };
  await conSesion(page, rol);
  await conPanel(page);
  await page.route("**/api/v1/assistant/usage?**", (ruta) => {
    const q = new URL(ruta.request().url()).searchParams;
    reg.usos.push(q.toString());
    const por = (q.get("group_by") ?? "day") as Schemas["AiUsageSummary"]["group_by"];
    const claves =
      por === "space"
        ? [
            ["a", "Cancha Norte"],
            ["b", "Piscina municipal"],
          ]
        : [0, 1, 2, 3, 4].map((n) => [dia(n).slice(0, 10), dia(n).slice(0, 10)]);
    const cuerpo: Schemas["AiUsageSummary"] = {
      from: q.get("from")!,
      to: q.get("to")!,
      group_by: por,
      provider_status: "available",
      totals: cubeta(5),
      groups: claves.map(([key, label], i) => ({ ...cubeta((i % 3) + 1), key: key!, label: label! })),
    };
    return ruta.fulfill({ json: cuerpo });
  });
  await page.route("**/api/v1/assistant/calls?**", (ruta) => {
    const cuerpo: Schemas["AiCallPage"] = {
      next_cursor: null,
      items: [
        llamada(1),
        llamada(2, { feature: "report_summary", role: null, status: "failed", cost_usd: null, latency_ms: null }),
        llamada(3, { feature: "daily_ops", role: null, space_name: "Piscina municipal" }),
      ],
    };
    return ruta.fulfill({ json: cuerpo });
  });
  await page.route("**/api/v1/assistant/blocks?**", (ruta) => {
    const cuerpo: Schemas["AiBlockPage"] = {
      next_cursor: null,
      items: [
        bloqueo(1, "prefilter", "injection_pattern"),
        bloqueo(2, "intent", "unsafe"),
        bloqueo(3, "intent", "out_of_scope"),
        bloqueo(4, "authorization", "out_of_scope"),
        bloqueo(5, "output", "personal_data_or_markup"),
        bloqueo(6, "output", "unverified_figure"),
      ],
    };
    return ruta.fulfill({ json: cuerpo });
  });
  let ajustes: Schemas["AssistantSettings"] = {
    enabled: true,
    daily_questions: { user: 5, operator: 20, admin: 50 },
    monthly_budget_usd: 30,
    max_cost_per_question_usd: 0.002,
    space_monthly_cap_usd: 0.7,
    alert_threshold_pct: 80,
    provider_status: "available",
  };
  await page.route("**/api/v1/assistant/settings", (ruta) => {
    if (ruta.request().method() !== "PUT") return ruta.fulfill({ json: ajustes });
    if (!reg.codigo) return ruta.fulfill({ status: 403, json: { title: "x", status: 403, code: "totp_required" } });
    ajustes = ruta.request().postDataJSON() as Schemas["AssistantSettings"];
    reg.ajustes.push(ajustes);
    return ruta.fulfill({ json: ajustes });
  });
  await page.route("**/api/v1/auth/sessions/totp", (ruta) => {
    reg.codigo = true;
    return ruta.fulfill({ status: 204, body: "" });
  });
  const interruptor = (switch_key: Schemas["FeatureSwitch"]["switch_key"]): Schemas["FeatureSwitch"] => ({
    switch_key,
    enabled: true,
    effective: true,
    updated_at: null,
    updated_by_name: null,
  });
  const lista = (["ai", "ai_assistant", "ai_report_summary", "ai_daily_ops"] as const).map(interruptor);
  await page.route("**/api/v1/feature-switches**", (ruta) => {
    if (ruta.request().method() !== "PUT") return ruta.fulfill({ json: { items: lista } });
    const clave = new URL(ruta.request().url()).pathname.split("/").at(-1)!;
    const { enabled } = ruta.request().postDataJSON() as { enabled: boolean };
    reg.interruptores.push({ clave, enabled });
    const nuevo = lista.find((s) => s.switch_key === clave)!;
    Object.assign(nuevo, { enabled, effective: enabled, updated_by_name: "Ana Quispe" });
    return ruta.fulfill({ json: nuevo });
  });
  return reg;
}

const titulo = (page: Page) => page.getByRole("heading", { level: 1, name: t("aiAdmin.title") });

for (const medida of MEDIDAS) {
  test(`/admin/ai: uso, llamadas y bloqueos a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    const reg = await conPanelIa(page);
    await page.goto("/admin/ai");
    await expect(titulo(page)).toBeVisible();
    await expect(page.getByRole("list", { name: t("aiAdmin.tiles.label") }).getByRole("listitem")).toHaveCount(7);
    await expect(page.getByRole("table", { name: t("aiAdmin.calls.list") })).toContainText("Cancha Norte");

    const bloqueos = page.getByRole("table", { name: t("aiAdmin.blocks.list") });
    const filas = bloqueos.locator("tbody tr");
    await expect(filas).toHaveCount(6);
    const motivos = ["injection", "unsafe", "scope", "permission", "sensitive", "figure"] as const;
    for (const [i, motivo] of motivos.entries())
      await expect(filas.nth(i).locator("td").last()).toHaveText(t(`aiAdmin.reason.${motivo}`));
    await expect(bloqueos).not.toContainText(/_|unsafe/);

    await revisar(page, errores);
    await capturar(page, `ia-${medida.width}`, medida.width < 800 ? 2900 : 1700);

    const porEspacio = page
      .getByRole("group", { name: t("aiAdmin.groups.by") })
      .getByRole("button", { name: t("aiAdmin.groups.space") });
    await porEspacio.focus();
    await page.keyboard.press("Enter");
    await expect(porEspacio).toHaveAttribute("aria-pressed", "true");
    await expect(page.getByRole("list", { name: t("aiAdmin.groups.list") })).toContainText("Piscina municipal");
    expect(reg.usos.some((q) => q.includes("group_by=space"))).toBe(true);
    await enOscuro(page, errores, `ia-oscuro-${medida.width}`, medida.width < 800 ? 2900 : 1700);
  });
}

test("/admin/ai: periodo, cuotas con segundo factor e interruptores solo con teclado", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  const errores = escuchar(page);
  const reg = await conPanelIa(page);
  await page.goto("/admin/ai");
  const siete = page.getByRole("button", { name: t("aiAdmin.range.days", { n: 7 }) });
  await siete.focus();
  await page.keyboard.press("Space");
  await expect(siete).toHaveAttribute("aria-pressed", "true");
  await expect.poll(() => reg.usos.length).toBeGreaterThan(1);

  const tope = page.getByLabel(t("aiAdmin.controls.monthly"), { exact: true });
  await tope.fill("45");
  await tope.press("Enter");
  await page.getByLabel(t("totp.codeLabel")).fill("123456");
  await page.keyboard.press("Enter");
  await expect(page.getByText(t("aiAdmin.controls.saved"))).toBeVisible();
  expect(reg.ajustes).toHaveLength(1);
  expect(reg.ajustes[0]).toMatchObject({ monthly_budget_usd: 45, daily_questions: { user: 5 } });

  await page.getByLabel(t("aiAdmin.controls.dailyUser"), { exact: true }).fill("40");
  await page.keyboard.press("Enter");
  await expect(page.getByText(t("aiAdmin.controls.invalid"))).toBeVisible();
  expect(reg.ajustes).toHaveLength(1);

  const resumenes = page.getByRole("switch", { name: t("aiAdmin.switchReportSummary") });
  await resumenes.focus();
  await page.keyboard.press("Space");
  await expect(page.getByText(t("aiAdmin.switch.saved"))).toBeVisible();
  await expect(resumenes).not.toBeChecked();
  expect(reg.interruptores).toEqual([{ clave: "ai_report_summary", enabled: false }]);
  await revisar(page, errores);
});

test("/admin/ai: un operador no la ve", async ({ page }) => {
  await conPanelIa(page, "operator");
  await page.goto("/admin/ai");
  await expect(titulo(page)).toHaveCount(0);
});
