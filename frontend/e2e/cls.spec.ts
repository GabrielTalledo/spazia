// RNF-17: el desplazamiento acumulado del diseño (CLS) no pasa de 0,1 en las vistas que cargan datos tarde (EV-041).
// La API se simula con esperas escalonadas para reproducir el contenido que llega después de la primera pintura.
import { expect, test, type Page } from "@playwright/test";
import { ESPACIO_ID, conPanel, conSesion, medirCls, tarde } from "./apoyo";

const LIMITE = 0.1;
const hace = (min: number) => new Date(Date.now() - min * 60_000).toISOString();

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
  ],
  probe: { last_ok_at: hace(3), status: "ok" },
};
const RESPALDO = {
  daily: { last_at: hace(300), status: "ok", size_bytes: 5_242_880, retained: 7 },
  weekly: { last_at: hace(4000), status: "late", size_bytes: 5_000_000, retained: 4 },
  pitr_window_days: 1,
  pitr_latest_restorable: hace(4),
  offsite: { last_at: null, status: "missing" },
  last_drill: null,
};
const ENSAYO = (n: number) => ({
  backup_drill_id: `00000000-0000-4000-8000-0000000000e${n}`,
  source_kind: "daily",
  restore_point: null,
  started_at: hace(100 * n),
  finished_at: hace(100 * n - 10),
  rto_seconds: 600,
  rpo_seconds: 60,
  outcome: "ok",
  target_label: "Ensayo",
  notes: null,
});
const nodo = (n: number) => ({
  node_id: `00000000-0000-4000-8000-0000000000b${n}`,
  hardware_model: "rpi5",
  has_camera: true,
  is_emulated: true,
  status: "active",
  space_id: ESPACIO_ID,
  online: n % 2 === 0,
  agent_version: "1.4.2",
  config_version: 3,
  config_sync: "in_sync",
  last_seen_at: hace(1),
  display_name: `Nodo ${n}`,
  queue_depth: 2,
  quarantine_state: null,
});

async function base(page: Page, rol: "admin" | "operator") {
  await conSesion(page, rol);
  await conPanel(page);
  await page.route(
    "**/api/v1/spaces**",
    tarde(250, {
      items: [{ space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" }],
      next_cursor: null,
    }),
  );
}

test("CLS de /admin/backup a 390 px", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 });
  await base(page, "admin");
  await page.route("**/api/v1/platform-health", tarde(500, SALUD));
  await page.route("**/api/v1/backups", tarde(900, RESPALDO));
  await page.route("**/api/v1/backup-drills**", tarde(1300, { items: [ENSAYO(1), ENSAYO(2)], next_cursor: null }));
  const leer = await medirCls(page);
  await page.goto("/admin/backup");
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  expect(await leer()).toBeLessThanOrEqual(LIMITE);
});

test("CLS de /ops/devices a 1366 px", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await base(page, "operator");
  await page.route("**/api/v1/nodes**", tarde(700, { items: [1, 2, 3, 4, 5, 6].map(nodo), next_cursor: null }));
  const leer = await medirCls(page);
  await page.goto("/ops/devices");
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  expect(await leer()).toBeLessThanOrEqual(LIMITE);
});
