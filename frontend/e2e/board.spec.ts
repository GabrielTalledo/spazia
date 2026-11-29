// Tareas e incidencias (LOTE-F5-06): alerta, tarea, lista, cierre y reporte de una persona; arrastre por teclado,
// axe, 390 px y términos vetados.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { boardMessages } from "../src/i18n/es/board";
import { alertasDeEjemplo, conPanel, conSesion, ESPACIO_ID, ESPACIO_SLUG } from "./apoyo";

registerMessages(boardMessages);

const vetados = readFileSync(join(process.cwd(), "..", "tools", "policy", "ui-terms.txt"), "utf8")
  .split(/\r?\n/)
  .filter((l) => l.trim() && !l.startsWith("#"))
  .map((l) => l.split("|").slice(1).join("|"))
  .map((p) => new RegExp(p.replace(/\(\?-i:/g, "(?:"), p.includes("(?-i:") ? "" : "i"));

async function revisar(page: Page, errores: string[]) {
  // Las entradas con fundido terminan antes de medir el contraste.
  await page.waitForFunction(() => document.getAnimations().every((a) => a.playState !== "running"));
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  const medidas = await page.evaluate(() => ({
    horizontal: document.documentElement.scrollWidth - window.innerWidth,
    texto: document.body.innerText,
  }));
  expect(medidas.horizontal).toBeLessThanOrEqual(0);
  expect(vetados.filter((re) => re.test(medidas.texto)).map(String)).toEqual([]);
  expect(medidas.texto).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-/i);
  expect(errores).toEqual([]);
}

function escuchar(page: Page) {
  const errores: string[] = [];
  // El rechazo 422 y 429 esperado deja una línea de red en la consola: no es un fallo de la vista.
  // El bloqueo de desplazamiento de las hojas de Radix inyecta un estilo que la política `style-src 'self'` rechaza (también
  // en los diálogos ya existentes). Solo se descarta ese estilo, por su huella; cualquier otra infracción sigue fallando.
  const bloqueoDeHoja = "sha256-nzTgYzXYDNe6BAHiiI7NNlfK8n/auuOAhh2t92YvuXo=";
  page.on("console", (m) => {
    if (m.type() !== "error" || /status of (422|429)/.test(m.text()) || m.text().includes(bloqueoDeHoja)) return;
    errores.push(m.text());
  });
  page.on("pageerror", (e) => errores.push(e.message));
  return errores;
}

async function captura(page: Page, nombre: string) {
  if (process.env.CAPTURAS) await page.screenshot({ path: join(process.env.CAPTURAS, `${nombre}.png`), scale: "css" });
}

const TAREA = "00000000-0000-4000-8000-0000000000c1";
const TITULO = "Revisar la zona de juegos";
const PERSONA = { app_user_id: "00000000-0000-4000-8000-000000000001", display_name: "Ana Quispe" };
const HISTORIA = {
  event_id: "00000000-0000-4000-8000-0000000000c3",
  kind: "status_changed",
  actor: PERSONA,
  from: "todo",
  to: "in_progress",
  created_at: "2026-03-01T15:00:00Z",
};

/** Núcleo mínimo en memoria: una tarea con un punto de verificación, creada desde la alerta. */
async function conTareas(page: Page, inicial: boolean) {
  const estado = { existe: inicial, status: "todo", done: false, alerta: "" };
  const tarea = () => ({
    work_item_id: TAREA,
    title: TITULO,
    description: "Verificar el estado antes del fin de semana.",
    status: estado.status,
    priority: "high",
    due_on: "2020-01-15",
    assignee: PERSONA,
    assignee_id: PERSONA.app_user_id,
    origin: "alert",
    alert: estado.alerta ? { alert_id: estado.alerta, title: "Temperatura alta", status: "open" } : null,
    incident: null,
    checks_total: 1,
    checks_done: estado.done ? 1 : 0,
  });
  // Campo «Activo» del formulario de tarea (LOTE-F5-07): el espacio aún no tiene activos registrados.
  await page.route(/\/spaces\/[^/]+\/assets(\?|$)/, (r) => r.fulfill({ json: { items: [], next_cursor: null } }));
  await page.route(/\/api\/v1\/work-items(\?|$)/, (r) =>
    r.fulfill({ json: { items: estado.existe ? [tarea()] : [], next_cursor: null } }),
  );
  await page.route(/\/alerts\/[^/]+\/work-items$/, (r) => {
    estado.alerta = r.request().url().split("/alerts/")[1].split("/")[0];
    if (r.request().method() === "POST") {
      estado.existe = true;
      return r.fulfill({ status: 201, json: tarea() });
    }
    return r.fulfill({ json: estado.existe ? [{ work_item_id: TAREA, title: TITULO, status: estado.status }] : [] });
  });
  await page.route(new RegExp(`/spaces/[^/]+/work-items/${TAREA}`), (r) => {
    const req = r.request();
    const camino = new URL(req.url()).pathname.split(TAREA)[1];
    const punto = {
      check_id: "00000000-0000-4000-8000-0000000000c2",
      label: "Probar los anclajes",
      done: estado.done,
      position: 1,
    };
    if (camino.startsWith("/checks")) {
      if (req.method() !== "PATCH") return r.fulfill({ json: [punto] });
      estado.done = (req.postDataJSON() as { done: boolean }).done;
      return r.fulfill({ json: { ...punto, done: estado.done } });
    }
    if (camino === "/comments") return r.fulfill({ json: { items: [], next_cursor: null } });
    if (camino === "/events") return r.fulfill({ json: { items: [HISTORIA], next_cursor: null } });
    if (req.method() === "PATCH") {
      const { status } = req.postDataJSON() as { status: string };
      if (status === "done" && !estado.done)
        return r.fulfill({ status: 422, json: { status: 422, title: "Unprocessable" } });
      estado.status = status;
    }
    return r.fulfill({ json: tarea() });
  });
}

const columna = (page: Page, clave: Parameters<typeof t>[0]) => page.getByRole("region", { name: t(clave) });

test("de la alerta a la tarea, la lista y el cierre", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  const errores = escuchar(page);
  const alertas = alertasDeEjemplo();
  await conSesion(page, "operator");
  await conPanel(page, { alertas });
  await conTareas(page, false);
  await page.goto(`/ops/alerts?space=${ESPACIO_SLUG}&alert=${alertas[0].alert_id}`);

  await page.getByRole("button", { name: t("board.alert.create") }).click();
  await page.getByRole("button", { name: t("board.alert.create") }).click();
  const enlace = page.getByRole("link", { name: t("board.alert.open", { title: TITULO }) });
  await expect(enlace).toBeVisible();
  await enlace.scrollIntoViewIfNeeded();
  await captura(page, "alerta-tarea-1280");
  await enlace.click();

  const ficha = page.getByRole("dialog");
  await expect(ficha.getByText("Probar los anclajes")).toBeVisible();
  await revisar(page, errores);
  await captura(page, "ficha-1280");

  // El cierre se rechaza con puntos pendientes y dice cuántos faltan.
  await ficha.getByLabel(t("board.detail.status")).selectOption("done");
  await expect(ficha.getByRole("alert")).toHaveText(t("board.problem.checks.one"));
  await ficha.getByRole("checkbox", { name: "Probar los anclajes" }).click();
  await expect(ficha.getByText(t("board.checks", { done: 1, total: 1 }))).toBeVisible();
  await ficha.getByLabel(t("board.detail.status")).selectOption("done");
  await expect(ficha.getByText(t("board.checks.locked"))).toBeVisible();
  await ficha.getByRole("tab", { name: t("board.tabs.history") }).click();
  await expect(ficha.getByText(t("board.history.status"))).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(columna(page, "board.status.done").getByText(TITULO)).toBeVisible();
});

test("tablero: mover con teclado y puntero, y rechazo que vuelve a su columna", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  const errores = escuchar(page);
  await conSesion(page, "operator");
  await conPanel(page);
  await conTareas(page, true);
  await page.goto("/ops/board");
  const tarjeta = page.getByRole("button", { name: t("board.card.open", { title: TITULO }) });
  await expect(columna(page, "board.status.todo").getByRole("listitem")).toHaveCount(1);
  await revisar(page, errores);
  await captura(page, "tablero-1280");

  await tarjeta.press("Alt+ArrowRight");
  await expect(columna(page, "board.status.inProgress").getByRole("listitem")).toHaveCount(1);
  await expect(tarjeta).toBeFocused();
  await tarjeta.press("Alt+ArrowRight");
  await expect(page.getByRole("alert")).toHaveText(t("board.problem.checks.one"));
  await expect(columna(page, "board.status.inProgress").getByRole("listitem")).toHaveCount(1);

  await columna(page, "board.status.inProgress").getByRole("listitem").dragTo(columna(page, "board.status.todo"));
  await expect(columna(page, "board.status.todo").getByRole("listitem")).toHaveCount(1);

  await page.getByRole("button", { name: t("board.new") }).click();
  await page.getByRole("button", { name: t("board.form.create") }).click();
  await expect(page.getByLabel(t("board.form.name"))).toBeFocused();
  await revisar(page, errores);

  await page.keyboard.press("Escape");
  await page.setViewportSize({ width: 390, height: 800 });
  await revisar(page, errores);
  await captura(page, "tablero-390");
});

test("una persona reporta una incidencia a 390 px y ve su estado", async ({ page }) => {
  const errores = escuchar(page);
  const propias: object[] = [];
  let cupo = 1;
  await conSesion(page, "user");
  await conPanel(page);
  await page.route("**/api/v1/me/incidents**", (r) => r.fulfill({ json: { items: propias, next_cursor: null } }));
  await page.route("**/api/v1/spaces/*/incidents", (r) => {
    if (cupo-- <= 0) return r.fulfill({ status: 429, json: { status: 429, title: "Too Many Requests" } });
    const nueva = {
      ...(r.request().postDataJSON() as object),
      incident_id: "00000000-0000-4000-8000-0000000000d1",
      space_id: ESPACIO_ID,
      status: "open",
      created_at: new Date().toISOString(),
      updated_at: new Date().toISOString(),
    };
    propias.push(nueva);
    return r.fulfill({ status: 201, json: nueva });
  });
  await page.goto("/ops/incidents");
  await expect(page.getByRole("heading", { level: 1, name: t("incident.title") })).toBeVisible();
  await expect(page.getByRole("tab")).toHaveCount(0);

  const texto = page.getByLabel(t("incident.form.description"));
  await page.getByRole("button", { name: t("incident.form.send") }).click();
  await expect(texto).toBeFocused();
  await expect(page.getByText(t("incident.form.descriptionError"))).toBeVisible();
  await texto.fill("El aro de la zona norte está suelto.");
  await page.getByRole("button", { name: t("incident.form.send") }).click();
  await expect(page.getByText(t("incident.form.sent"))).toBeVisible();
  await expect(page.getByText(t("incident.status.open"))).toBeVisible();
  await revisar(page, errores);
  await captura(page, "reporte-390");

  await texto.fill("Otra incidencia del mismo día.");
  await page.getByRole("button", { name: t("incident.form.send") }).click();
  await expect(page.getByRole("alert")).toHaveText(t("incident.form.quota"));
});

test("el equipo atiende una incidencia desde la bandeja", async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 800 });
  const errores = escuchar(page);
  const incidencia: Record<string, unknown> = {
    incident_id: "00000000-0000-4000-8000-0000000000d2",
    space_id: ESPACIO_ID,
    category: "cleanliness",
    description: "Hay residuos junto a las bancas.",
    status: "open",
    created_at: "2026-03-01T15:00:00Z",
    updated_at: "2026-03-01T15:00:00Z",
    reporter: { display_name: "Rosa Díaz" },
    work_item: null,
  };
  await conSesion(page, "operator");
  await conPanel(page);
  await page.route(/\/spaces\/[^/]+\/incidents(\?|\/|$)/, (r) => {
    const req = r.request();
    if (req.method() === "PATCH") Object.assign(incidencia, req.postDataJSON() as object);
    if (/incidents\/[^/?]+/.test(req.url())) return r.fulfill({ json: incidencia });
    return r.fulfill({ json: { items: [incidencia], next_cursor: null } });
  });
  await page.goto("/ops/incidents");
  await page.getByRole("button", { name: /residuos/ }).click();
  await expect(page.getByText("Rosa Díaz")).toBeVisible();
  await revisar(page, errores);
  await captura(page, "bandeja-1280");
  await page.getByLabel(t("incident.detail.newStatus")).selectOption("resolved");
  await page.getByLabel(t("incident.detail.note")).fill("Se limpió la zona.");
  await page.getByRole("button", { name: t("incident.detail.apply") }).click();
  await expect(page.getByText(t("incident.detail.final"))).toBeVisible();
});
