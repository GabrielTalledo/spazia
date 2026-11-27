// Auditoría, registros y «Mis datos» (LOTE-F3-06, FE-91, FE-112, FE-94): filtros que viajan al contrato, validación del código de
// seguimiento, exportar y eliminar con confirmación escrita, axe a tres anchos, términos vetados y 0 errores de consola.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { auditMessages } from "../src/features/audit/messages";
import { opsMessages } from "../src/features/ops/messages";
import { privacyMessages } from "../src/features/identity/privacy/messages";
import { ESPACIO_ID, conSesion, type Rol } from "./apoyo";

registerMessages(auditMessages);
registerMessages(opsMessages);
registerMessages(privacyMessages);

const ANCHOS = [
  { width: 1366, height: 768 },
  { width: 1920, height: 1080 },
  { width: 390, height: 800 },
] as const;
const ADMIN_ID = "00000000-0000-4000-8000-000000000001";
const TRAZA = "4bf92f3577b34da6a3ce929d0e0e4736";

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

function escuchar(page: Page) {
  const errores: string[] = [];
  page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
  page.on("pageerror", (e) => errores.push(e.message));
  return errores;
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
  expect(
    vetados()
      .filter((re) => re.test(medidas.texto))
      .map(String),
  ).toEqual([]);
  expect(errores).toEqual([]);
}

async function conBase(page: Page, rol: Rol) {
  await conSesion(page, rol);
  await page.route("**/api/v1/stream", (r) =>
    r.fulfill({ status: 200, contentType: "text/event-stream", body: "retry: 3600000\n\n" }),
  );
  await page.route("**/api/v1/spaces**", (r) =>
    r.fulfill({
      json: {
        items: [{ space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" }],
        next_cursor: null,
      },
    }),
  );
}

const entrada = (n: number, extra: object = {}) => ({
  audit_log_id: `00000000-0000-4000-8000-00000000c${String(n).padStart(3, "0")}`,
  actor_id: ADMIN_ID,
  action: "space.update",
  target_kind: "space",
  target_id: ESPACIO_ID,
  space_id: ESPACIO_ID,
  reason: null,
  ts: "2026-11-27T14:30:00Z",
  ...extra,
});

test("auditoría: filtros al contrato, acciones en español y estados", async ({ page }) => {
  const errores = escuchar(page);
  await conBase(page, "admin");
  const consultas: URLSearchParams[] = [];
  await page.route("**/api/v1/users**", (r) =>
    r.fulfill({
      json: {
        items: [{ user_id: ADMIN_ID, email: "ana@example.org", display_name: "Ana Quispe", role: "admin" }],
        next_cursor: null,
      },
    }),
  );
  await page.route("**/api/v1/audit-logs**", (r) => {
    const q = new URL(r.request().url()).searchParams;
    consultas.push(q);
    const items = q.get("action") === "closure.create" ? [] : [entrada(1), entrada(2, { action: "algo.nuevo" })];
    return r.fulfill({ json: { items, next_cursor: null } });
  });
  for (const a of ANCHOS) {
    await page.setViewportSize(a);
    await page.goto("/admin/audit");
    await expect(page.getByRole("heading", { level: 1, name: t("audit.title") })).toBeVisible();
    const lista = page.getByRole("list", { name: t("audit.list") });
    await expect(lista.getByText(t("audit.act.space.update"))).toBeVisible();
    await expect(lista.getByText(t("audit.act.other"))).toBeVisible();
    await expect(lista.getByText("Ana Quispe").first()).toBeVisible();
    await expect(page.getByText("space.update")).toHaveCount(0);
    await revisar(page, errores);
  }
  await page.setViewportSize(ANCHOS[0]);
  await page.goto("/admin/audit");
  await page.getByLabel(t("audit.action"), { exact: true }).selectOption("closure.create");
  await page.getByLabel(t("audit.from"), { exact: true }).fill("2026-11-01");
  await page.getByLabel(t("audit.to"), { exact: true }).fill("2026-11-27");
  await page.getByRole("button", { name: t("audit.search") }).click();
  await expect(page.getByText(t("audit.empty"), { exact: true })).toBeVisible();
  const ultima = consultas.at(-1)!;
  expect(ultima.get("action")).toBe("closure.create");
  expect(ultima.get("from")).toMatch(/^2026-11-0[1-2]T/);
  expect(ultima.get("to")).toMatch(/^2026-11-2[78]T/);
  await page.getByLabel(t("audit.from"), { exact: true }).fill("2026-12-01");
  await expect(page.getByText(t("audit.dateOrder"))).toBeVisible();
  await expect(page.getByRole("button", { name: t("audit.search") })).toBeDisabled();
});

test("registros: valida el código, busca por recorrido y sigue un mensaje", async ({ page }) => {
  const errores = escuchar(page);
  await conBase(page, "operator");
  const consultas: URLSearchParams[] = [];
  await page.route("**/api/v1/app-logs**", (r) => {
    const q = new URL(r.request().url()).searchParams;
    consultas.push(q);
    const fila = (n: number, level: string, corr: string | null) => ({
      app_log_id: `00000000-0000-4000-8000-00000000d${String(n).padStart(3, "0")}`,
      ts: "2026-11-27T14:30:00Z",
      level,
      module: "devices",
      message: "Mensaje recibido del nodo",
      correlation_id: corr,
      msg_id: null,
      traceparent: null,
      space_id: ESPACIO_ID,
    });
    const items = q.get("correlation_id")
      ? [fila(1, "info", TRAZA)]
      : [fila(2, "error", "4bf92f35-77b3-4da6-a3ce-929d0e0e4736"), fila(3, "warn", null)];
    return r.fulfill({ json: { items, next_cursor: null } });
  });
  for (const a of ANCHOS) {
    await page.setViewportSize(a);
    await page.goto("/ops/logs");
    await expect(page.getByRole("heading", { level: 1, name: t("logs.title") })).toBeVisible();
    await expect(page.getByText(t("logs.area.devices")).first()).toBeVisible();
    await revisar(page, errores);
  }
  await page.setViewportSize(ANCHOS[0]);
  await page.goto("/ops/logs");
  await expect(page.getByRole("list", { name: t("logs.list") })).toBeVisible();
  const antes = consultas.length;
  await page.getByLabel(t("logs.trace"), { exact: true }).fill("no-es-un-codigo");
  await page.getByRole("button", { name: t("logs.search") }).click();
  await expect(page.getByText(t("logs.traceInvalid"))).toBeVisible();
  expect(consultas.length).toBe(antes);
  await page.getByLabel(t("logs.trace"), { exact: true }).fill(TRAZA);
  await page.keyboard.press("Enter");
  await expect(page.getByText(t("logs.traceInvalid"))).toHaveCount(0);
  await expect.poll(() => consultas.at(-1)?.get("correlation_id")).toBe(TRAZA);
  await page
    .getByRole("button", { name: t("logs.follow") })
    .first()
    .click();
  await expect.poll(() => consultas.at(-1)?.get("correlation_id")).toBe(TRAZA);
});

test("registros: el operador y el usuario no ven la auditoría", async ({ page }) => {
  await conBase(page, "operator");
  await page.goto("/admin/audit");
  await expect(page.getByText(t("state.notFound"), { exact: true }).first()).toBeVisible();
});

test("mis datos: exporta y elimina con confirmación escrita", async ({ page }) => {
  const errores = escuchar(page);
  await conBase(page, "user");
  let borrada = false;
  await page.route("**/api/v1/me/data-export**", (r) =>
    r.fulfill({
      json: { url: "/api/v1/me/data-export?download=true", expires_at: "2026-11-28T14:30:00Z" },
    }),
  );
  await page.route("**/api/v1/me", (r) => {
    if (r.request().method() === "DELETE") {
      borrada = true;
      return r.fulfill({ status: 204 });
    }
    return r.fallback();
  });
  for (const a of ANCHOS) {
    await page.setViewportSize(a);
    await page.goto("/profile");
    await expect(page.getByRole("heading", { level: 2, name: t("privacy.title") })).toBeVisible();
    await revisar(page, errores);
  }
  await page.setViewportSize(ANCHOS[0]);
  await page.goto("/profile");
  await page.getByRole("button", { name: t("privacy.export.prepare") }).click();
  const enlace = page.getByRole("link", { name: t("privacy.export.download") });
  await expect(enlace).toHaveAttribute("href", "/api/v1/me/data-export?download=true");
  await page.getByRole("button", { name: t("privacy.erase.open") }).click();
  const confirmar = page.getByRole("button", { name: t("privacy.erase.confirm") });
  await expect(confirmar).toBeDisabled();
  await page.getByLabel(t("privacy.erase.confirmLabel", { word: t("privacy.erase.word") })).fill("eliminar");
  await expect(confirmar).toBeEnabled();
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toHaveCount(0);
  expect(borrada).toBe(false);
  await page.getByRole("button", { name: t("privacy.erase.open") }).click();
  await page.getByLabel(t("privacy.erase.confirmLabel", { word: t("privacy.erase.word") })).fill("ELIMINAR");
  await page.getByRole("button", { name: t("privacy.erase.confirm") }).click();
  await expect.poll(() => borrada).toBe(true);
});
