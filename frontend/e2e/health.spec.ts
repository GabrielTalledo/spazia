// Salud y respaldo del administrador (LOTE-F3-07, FE-92, FE-97, CP-30): objetivos, alarmas sin nombres técnicos, copias,
// ensayo de restauración con las reglas de RTO y RPO, rol, axe, 390 px y términos vetados.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { opsMessages } from "../src/features/ops/messages";
import { conPanel, conSesion, type Rol } from "./apoyo";

registerMessages(opsMessages);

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

async function revisar(page: Page, errores: string[]) {
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  const medidas = await page.evaluate(() => ({
    horizontal: document.documentElement.scrollWidth - window.innerWidth,
    texto: [
      document.body.innerText,
      ...[...document.querySelectorAll("[aria-label]")].map((e) => e.getAttribute("aria-label") ?? ""),
    ].join("\n"),
  }));
  expect(medidas.horizontal).toBeLessThanOrEqual(0);
  expect(medidas.texto).not.toContain("tesis-spazia");
  expect(
    vetados()
      .filter((re) => re.test(medidas.texto))
      .map(String),
  ).toEqual([]);
  expect(errores).toEqual([]);
}

function escuchar(page: Page) {
  const errores: string[] = [];
  page.on("pageerror", (e) => errores.push(e.message));
  return errores;
}

const hace = (min: number) => new Date(Date.now() - min * 60_000).toISOString();

interface Ensayo {
  backup_drill_id: string;
  source_kind: string;
  restore_point: string | null;
  started_at: string;
  finished_at: string | null;
  rto_seconds: number | null;
  rpo_seconds: number | null;
  outcome: string;
  target_label: string;
  notes: string | null;
}

interface Estado {
  ensayos: Ensayo[];
  escrituras: Record<string, unknown>[];
}

const SALUD = {
  generated_at: new Date().toISOString(),
  slos: [
    { code: "RNF-01", name: "Retraso", target: "p95 <= 5 s", value: 3.2, unit: "s", window: "1 h", met: true },
    {
      code: "RNF-08",
      name: "Disponibilidad",
      target: "sonda >= 99.5 %",
      value: 0.97,
      unit: "ratio",
      window: "24 h",
      met: false,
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
  alarms: [
    { name: "tesis-spazia-prod-iot-inbound", state: "ok", since: null },
    { name: "tesis-spazia-prod-backup-failure", state: "alarm", since: hace(90) },
    { name: "tesis-spazia-prod-probe-silence", state: "insufficient_data", since: null },
  ],
  probe: { last_ok_at: hace(3), status: "ok" },
};

const RESPALDO = {
  daily: { last_at: hace(300), status: "ok", size_bytes: 5_242_880, retained: 7 },
  weekly: { last_at: hace(60 * 24 * 3), status: "late", size_bytes: 5_000_000, retained: 4 },
  pitr_window_days: 1,
  pitr_latest_restorable: hace(4),
  offsite: { last_at: null, status: "missing" },
  last_drill: null,
};

async function conSalud(page: Page, rol: Rol, s: Estado, caida = false) {
  await conSesion(page, rol);
  await conPanel(page);
  await page.route("**/api/v1/platform-health", (ruta) =>
    caida ? ruta.fulfill({ status: 500, json: { title: "Error" } }) : ruta.fulfill({ json: SALUD }),
  );
  await page.route("**/api/v1/backups", (ruta) =>
    caida ? ruta.fulfill({ status: 500, json: { title: "Error" } }) : ruta.fulfill({ json: RESPALDO }),
  );
  await page.route("**/api/v1/backup-drills**", async (ruta) => {
    const req = ruta.request();
    if (req.method() === "POST" || req.method() === "PATCH") {
      const cuerpo = req.postDataJSON() as Record<string, unknown>;
      s.escrituras.push(cuerpo);
      const id =
        req.method() === "POST"
          ? "44444444-0000-4000-8000-000000000001"
          : new URL(req.url()).pathname.split("/").at(-1)!;
      const previo = s.ensayos.find((e) => e.backup_drill_id === id);
      const nuevo = {
        backup_drill_id: id,
        restore_point: null,
        finished_at: null,
        rto_seconds: null,
        rpo_seconds: null,
        notes: null,
        ...previo,
        ...cuerpo,
      } as Ensayo;
      s.ensayos = [nuevo, ...s.ensayos.filter((e) => e.backup_drill_id !== id)];
      return ruta.fulfill({ status: req.method() === "POST" ? 201 : 200, json: nuevo });
    }
    return ruta.fulfill({ json: { items: s.ensayos, next_cursor: null } });
  });
}

test("el administrador ve objetivos, alarmas y copias sin nombres técnicos", async ({ page }) => {
  const errores = escuchar(page);
  await conSalud(page, "admin", { ensayos: [], escrituras: [] });
  await page.goto("/admin/backup");
  await expect(page.getByRole("heading", { level: 1, name: t("ops.title") })).toBeVisible();
  await expect(page.getByRole("heading", { name: t("ops.slo.availability") })).toBeVisible();
  await expect(page.getByText("97 %")).toBeVisible();
  await expect(page.getByText(t("ops.slo.missed"))).toBeVisible();
  await expect(page.getByText("≥ 99.5 %", { exact: false })).toBeVisible();
  // La alarma que suena va primero y con su nombre en lenguaje claro.
  const alarmas = page
    .getByRole("list")
    .filter({ hasText: t("ops.alarm.backup") })
    .first();
  await expect(alarmas.getByRole("listitem").first()).toContainText(t("ops.alarm.backup"));
  await expect(page.getByText(t("ops.alarms.firing", { n: 1 }))).toBeVisible();
  await expect(page.getByText(t("ops.backup.offsiteMissing"))).toBeVisible();
  await expect(page.getByText(t("ops.backup.late"))).toBeVisible();
  await expect(page.getByText(t("ops.drills.none"))).toBeVisible();
  await revisar(page, errores);
});

test("registra un ensayo en curso, lo cierra y no aprueba fuera de los límites", async ({ page }) => {
  const errores = escuchar(page);
  const s: Estado = { ensayos: [], escrituras: [] };
  await conSalud(page, "admin", s);
  await page.goto("/admin/backup");
  await page.getByRole("button", { name: t("ops.drills.new") }).click();
  await page.getByRole("button", { name: t("ops.form.save") }).click();
  await expect(page.getByText(t("ops.form.err.target"))).toBeVisible();
  expect(s.escrituras).toHaveLength(0);
  await page.getByLabel(t("ops.form.target")).fill("instancia-ensayo-1");
  await page.getByRole("button", { name: t("ops.form.save") }).click();
  await expect.poll(() => s.escrituras.length).toBe(1);
  expect(s.escrituras[0]).toMatchObject({ outcome: "running", target_label: "instancia-ensayo-1" });
  await expect(page.getByText("instancia-ensayo-1")).toBeVisible();

  await page.getByRole("button", { name: t("ops.drills.close") }).click();
  await page.getByLabel(t("ops.form.outcome")).selectOption("passed");
  await page.getByLabel(t("ops.form.finished")).fill(new Date().toISOString().slice(0, 16));
  await page.getByLabel(t("ops.form.rto")).fill("40");
  await page.getByLabel(t("ops.form.rpo")).fill("2");
  await page.getByRole("button", { name: t("ops.form.save") }).click();
  await expect(page.getByText(t("ops.form.err.rto"))).toBeVisible();
  await page.getByLabel(t("ops.form.rto")).fill("18");
  await page.getByRole("button", { name: t("ops.form.save") }).click();
  await expect.poll(() => s.escrituras.length).toBe(2);
  expect(s.escrituras[1]).toMatchObject({ outcome: "passed", rto_seconds: 1080, rpo_seconds: 120 });
  await expect(page.getByRole("button", { name: t("ops.form.save") })).toHaveCount(0);
  await expect(page.getByRole("list", { name: t("ops.drills.list") }).getByText(t("ops.drill.passed"))).toBeVisible();
  await revisar(page, errores);
});

test("el operador no ve la salud y la vista cabe en 390 px con teclado", async ({ page }) => {
  const errores = escuchar(page);
  await conSalud(page, "operator", { ensayos: [], escrituras: [] });
  await page.goto("/admin/backup");
  await expect(page.getByRole("heading", { name: t("ops.title") })).toHaveCount(0);
  await page.setViewportSize({ width: 390, height: 844 });
  await conSalud(page, "admin", { ensayos: [], escrituras: [] });
  await page.reload();
  await expect(page.getByRole("heading", { level: 1, name: t("ops.title") })).toBeVisible();
  await page.keyboard.press("Tab");
  await revisar(page, errores);
});

test("si el servicio no responde muestra el error con su reintento", async ({ page }) => {
  const errores = escuchar(page);
  await conSalud(page, "admin", { ensayos: [], escrituras: [] }, true);
  await page.goto("/admin/backup");
  await expect(page.getByText(t("ops.error.title"))).toBeVisible();
  await expect(page.getByRole("button", { name: t("ops.retry") })).toBeVisible();
  expect(errores.filter((e) => !/500|Failed to load resource/.test(e))).toEqual([]);
});
