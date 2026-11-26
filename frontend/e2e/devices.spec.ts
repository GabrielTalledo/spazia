// Consola de dispositivos (SPEC-009 R1 a R14, LOTE-F1-10 T6): axe a tres anchos en claro y oscuro, validación, 422, 202 a «en sincronía», huecos a 30 d,
// ficha ajena y teclado. La API se simula en el borde de la red; los textos esperados salen del catálogo.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { t } from "../src/i18n";
import { devicesMessages } from "../src/i18n/devices";
import { registerMessages } from "../src/i18n";
import { PRESETS, STORAGE_KEY } from "../src/theme/prefs";
import { ESPACIO_ID, conSesion, type Rol } from "./apoyo";

registerMessages(devicesMessages);

const ANCHOS = [
  { nombre: "1366", width: 1366, height: 768 },
  { nombre: "1920", width: 1920, height: 1080 },
  { nombre: "390", width: 390, height: 800 },
] as const;
const NODO = "00000000-0000-4000-8000-0000000000b1";
const OTRO = "00000000-0000-4000-8000-0000000000b2";
const AJENO = "00000000-0000-4000-8000-0000000000ff";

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

interface Estado {
  desired: Record<string, unknown>;
  enSync: boolean;
  quarantine: "quarantined" | "cut" | null;
  put: unknown[];
  put422: boolean;
  totp: boolean;
  comandos: unknown[];
  lecturasConfig: number;
}

const nodo = (id: string, extra: object = {}) => ({
  node_id: id,
  hardware_model: "rpi5",
  has_camera: true,
  is_emulated: true,
  status: "active",
  space_id: ESPACIO_ID,
  online: true,
  agent_version: "1.4.2",
  config_version: 3,
  last_seen_at: new Date(Date.now() - 40_000).toISOString(),
  display_name: id === NODO ? "Nodo de la entrada" : null,
  queue_depth: 4,
  quarantine_state: null,
  ...extra,
});

function serie(metric: string, desde: number, hasta: number) {
  const paso = hasta - desde > 2 * 86_400_000 ? 3_600_000 : 300_000;
  const points = [];
  for (let ts = desde, i = 0; ts < hasta; ts += paso, i++) {
    const hueco = i % 23 === 7;
    const v = 40 + (i % 30);
    points.push({
      ts: new Date(ts).toISOString(),
      mean: hueco ? null : v,
      min: hueco ? null : v - 2,
      max: hueco ? null : v + 2,
      n: hueco ? 0 : 5,
    });
  }
  return {
    metric,
    bucket_s: paso === 3_600_000 ? 3600 : 300,
    from: new Date(desde).toISOString(),
    to: new Date(hasta).toISOString(),
    points,
  };
}

async function simular(page: Page, rol: Rol, parcial: Partial<Estado> = {}) {
  const e: Estado = {
    desired: {
      schema: "node-config/2",
      version: 3,
      publishing: { every_s: 60, idle_every_s: 300, on_change: true, heartbeat_every_s: 300 },
      sampling: { read_every_s: 10 },
      schedule: { active: "07:00-22:00", tz: "America/Lima" },
    },
    enSync: true,
    quarantine: null,
    put: [],
    put422: false,
    totp: false,
    comandos: [],
    lecturasConfig: 0,
    ...parcial,
  };
  await conSesion(page, rol);
  await page.route("**/api/v1/stream", (r) =>
    r.fulfill({ status: 200, contentType: "text/event-stream", body: "retry: 3600000\n\n" }),
  );
  await page.route("**/api/v1/spaces**", async (r) => {
    const url = new URL(r.request().url());
    const camino = url.pathname.replace("/api/v1/spaces", "");
    if (camino === "")
      return r.fulfill({
        json: {
          items: [
            { space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" },
          ],
          next_cursor: null,
        },
      });
    if (camino.includes("/nodes/") && r.request().method() === "PUT") {
      e.put.push(r.request().postDataJSON());
      return r.fulfill({
        status: 202,
        json: { desired: r.request().postDataJSON(), reported: e.desired, in_sync: false },
      });
    }
    if (camino.includes("/commands")) {
      e.comandos.push(r.request().postDataJSON());
      return r.fulfill({ status: 202, json: ordenDe(r.request().postDataJSON().type) });
    }
    return r.fulfill({ status: 404, json: { status: 404, title: "No encontrado" } });
  });
  await page.route("**/api/v1/auth/sessions/totp", (r) => {
    const ok = r.request().postDataJSON().code === "123456";
    e.totp = ok;
    return r.fulfill({ status: ok ? 200 : 400, json: ok ? {} : { status: 400, title: "Código inválido" } });
  });
  await page.route("**/api/v1/nodes**", async (r) => {
    const url = new URL(r.request().url());
    const camino = url.pathname.replace("/api/v1/nodes", "");
    const metodo = r.request().method();
    if (camino === "")
      return r.fulfill({
        json: {
          items: [nodo(NODO, { quarantine_state: e.quarantine }), nodo(OTRO, { online: false })],
          next_cursor: null,
        },
      });
    const [, id, ...partes] = camino.split("/");
    const resto = partes.join("/");
    if (id === AJENO) return r.fulfill({ status: 404, json: { status: 404, title: "No encontrado" } });
    if (!resto && metodo === "GET") return r.fulfill({ json: nodo(id, { quarantine_state: e.quarantine }) });
    if (!resto && metodo === "PATCH")
      return r.fulfill({ json: nodo(id, { display_name: r.request().postDataJSON().display_name }) });
    if (resto === "quarantine" || resto === "quarantine/release" || camino.endsWith("/quarantine/release")) {
      if (!e.totp) return r.fulfill({ status: 403, json: { status: 403, title: "Requiere código" } });
      e.quarantine = camino.endsWith("release") ? null : "cut";
      return r.fulfill({ json: nodo(id, { quarantine_state: e.quarantine }) });
    }
    if (resto === "config" && metodo === "GET") {
      e.lecturasConfig++;
      return r.fulfill({ json: { desired: e.desired, reported: e.desired, in_sync: e.enSync } });
    }
    if (resto === "config" && metodo === "PUT") {
      e.put.push(r.request().postDataJSON());
      if (e.put422)
        return r.fulfill({
          status: 422,
          json: {
            status: 422,
            title: "Inválido",
            errors: [{ field: "publishing.every_s", message: "El servidor pide otro valor." }],
          },
        });
      e.desired = r.request().postDataJSON();
      e.enSync = true;
      return r.fulfill({ status: 202, json: { desired: e.desired, reported: null, in_sync: false } });
    }
    if (resto === "heartbeats/series") {
      const p = url.searchParams;
      return r.fulfill({
        json: serie(p.get("metric") ?? "cpu_pct", Date.parse(p.get("from") ?? ""), Date.parse(p.get("to") ?? "")),
      });
    }
    if (resto === "events")
      return r.fulfill({
        json: {
          items: [
            {
              message_type: "event",
              kind: "service_restarted",
              sent_at: new Date().toISOString(),
              received_at: new Date().toISOString(),
            },
          ],
          next_cursor: null,
        },
      });
    if (resto === "commands" && metodo === "GET") return r.fulfill({ json: { items: [], next_cursor: null } });
    if (resto === "commands") {
      e.comandos.push(r.request().postDataJSON());
      return r.fulfill({ status: 202, json: ordenDe(r.request().postDataJSON().type) });
    }
    return r.fulfill({ status: 404, json: { status: 404, title: "No encontrado" } });
  });
  return e;
}

const ordenDe = (type: string) => ({
  command_id: "00000000-0000-4000-8000-0000000000c1",
  node_id: NODO,
  type,
  class: "maintenance",
  state: "created",
  created_at: new Date().toISOString(),
  expires_at: new Date(Date.now() + 600_000).toISOString(),
});

async function preparar(page: Page, rol: Rol, modo: "light" | "dark" = "light", parcial: Partial<Estado> = {}) {
  await page.addInitScript(
    ([clave, valor]) => localStorage.setItem(clave, valor),
    [STORAGE_KEY, JSON.stringify({ v: 1, ...PRESETS.spazia, mode: modo })],
  );
  return simular(page, rol, parcial);
}

for (const ancho of ANCHOS) {
  for (const modo of ["light", "dark"] as const) {
    test(`lista y ficha a ${ancho.nombre} px en modo ${modo}`, async ({ page }) => {
      const errores: string[] = [];
      page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
      page.on("pageerror", (e) => errores.push(e.message));
      await page.setViewportSize({ width: ancho.width, height: ancho.height });
      await preparar(page, "admin", modo);
      await page.goto("/ops/devices");
      await expect(page.getByTestId("node-row")).toHaveCount(2);
      await expect(page.getByText(t("devices.emulated")).first()).toBeVisible();

      const lista = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
      expect(lista.violations.filter((v) => ["serious", "critical"].includes(v.impact ?? "")).map((v) => v.id)).toEqual(
        [],
      );

      await page.goto(`/ops/devices/${NODO}`);
      await expect(page.getByTestId("node-config-form")).toBeVisible();
      for (const pestana of ["config", "telemetry", "events"]) {
        if (pestana !== "config") await page.goto(`/ops/devices/${NODO}?tab=${pestana}`);
        if (pestana === "telemetry") await expect(page.getByTestId("chart-cpu_pct")).toBeVisible();
        if (pestana === "events") await expect(page.getByRole("tabpanel")).toBeVisible();
        const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
        expect(axe.violations.filter((v) => ["serious", "critical"].includes(v.impact ?? "")).map((v) => v.id)).toEqual(
          [],
        );
      }
      const sobra = await page.evaluate(
        () => document.documentElement.scrollWidth - document.documentElement.clientWidth,
      );
      expect(sobra).toBe(0);
      const texto = await page.locator("body").innerText();
      for (const patron of vetados()) expect(texto).not.toMatch(patron);
      expect(texto).not.toContain(NODO);
      expect(errores).toEqual([]);
    });
  }
}

test("el operador no ve «Nodo emulado» ni el corte de conexión", async ({ page }) => {
  await preparar(page, "operator");
  await page.goto(`/ops/devices/${NODO}`);
  await expect(page.getByTestId("node-config-form")).toBeVisible();
  await expect(page.getByText(t("devices.emulated"))).toHaveCount(0);
  await expect(page.getByRole("button", { name: t("devices.quarantine.cut") })).toHaveCount(0);
});

test("valida el campo, guarda por la ruta del operador y confirma «en sincronía»", async ({ page }) => {
  const e = await preparar(page, "operator", "light", { enSync: false });
  await page.goto(`/ops/devices/${NODO}`);
  const campo = page.getByTestId("config-field-publishing.every_s");
  await expect(page.getByTestId("config-sync")).toHaveAttribute("data-in-sync", "false");
  await campo.fill("5");
  await expect(campo).toHaveAttribute("aria-invalid", "true");
  await page.getByTestId("config-save").click();
  expect(e.put).toHaveLength(0);
  await campo.fill("120");
  e.enSync = true;
  await page.getByTestId("config-save").click();
  await expect.poll(() => e.put.length).toBe(1);
  expect((e.put[0] as { publishing: { every_s: number }; version: number }).publishing.every_s).toBe(120);
  expect((e.put[0] as { version: number }).version).toBe(4);
  await expect(page.getByTestId("config-sync")).toHaveAttribute("data-in-sync", "true", { timeout: 15_000 });
});

test("un 422 del servidor se muestra junto al campo", async ({ page }) => {
  await preparar(page, "admin", "light", { put422: true });
  await page.goto(`/ops/devices/${NODO}`);
  await page.getByTestId("config-field-publishing.every_s").fill("90");
  await page.getByTestId("config-save").click();
  await expect(page.getByText("El servidor pide otro valor.")).toBeVisible();
  await expect(page.getByTestId("config-field-publishing.every_s")).toHaveAttribute("aria-invalid", "true");
});

test("a 30 d la serie conserva los huecos y no los dibuja como cero", async ({ page }) => {
  await preparar(page, "admin");
  await page.goto(`/ops/devices/${NODO}?tab=telemetry`);
  await page.getByRole("button", { name: t("devices.tel.range30d") }).click();
  const grafico = page.getByTestId("chart-soc_temp_c");
  await expect(grafico).toBeVisible();
  await expect.poll(async () => Number(await grafico.getAttribute("data-gaps"))).toBeGreaterThan(0);
});

test("corte de conexión con confirmación y código TOTP", async ({ page }) => {
  const e = await preparar(page, "admin");
  await page.goto(`/ops/devices/${NODO}`);
  await page.getByRole("button", { name: t("devices.quarantine.cut") }).click();
  await page.getByRole("button", { name: t("devices.quarantine.confirm") }).click();
  const codigo = page.getByLabel(t("devices.quarantine.totpLabel"));
  await expect(codigo).toBeFocused();
  await codigo.fill("000000");
  await page.getByRole("button", { name: t("devices.quarantine.confirm") }).click();
  await expect(page.getByRole("alert").filter({ hasText: t("devices.quarantine.totpWrong") })).toBeVisible();
  await codigo.fill("123456");
  await page.getByRole("button", { name: t("devices.quarantine.confirm") }).click();
  await expect(page.getByText(t("devices.quarantine.done"))).toBeVisible();
  expect(e.quarantine).toBe("cut");
});

test("una ficha ajena o inexistente muestra un solo vacío", async ({ page }) => {
  await preparar(page, "operator");
  await page.goto(`/ops/devices/${AJENO}`);
  await expect(page.getByTestId("node-sheet-missing")).toBeVisible();
  await expect(page.getByText(t("devices.missing.title"))).toBeVisible();
});

test("las pestañas se recorren con el teclado", async ({ page }) => {
  await preparar(page, "admin");
  await page.goto(`/ops/devices/${NODO}`);
  await page.getByRole("tab", { name: t("devices.tab.config") }).focus();
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("tab", { name: t("devices.tab.telemetry") })).toHaveAttribute("aria-selected", "true");
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("tab", { name: t("devices.tab.events") })).toHaveAttribute("aria-selected", "true");
});
