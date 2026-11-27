// Tareas programadas y reportes (LOTE-F3-02): alta, edición, pausa, historial con reintentos, generación y descarga de
// reportes; axe, teclado, 390 px, estados de error y de acceso, y términos vetados.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { ESPACIO_ID, conPanel, conSesion, type Rol } from "./apoyo";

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
  expect(
    axe.violations
      .filter((v) => v.impact === "serious" || v.impact === "critical")
      .map((v) => `${v.id} ${v.nodes.map((n) => n.html.slice(0, 160)).join(" ")}`),
  ).toEqual([]);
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

function escuchar(page: Page) {
  const errores: string[] = [];
  page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
  page.on("pageerror", (e) => errores.push(e.message));
  return errores;
}

const hace = (min: number) => new Date(Date.now() - min * 60_000).toISOString();
const enMin = (min: number) => new Date(Date.now() + min * 60_000).toISOString();

type Tarea = Record<string, unknown> & { scheduled_task_id: string; enabled: boolean; title?: string };
interface Estado {
  tareas: Tarea[];
  cambios: { url: string; metodo: string; cuerpo: Record<string, unknown> }[];
  corridas: Record<string, unknown>[];
}

const T1 = "44444444-0000-4000-8000-000000000001";
const T2 = "44444444-0000-4000-8000-000000000002";
const T3 = "44444444-0000-4000-8000-000000000003";

function estadoInicial(): Estado {
  return {
    tareas: [
      {
        scheduled_task_id: T1,
        scope: "space",
        space_id: ESPACIO_ID,
        kind: "report",
        cron_expr: "0 8 * * 1",
        run_at: null,
        title: "Informe semanal de la cancha",
        timezone: "America/Lima",
        params: { period: "weekly", format: "pdf" },
        enabled: true,
        next_run_at: enMin(2000),
        last_run_at: hace(5000),
      },
      {
        scheduled_task_id: T2,
        scope: "global",
        space_id: null,
        kind: "purge",
        cron_expr: "*/90 3 * * *",
        run_at: null,
        title: "Limpieza nocturna",
        timezone: "America/Lima",
        params: {},
        enabled: false,
        next_run_at: enMin(600),
        last_run_at: null,
      },
      {
        scheduled_task_id: T3,
        scope: "space",
        space_id: ESPACIO_ID,
        kind: "recalc",
        cron_expr: "30 2 * * *",
        run_at: null,
        title: "Recálculo diario",
        timezone: "America/Lima",
        params: {},
        enabled: true,
        next_run_at: enMin(900),
        last_run_at: hace(600),
      },
    ],
    cambios: [],
    corridas: [
      {
        task_run_id: "55555555-0000-4000-8000-000000000001",
        scheduled_for: hace(5000),
        status: "succeeded",
        attempt: 2,
        started_at: hace(4990),
        finished_at: hace(4985),
        error: null,
        retry_at: null,
      },
      {
        task_run_id: "55555555-0000-4000-8000-000000000002",
        scheduled_for: hace(10000),
        status: "failed",
        attempt: 1,
        started_at: hace(9990),
        finished_at: hace(9985),
        error: "fallo interno",
        retry_at: enMin(30),
      },
    ],
  };
}

async function conTareas(page: Page, rol: Rol, s: Estado, listado: "ok" | "403" | "500" = "ok") {
  await conSesion(page, rol);
  await conPanel(page);
  const manejar = async (ruta: Parameters<Parameters<Page["route"]>[1]>[0], base: RegExp) => {
    const req = ruta.request();
    const url = new URL(req.url());
    if (/\/runs$/.test(url.pathname)) return ruta.fulfill({ json: { items: s.corridas, next_cursor: null } });
    if (req.method() === "GET") {
      if (listado === "403") return ruta.fulfill({ status: 403, json: { title: "x" } });
      if (listado === "500") return ruta.fulfill({ status: 500, json: { title: "x" } });
      const filtro = url.searchParams.get("space_id");
      const items = s.tareas.filter((x) => !filtro || x.space_id === filtro);
      return ruta.fulfill({ json: { items, next_cursor: null } });
    }
    const cuerpo = req.postDataJSON() as Record<string, unknown>;
    s.cambios.push({ url: url.pathname, metodo: req.method(), cuerpo });
    const id = base.exec(url.pathname)?.[1];
    if (req.method() === "PATCH" && id) {
      const t = s.tareas.find((x) => x.scheduled_task_id === id);
      Object.assign(t ?? {}, cuerpo);
      return ruta.fulfill({ json: t });
    }
    const nueva = { ...cuerpo, scheduled_task_id: "44444444-0000-4000-8000-0000000000ff", next_run_at: enMin(60) };
    s.tareas.push(nueva as unknown as Tarea);
    return ruta.fulfill({ status: 201, json: nueva });
  };
  await page.route("**/api/v1/scheduled-tasks**", (r) => manejar(r, /scheduled-tasks\/([^/]+)$/));
  await page.route("**/api/v1/spaces/*/scheduled-tasks**", (r) => manejar(r, /scheduled-tasks\/([^/]+)$/));
  await page.route("**/api/v1/scheduled-tasks/*/runs**", (r) => manejar(r, /x^/));
}

test("el administrador ve todas las tareas, pausa una, edita otra y revisa el historial con su reintento", async ({
  page,
}) => {
  const errores = escuchar(page);
  const s = estadoInicial();
  await conTareas(page, "admin", s);
  await page.goto("/ops/tasks");
  await expect(page.getByRole("heading", { name: "Tareas programadas", level: 1 })).toBeVisible();
  const tabla = page.getByRole("table", { name: "Tareas programadas" });
  await expect(tabla.getByRole("row")).toHaveCount(4);
  await expect(tabla.getByText("Cada lunes a las 08:00")).toBeVisible();
  await expect(tabla.getByText("A medida")).toBeVisible();
  await expect(tabla.getByText("Toda la plataforma")).toBeVisible();
  await expect(tabla.getByText("En pausa")).toBeVisible();
  await revisar(page, errores);

  await page.getByRole("switch", { name: "Activar o pausar la tarea «Informe semanal de la cancha»" }).click();
  await expect(page.getByText("Tarea en pausa.")).toBeVisible();
  expect(s.cambios.at(-1)).toMatchObject({ metodo: "PATCH", cuerpo: { enabled: false } });
  expect(s.cambios.at(-1)?.url).toContain(`/api/v1/scheduled-tasks/${T1}`);

  await page.getByRole("button", { name: "Editar «Informe semanal de la cancha»" }).click();
  const form = page.getByRole("form", { name: "Editar tarea" });
  await expect(form.getByLabel("Qué hará")).toBeDisabled();
  await form.getByLabel("Nombre").fill("Informe de los lunes");
  await form.getByLabel("Cada cuánto").selectOption("daily");
  await form.getByLabel("Hora").fill("09:30");
  await form.getByRole("button", { name: "Guardar" }).click();
  await expect(page.getByText("Tarea guardada.")).toBeVisible();
  expect(s.cambios.at(-1)?.cuerpo).toMatchObject({
    title: "Informe de los lunes",
    cron_expr: "30 9 * * *",
    run_at: null,
    kind: "report",
  });

  await page.getByRole("button", { name: "Ver historial de «Limpieza nocturna»" }).click();
  const historial = page.getByRole("region", { name: "Historial de «Limpieza nocturna»" });
  await expect(historial.getByText("Hecha")).toBeVisible();
  await expect(historial.getByText("No se pudo")).toBeVisible();
  await expect(historial.getByText(/Se reintenta el/)).toBeVisible();
  await expect(historial.getByText("fallo interno")).toHaveCount(0);
  await revisar(page, errores);
});

test("el administrador programa una tarea de plataforma y otra de un espacio", async ({ page }) => {
  const errores = escuchar(page);
  const s = estadoInicial();
  await conTareas(page, "admin", s);
  await page.goto("/ops/tasks");
  await page.getByRole("button", { name: "Programar tarea" }).click();
  const form = page.getByRole("form", { name: "Programar tarea" });
  await form.getByRole("button", { name: "Guardar" }).click();
  await expect(form.getByText("Escribe un nombre de 1 a 80 caracteres.")).toBeVisible();

  await form.getByLabel("Qué hará").selectOption("purge");
  await expect(form.getByText("Este tipo de tarea es de toda la plataforma.")).toBeVisible();
  await form.getByLabel("Nombre").fill("Limpieza del domingo");
  await form.getByLabel("Cada cuánto").selectOption("weekly");
  await form.getByLabel("Día de la semana").selectOption("0");
  await form.getByRole("button", { name: "Guardar" }).click();
  await expect(page.getByText("Tarea guardada.")).toBeVisible();
  expect(s.cambios.at(-1)).toMatchObject({
    metodo: "POST",
    url: "/api/v1/scheduled-tasks",
    cuerpo: { scope: "global", space_id: null, kind: "purge", cron_expr: "0 8 * * 0", timezone: "America/Lima" },
  });

  await page.getByRole("button", { name: "Programar tarea" }).click();
  const otra = page.getByRole("form", { name: "Programar tarea" });
  await otra.getByLabel("Nombre").fill("Informe mensual");
  await otra.getByLabel("Cada cuánto").selectOption("monthly");
  await otra.getByLabel("Periodo del informe").selectOption("monthly");
  await otra.getByLabel("Formato").selectOption("xlsx");
  await otra.getByRole("button", { name: "Guardar" }).click();
  await expect(page.getByText("Tarea guardada.")).toBeVisible();
  expect(s.cambios.at(-1)?.cuerpo).toMatchObject({
    scope: "space",
    space_id: ESPACIO_ID,
    kind: "report",
    cron_expr: "0 8 1 * *",
    params: { period: "monthly", format: "xlsx" },
  });
  await revisar(page, errores);
});

test("el operador trabaja en su espacio: solo cuatro tipos y sin tocar las tareas de plataforma", async ({ page }) => {
  const errores = escuchar(page);
  const s = estadoInicial();
  await conTareas(page, "operator", s);
  await page.goto("/ops/tasks");
  const tabla = page.getByRole("table", { name: "Tareas programadas" });
  await expect(tabla.getByText("Informe semanal de la cancha")).toBeVisible();
  await expect(page.getByRole("button", { name: "Editar «Recálculo diario»" })).toHaveCount(0);
  await expect(page.getByRole("switch", { name: /Recálculo diario/ })).toBeDisabled();

  await page.getByRole("button", { name: "Pausar" }).count();
  await page.getByRole("switch", { name: /Informe semanal/ }).click();
  expect(s.cambios.at(-1)?.url).toBe(`/api/v1/spaces/${ESPACIO_ID}/scheduled-tasks/${T1}`);

  await page.getByRole("button", { name: "Programar tarea" }).click();
  const form = page.getByRole("form", { name: "Programar tarea" });
  const opciones = await form.getByLabel("Qué hará").locator("option").allTextContents();
  expect(opciones).toEqual(["Informe de un espacio", "Boletín semanal", "Aviso a las personas", "Orden a un nodo"]);
  await form.getByLabel("Nombre").fill("Boletín del viernes");
  await form.getByLabel("Qué hará").selectOption("bulletin");
  await form.getByLabel("Cada cuánto").selectOption("weekly");
  await form.getByLabel("Día de la semana").selectOption("5");
  await form.getByRole("button", { name: "Guardar" }).click();
  await expect(page.getByText("Tarea guardada.")).toBeVisible();
  expect(s.cambios.at(-1)).toMatchObject({
    url: `/api/v1/spaces/${ESPACIO_ID}/scheduled-tasks`,
    cuerpo: { scope: "space", space_id: ESPACIO_ID, kind: "bulletin", cron_expr: "0 8 * * 5" },
  });
  await revisar(page, errores);
});

test("la lista de tareas muestra el error con reintento y el acceso denegado sin reintento", async ({ page }) => {
  const errores = escuchar(page);
  await conTareas(page, "admin", estadoInicial(), "500");
  await page.goto("/ops/tasks");
  await expect(page.getByRole("heading", { name: "No pudimos cargar las tareas" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Reintentar" })).toBeVisible();
  await revisar(
    page,
    errores.filter((e) => !e.includes("500")),
  );

  const otra = await page.context().newPage();
  const e2 = escuchar(otra);
  await conTareas(otra, "admin", estadoInicial(), "403");
  await otra.goto("/ops/tasks");
  await expect(otra.getByRole("heading", { name: "No puedes ver estas tareas" })).toBeVisible();
  await expect(otra.getByRole("button", { name: "Reintentar" })).toHaveCount(0);
  await revisar(
    otra,
    e2.filter((e) => !e.includes("403")),
  );
});

test("sin tareas se ve el estado vacío y la vista cabe en 390 px", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const errores = escuchar(page);
  const s = estadoInicial();
  await conTareas(page, "admin", s);
  await page.goto("/ops/tasks");
  await expect(page.getByRole("table", { name: "Tareas programadas" })).toBeVisible();
  await revisar(page, errores);
  await page.getByRole("button", { name: "Programar tarea" }).click();
  await expect(page.getByRole("form", { name: "Programar tarea" })).toBeVisible();
  await page.waitForTimeout(500); // la entrada del panel termina su opacidad antes de medir el contraste
  await revisar(page, errores);
  s.tareas.length = 0;
  await page.reload();
  await expect(page.getByRole("heading", { name: "Todavía no hay tareas programadas" })).toBeVisible();
  await revisar(page, errores);
});

interface EstadoReportes {
  reportes: Record<string, unknown>[];
  pedidos: Record<string, unknown>[];
  descargas: string[];
}

const R1 = "66666666-0000-4000-8000-000000000001";
const R2 = "66666666-0000-4000-8000-000000000002";
const R3 = "66666666-0000-4000-8000-000000000003";

function reportesIniciales(): EstadoReportes {
  const base = { period_start: "2026-11-01", period_end: "2026-11-07", format: "pdf", kind: "weekly" };
  return {
    reportes: [
      { ...base, report_id: R1, status: "ready", created_at: hace(300), finished_at: hace(298) },
      { ...base, report_id: R2, format: "xlsx", status: "running", created_at: hace(2), finished_at: null },
      { ...base, report_id: R3, kind: "daily", period_end: "2026-11-01", status: "failed", created_at: hace(900) },
    ],
    pedidos: [],
    descargas: [],
  };
}

async function conReportes(page: Page, rol: Rol, s: EstadoReportes, listado: "ok" | "403" | "500" = "ok") {
  await conSesion(page, rol);
  await conPanel(page);
  await page.route("**/files/reporte.pdf", (r) => r.fulfill({ contentType: "application/pdf", body: "%PDF-1.4" }));
  await page.route("**/api/v1/spaces/*/reports**", async (ruta) => {
    const req = ruta.request();
    const url = new URL(req.url());
    const descarga = /\/reports\/([^/]+)\/download$/.exec(url.pathname);
    if (descarga) {
      s.descargas.push(descarga[1]);
      if (descarga[1] !== R1) return ruta.fulfill({ status: 409, json: { title: "x" } });
      return ruta.fulfill({ json: { url: `${new URL(page.url()).origin}/files/reporte.pdf`, expires_at: enMin(15) } });
    }
    if (req.method() === "POST") {
      const cuerpo = req.postDataJSON() as Record<string, unknown>;
      s.pedidos.push(cuerpo);
      const nuevo = {
        ...cuerpo,
        report_id: "66666666-0000-4000-8000-0000000000ff",
        status: "queued",
        created_at: hace(0),
      };
      s.reportes.unshift(nuevo);
      return ruta.fulfill({ status: 202, json: nuevo });
    }
    if (listado === "403") return ruta.fulfill({ status: 403, json: { title: "x" } });
    if (listado === "500") return ruta.fulfill({ status: 500, json: { title: "x" } });
    return ruta.fulfill({ json: { items: s.reportes, next_cursor: null } });
  });
}

test("el operador genera un reporte con secciones elegidas y descarga uno listo", async ({ page }) => {
  const errores = escuchar(page);
  const s = reportesIniciales();
  await conReportes(page, "operator", s);
  await page.goto("/ops/reports");
  await expect(page.getByRole("heading", { name: "Reportes", level: 1 })).toBeVisible();
  const tabla = page.getByRole("table", { name: "Reportes del espacio" });
  await expect(tabla.getByText("Listo")).toBeVisible();
  await expect(tabla.getByText("Generándose")).toBeVisible();
  await expect(tabla.getByText("No se pudo generar")).toBeVisible();
  await revisar(page, errores);

  const form = page.getByRole("form", { name: "Generar un reporte" });
  await form.getByLabel("Formato").selectOption("xlsx");
  await form.getByLabel("Ocupación").uncheck();
  await form.getByLabel("Alertas").uncheck();
  await form.getByRole("button", { name: "Generar reporte" }).click();
  await expect(page.getByText("Pedido recibido.")).toBeVisible();
  expect(s.pedidos[0]).toMatchObject({
    kind: "weekly",
    format: "xlsx",
    sections: ["summary", "environment", "booking", "data_quality"],
  });
  await expect(tabla.getByText("En cola")).toBeVisible();

  const popup = page.waitForEvent("popup");
  await page.getByRole("button", { name: /Descargar el reporte de .* en PDF/ }).click();
  const nueva = await popup;
  await expect(page.getByText("La descarga se abrió en otra pestaña.")).toBeVisible();
  expect(s.descargas).toEqual([R1]);
  await nueva.close();

  await form.getByLabel("Periodo").selectOption("custom");
  await form.getByLabel("Hasta").fill("2020-01-01");
  await form.getByLabel("Desde").fill("2020-02-01");
  await form.getByRole("button", { name: "Generar reporte" }).click();
  await expect(form.getByText("La fecha final no puede ser anterior a la inicial.")).toBeVisible();
  expect(s.pedidos).toHaveLength(1);
  await revisar(page, errores);
});

test("sin reportes, con error y sin permiso la vista lo dice; en 390 px no se desborda", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const errores = escuchar(page);
  const vacio = reportesIniciales();
  vacio.reportes = [];
  await conReportes(page, "admin", vacio);
  await page.goto("/ops/reports");
  await expect(page.getByRole("heading", { name: "Todavía no hay reportes" })).toBeVisible();
  await revisar(page, errores);

  const otra = await page.context().newPage();
  const e2 = escuchar(otra);
  await conReportes(otra, "admin", reportesIniciales(), "500");
  await otra.goto("/ops/reports");
  await expect(otra.getByRole("heading", { name: "No pudimos cargar los reportes" })).toBeVisible();
  await revisar(
    otra,
    e2.filter((e) => !e.includes("500")),
  );

  const tercera = await page.context().newPage();
  const e3 = escuchar(tercera);
  await conReportes(tercera, "operator", reportesIniciales(), "403");
  await tercera.goto("/ops/reports");
  await expect(tercera.getByRole("heading", { name: "No puedes ver los reportes de este espacio" })).toBeVisible();
  await revisar(
    tercera,
    e3.filter((e) => !e.includes("403")),
  );
});

test("un usuario no ve «Reportes» ni «Tareas» en el menú y se le niega la ruta", async ({ page }) => {
  await conSesion(page, "user");
  await conPanel(page);
  await page.goto("/ops/reports");
  await expect(page.getByRole("heading", { name: "No encontramos esta página" })).toBeVisible();
  await expect(page.getByRole("navigation").getByRole("link", { name: "Reportes", exact: true })).toHaveCount(0);
  await page.goto("/ops/tasks");
  await expect(page.getByRole("heading", { name: "No encontramos esta página" })).toBeVisible();
});
