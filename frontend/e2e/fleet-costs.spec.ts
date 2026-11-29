// «Nodos y flota» y «Costos y observabilidad» (LOTE-F3 cierre, FE-52, FE-53, FE-57, FE-60, FE-92, FE-93): contenido, acciones
// con su contrato, rol, axe, 390 px, términos vetados y CLS ≤ 0,1 con datos que llegan tarde. La API se simula en el borde.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import "../src/features/identity/registerMessages";
import { registerMessages, t } from "../src/i18n";
import { costsMessages } from "../src/features/ops/costsMessages";
import { fleetMessages } from "../src/features/devices/fleetMessages";
import { devicesMessages } from "../src/i18n/devices";
import { fleetMessages as fleetOpsMessages } from "../src/i18n/es/fleet";
import { opsMessages } from "../src/features/ops/messages";
import { ESPACIO_ID, conPanel, conSesion, medirCls, tarde, type Rol } from "./apoyo";

registerMessages(opsMessages);
registerMessages(costsMessages);
registerMessages(fleetMessages);
registerMessages(devicesMessages);
registerMessages(fleetOpsMessages);

const OTRO_ESPACIO = "00000000-0000-4000-8000-0000000000a2";
const hace = (min: number) => new Date(Date.now() - min * 60_000).toISOString();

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

async function revisar(page: Page) {
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  const medidas = await page.evaluate(() => ({
    horizontal: document.documentElement.scrollWidth - window.innerWidth,
    texto: document.body.innerText,
  }));
  expect(medidas.horizontal).toBeLessThanOrEqual(0);
  expect(medidas.texto).not.toContain("tesis-spazia");
  expect(
    vetados()
      .filter((re) => re.test(medidas.texto))
      .map(String),
  ).toEqual([]);
}

const nodo = (n: number, p: object = {}) => ({
  node_id: `00000000-0000-4000-8000-0000000000b${n}`,
  hardware_model: "rpi5",
  has_camera: true,
  is_emulated: false,
  status: "active",
  space_id: ESPACIO_ID,
  online: n !== 3,
  agent_version: n === 2 ? "1.4.0" : "1.4.2",
  config_version: 3,
  config_sync: n === 2 ? "pending" : "in_sync",
  last_seen_at: hace(1),
  display_name: `Nodo ${n}`,
  queue_depth: 0,
  quarantine_state: null,
  ...p,
});

interface Registro {
  put: { url: string; body: unknown }[];
  patch: { url: string; body: unknown }[];
  bajas: { url: string; body: unknown }[];
  despliegues: unknown[];
}

async function conFlota(page: Page, rol: Rol, demora = 0, exigirCodigo = false): Promise<Registro> {
  const reg: Registro = { put: [], patch: [], bajas: [], despliegues: [] };
  await conSesion(page, rol);
  await conPanel(page);
  await page.route(
    "**/api/v1/spaces**",
    tarde(demora, {
      items: [
        { space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" },
        { space_id: OTRO_ESPACIO, name: "Piscina", slug: "piscina", kind: "pool", status: "active" },
      ],
      next_cursor: null,
    }),
  );
  await page.route("**/api/v1/nodes**", async (ruta) => {
    const req = ruta.request();
    if (demora) await new Promise((r) => setTimeout(r, demora));
    if (req.method() === "PUT") {
      reg.put.push({ url: req.url(), body: req.postDataJSON() });
      return ruta.fulfill({ json: nodo(1, { space_id: OTRO_ESPACIO }) });
    }
    if (req.method() === "POST" && req.url().endsWith("/decommission")) {
      reg.bajas.push({ url: req.url(), body: req.postDataJSON() });
      return ruta.fulfill({ json: nodo(1, { status: "retired" }) });
    }
    if (req.method() === "PATCH") {
      reg.patch.push({ url: req.url(), body: req.postDataJSON() });
      return ruta.fulfill({ json: nodo(1, { fleet_group: "canary" }) });
    }
    return ruta.fulfill({ json: { items: [nodo(1), nodo(2), nodo(3)], next_cursor: null } });
  });
  await page.route("**/api/v1/agent-deployments", async (ruta) => {
    const req = ruta.request();
    if (req.method() === "POST") {
      if (exigirCodigo && reg.despliegues.length === 0 && !reg.put.length) {
        exigirCodigo = false;
        return ruta.fulfill({ status: 403, json: { title: "x", status: 403, code: "totp_required" } });
      }
      reg.despliegues.push(req.postDataJSON());
      return ruta.fulfill({
        status: 201,
        json: { agent_deployment_id: "d1", version: "1.5.0", stages: [], abort_failure_ratio: 0.1, state: "created" },
      });
    }
    return ruta.fulfill({
      json: {
        items: [
          {
            agent_deployment_id: "d0",
            version: "1.4.2",
            abort_failure_ratio: 0.1,
            state: "succeeded",
            stages: [
              { stage: 1, node_ids: [nodo(1).node_id] },
              { stage: 2, node_ids: [nodo(2).node_id] },
            ],
          },
        ],
      },
    });
  });
  await page.route("**/api/v1/auth/sessions/totp", (ruta) => ruta.fulfill({ status: 204, body: "" }));
  return reg;
}

test("/admin/nodes: salud de la flota, lista, reasignación, baja y actualización por etapas", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const reg = await conFlota(page, "admin");
  await page.goto("/admin/nodes");
  await expect(page.getByRole("heading", { level: 1, name: t("fleet.title") })).toBeVisible();
  const salud = page.getByRole("list", { name: t("fleet.health.label") });
  await expect(salud.getByRole("listitem").filter({ hasText: t("fleet.health.online") })).toContainText("2");
  await expect(salud.getByRole("listitem").filter({ hasText: t("fleet.health.alarm") })).toContainText("1");
  await expect(salud.getByRole("listitem").filter({ hasText: t("fleet.health.outdated") })).toContainText("1");
  await expect(page.getByTestId("node-row")).toHaveCount(3);
  await revisar(page);

  await page.getByLabel(t("fleet.manage.node"), { exact: true }).selectOption({ label: "Nodo 1" });
  await expect(page.getByRole("button", { name: t("fleet.manage.reassign") })).toBeDisabled();
  await page.getByLabel(t("fleet.manage.space")).selectOption({ label: "Piscina" });
  await page.getByRole("button", { name: t("fleet.manage.reassign") }).click();
  // La reasignación pide confirmación: cancelar no envía nada.
  await expect(page.getByRole("dialog", { name: t("fleetOps.reassign.title") })).toBeVisible();
  await page.getByRole("button", { name: t("fleetOps.reassign.keep") }).click();
  expect(reg.put).toHaveLength(0);
  await page.getByRole("button", { name: t("fleet.manage.reassign") }).click();
  await page.getByRole("button", { name: t("fleetOps.reassign.confirm") }).click();
  await expect(page.getByText(t("fleet.manage.reassigned"))).toBeVisible();
  expect(reg.put[0].body).toEqual({ space_id: OTRO_ESPACIO });
  expect(reg.put[0].url).toContain("/assignment");

  await page.getByLabel(t("fleetOps.group.label")).selectOption("canary");
  await expect(page.getByText(t("fleetOps.group.saved"))).toBeVisible();
  expect(reg.patch[0].body).toEqual({ fleet_group: "canary" });

  // La baja exige motivo y confirmación (R1); sin motivo no se envía nada.
  await page.getByRole("button", { name: t("fleet.manage.retire") }).click();
  await page.getByRole("button", { name: t("fleet.manage.confirm") }).click();
  await expect(page.getByText(t("fleetOps.retire.reasonError"))).toBeVisible();
  expect(reg.bajas).toHaveLength(0);
  await page.getByLabel(t("fleetOps.retire.reason")).fill("Equipo reemplazado");
  await page.getByRole("button", { name: t("fleet.manage.confirm") }).click();
  await expect(page.getByText(t("fleet.manage.retired"))).toBeVisible();
  expect(reg.bajas[0].body).toEqual({ reason: "Equipo reemplazado" });
  expect(reg.bajas[0].url).toContain("/decommission");

  await page.getByRole("button", { name: t("fleet.jobs.new") }).click();
  await page.getByRole("button", { name: t("fleet.jobs.start") }).click();
  await expect(page.getByText(t("fleet.jobs.versionError"))).toBeVisible();
  await expect(page.getByText(t("fleet.jobs.pickError"))).toBeVisible();
  await page.getByLabel(t("fleet.jobs.version")).fill("1.5.0");
  await page.getByLabel(t("fleet.jobs.size")).fill("1");
  await page.getByRole("checkbox").first().check();
  await page.getByRole("checkbox").nth(1).check();
  await page.getByRole("button", { name: t("fleet.jobs.start") }).click();
  await expect(page.getByText(t("fleet.jobs.started"))).toBeVisible();
  expect(reg.despliegues[0]).toMatchObject({ version: "1.5.0" });
  expect((reg.despliegues[0] as { stages: string[][] }).stages.map((e) => e.length)).toEqual([1, 1]);
});

test("/admin/nodes: la actualización pide el segundo factor y se reintenta sola", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const reg = await conFlota(page, "admin", 0, true);
  await page.goto("/admin/nodes");
  await page.getByRole("button", { name: t("fleet.jobs.new") }).click();
  await page.getByLabel(t("fleet.jobs.version")).fill("1.5.0");
  await page.getByRole("checkbox").first().check();
  await page.getByRole("button", { name: t("fleet.jobs.start") }).click();
  await page.getByLabel(t("totp.codeLabel")).fill("123456");
  await page.keyboard.press("Enter");
  await expect(page.getByText(t("fleet.jobs.started"))).toBeVisible();
  expect(reg.despliegues).toHaveLength(1);
});

test("/admin/nodes: alta guiada desde la vista, teclado y 390 px", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 });
  await conFlota(page, "admin");
  await page.goto("/admin/nodes");
  await page.getByRole("button", { name: t("devices.onb.start") }).focus();
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(/alta=1/);
  await expect(page.getByRole("heading", { name: t("devices.onb.title") })).toBeVisible();
  await revisar(page);
});

test("/admin/nodes: un operador no la ve", async ({ page }) => {
  await conFlota(page, "operator");
  await page.goto("/admin/nodes");
  await expect(page.getByRole("heading", { name: t("fleet.title") })).toHaveCount(0);
});

const COSTOS = {
  month: new Date().toISOString().slice(0, 7),
  items: [
    { service: "Amazon S3", amount_usd: 2.4, basis: "measured" },
    { service: "Amazon Relational Database Service", amount_usd: 18.75, basis: "estimated" },
    { service: "interno-xyz", amount_usd: null, basis: "estimated" },
  ],
  total_usd: 21.15,
  budget_usd: 100,
};
const SALUD = {
  generated_at: new Date().toISOString(),
  slos: [{ code: "RNF-01", name: "Retraso", target: "p95 <= 5 s", value: 3.2, unit: "s", window: "1 h", met: true }],
  metrics: {
    api_p95_ms: 180,
    error_rate_5xx: 0.002,
    ingest_lag_p95_s: 3.2,
    nodes_online: 2,
    nodes_total: 3,
    outbox_pending: 4,
  },
  alarms: [{ name: "tesis-spazia-prod-iot-inbound", state: "ok", since: null }],
  probe: { last_ok_at: hace(3), status: "ok" },
};

async function conCostos(page: Page, demora = 0, consultas: string[] = []) {
  await conSesion(page, "admin");
  await conPanel(page);
  await page.route("**/api/v1/costs**", async (ruta) => {
    consultas.push(new URL(ruta.request().url()).search);
    await new Promise((r) => setTimeout(r, demora));
    await ruta.fulfill({ json: COSTOS });
  });
  await page.route("**/api/v1/platform-health", tarde(demora * 2, SALUD));
}

test("/admin/costs: gasto, presupuesto, servicios sin nombres de la nube y salud del servicio", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const consultas: string[] = [];
  await conCostos(page, 0, consultas);
  await page.goto("/admin/costs");
  await expect(page.getByRole("heading", { level: 1, name: t("costs.title") })).toBeVisible();
  const resumen = page.getByRole("list", { name: t("costs.tiles.label") });
  await expect(resumen).toContainText(/21[.,]15/);
  await expect(resumen).toContainText(/100/);
  const servicios = page.getByRole("list", { name: t("costs.services.list") });
  await expect(servicios).toContainText(t("costs.service.storage"));
  await expect(servicios).toContainText(t("costs.service.database"));
  await expect(servicios).toContainText(t("costs.service.other"));
  await expect(servicios).not.toContainText("Amazon");
  await expect(page.getByRole("list", { name: t("ops.metrics.label") })).toBeVisible();
  await revisar(page);
  await page.getByLabel(t("costs.month"), { exact: true }).fill("2026-09");
  await expect.poll(() => consultas.some((c) => c.includes("month=2026-09"))).toBe(true);
  await expect(page).toHaveURL(/mes=2026-09/);
});

test("/admin/costs a 390 px: sin desplazamiento horizontal y con la salud al final", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 });
  await conCostos(page);
  await page.goto("/admin/costs");
  await expect(page.getByRole("heading", { level: 1, name: t("costs.title") })).toBeVisible();
  await expect(page.getByRole("list", { name: t("ops.metrics.label") })).toBeVisible();
  await revisar(page);
});

test("/admin/costs: si falla la lectura ofrece reintentar", async ({ page }) => {
  await conSesion(page, "admin");
  await conPanel(page);
  await page.route("**/api/v1/costs**", (r) => r.fulfill({ status: 500, json: { title: "Error" } }));
  await page.route("**/api/v1/platform-health", (r) => r.fulfill({ json: SALUD }));
  await page.goto("/admin/costs");
  await expect(page.getByText(t("costs.error.title"))).toBeVisible();
  await expect(page.getByRole("button", { name: t("costs.retry") })).toBeVisible();
});

for (const [ruta, ancho, alto] of [
  ["/admin/costs", 390, 800],
  ["/admin/costs", 1366, 768],
  ["/admin/nodes", 390, 800],
  ["/admin/nodes", 1366, 768],
] as const) {
  test(`CLS de ${ruta} a ${ancho} px con datos tardíos`, async ({ page }) => {
    await page.setViewportSize({ width: ancho, height: alto });
    if (ruta === "/admin/costs") await conCostos(page, 400);
    else await conFlota(page, "admin", 400);
    const leer = await medirCls(page);
    await page.goto(ruta);
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    expect(await leer()).toBeLessThanOrEqual(0.1);
  });
}
