// Asistente (LOTE-F4-02, FE-74, FE-84, FE-85): conversación en flujo con rótulo y aviso del proveedor, cupo, tope
// alcanzado y modo sin IA con consultas guiadas, fallo con espera y borrado; axe, teclado, 390/1366 px y vetados.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { assistantMessages } from "../src/i18n/es/assistant";
import { ESPACIO_ID, conPanel, conSesion, type Rol } from "./apoyo";

registerMessages(assistantMessages);

const CAPTURAS = process.env.CAPTURAS;
const CONVERSACION = "00000000-0000-4000-8000-00000000c001";
const MENSAJE = "00000000-0000-4000-8000-00000000c002";
const AHORA = new Date().toISOString();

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
  await page.waitForTimeout(250); // Las entradas de 150 ms terminan antes de medir el contraste.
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
  expect(medidas.texto).not.toMatch(/temp_c|summarize_variable|00000000-0000/);
  expect(errores).toEqual([]);
}

async function capturar(page: Page, nombre: string) {
  if (CAPTURAS) await page.screenshot({ path: join(CAPTURAS, `${nombre}.png`), scale: "css" });
}

const resumen = {
  result_id: "r1",
  tool: "summarize_variable",
  generated_at: AHORA,
  data: { variable: "temp_c", mean: 24.6, min: 19.2, max: 29.8, p50: 24.4, p90: 28.1, p95: 28.9, n: 1440 },
};

const grafico = {
  chart_type: "line",
  x_kind: "time",
  title: "Temperatura por hora",
  y_label: "Temperatura",
  y_unit: "°C",
  result_ids: ["r1"],
  series: [
    {
      name: "Temperatura",
      points: Array.from({ length: 12 }, (_, i) => [
        new Date(Date.parse("2026-11-27T12:00:00Z") + i * 3_600_000).toISOString(),
        20 + (i % 6),
      ]),
    },
  ],
};

const respuesta = "La temperatura promedio de hoy fue de 24.6 °C.\n\n- Máxima: 29.8 °C\n- Mínima: 19.2 °C";

const flujo = [
  ["tool.call", { tool: "summarize_variable" }],
  ["tool.result", resumen],
  ["message.delta", { text: respuesta }],
  ["message.done", { message_id: MENSAJE, questions_remaining: 3 }],
]
  .map(([nombre, datos]) => `event: ${nombre as string}\ndata: ${JSON.stringify(datos)}\n\n`)
  .join("");

const cupo = {
  mode: "ai",
  reason: null as string | null,
  role: "user" as Rol,
  questions_limit: 5,
  questions_used: 1,
  questions_remaining: 4,
  resets_at: "2026-11-29T05:00:00Z",
};

interface Opciones {
  rol?: Rol;
  cupo?: Partial<typeof cupo> & Record<string, unknown>;
  rechazo?: boolean;
  conversaciones?: number;
}

async function conAsistente(page: Page, op: Opciones = {}) {
  const rol = op.rol ?? "user";
  await conSesion(page, rol);
  await conPanel(page);
  const estado = { enviadas: [] as string[], borradas: 0, consultas: [] as Record<string, unknown>[] };
  let lista = Array.from({ length: op.conversaciones ?? 0 }, (_, i) => ({
    conversation_id: `00000000-0000-4000-8000-00000000d00${i}`,
    title: `Consulta sobre horarios ${i + 1}`,
    created_at: AHORA,
  }));
  let guardada = false;
  await page.route("**/api/v1/assistant/**", async (ruta) => {
    const url = new URL(ruta.request().url());
    const camino = url.pathname.replace("/api/v1/assistant", "");
    const metodo = ruta.request().method();
    if (camino === "/quota") {
      const usado = guardada ? { questions_used: 2, questions_remaining: 3 } : {};
      return ruta.fulfill({ json: { ...cupo, role: rol, ...usado, ...op.cupo } });
    }
    if (camino === "/proposed-actions") return ruta.fulfill({ json: { items: [], next_cursor: null } });
    if (camino === "/guided-queries")
      return ruta.fulfill({
        json: {
          items: [
            {
              guided_query_key: "summary",
              label: "Resumen de una variable",
              description: "Promedio, mínimo y máximo entre dos fechas.",
              chartable: true,
              params: ["space_id", "from", "to", "variable"].map((name) => ({ name, required: true })),
            },
            {
              guided_query_key: "availability",
              label: "Disponibilidad de un día",
              description: "Franjas libres y ocupadas.",
              chartable: false,
              params: ["space_id", "date"].map((name) => ({ name, required: true })),
            },
          ],
        },
      });
    if (camino === "/guided-queries/summary") {
      estado.consultas.push(ruta.request().postDataJSON() as Record<string, unknown>);
      return ruta.fulfill({ json: { result: resumen, chart: grafico } });
    }
    if (camino === "/conversations" && metodo === "GET")
      return ruta.fulfill({ json: { items: lista, next_cursor: null } });
    if (camino === "/conversations") {
      const nueva = { conversation_id: CONVERSACION, title: null, created_at: AHORA, space_id: ESPACIO_ID };
      return ruta.fulfill({ status: 201, json: nueva });
    }
    if (camino.endsWith("/messages")) {
      const { content } = ruta.request().postDataJSON() as { content: string };
      estado.enviadas.push(content);
      if (op.rechazo)
        return ruta.fulfill({
          status: 429,
          headers: { "Retry-After": "30" },
          json: { title: "x", status: 429, code: "rate_limited" },
        });
      guardada = true;
      return ruta.fulfill({ status: 200, contentType: "text/event-stream", body: flujo });
    }
    if (metodo === "DELETE") {
      estado.borradas++;
      lista = lista.filter((c) => !camino.endsWith(c.conversation_id));
      return ruta.fulfill({ status: 204, body: "" });
    }
    const mensajes = guardada
      ? [
          { role: "user", content: estado.enviadas[0], created_at: AHORA },
          { message_id: MENSAJE, role: "assistant", content: respuesta, tool_results: [resumen], created_at: AHORA },
        ]
      : [];
    return ruta.fulfill({ json: { conversation_id: CONVERSACION, created_at: AHORA, messages: mensajes } });
  });
  return estado;
}

const titulo = (page: Page) => page.getByRole("heading", { level: 1, name: t("assistant.title") });

for (const medida of [
  { width: 390, height: 800 },
  { width: 1366, height: 768 },
]) {
  test(`conversa con rótulo, aviso y cupo a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    const estado = await conAsistente(page);
    await page.goto("/assistant");
    await expect(titulo(page)).toBeVisible();
    await expect(page.getByText(t("assistant.quota.remaining", { n: 4, limit: 5 }))).toBeVisible();
    await expect(page.getByText(t("assistant.provider"), { exact: false })).toBeVisible();
    await expect(page.getByText(t("assistant.welcome.title"))).toBeVisible();
    await revisar(page, errores);
    await capturar(page, `asistente-inicio-${medida.width}`);

    const caja = page.getByRole("textbox", { name: t("assistant.composer.label") });
    await caja.focus();
    await page.keyboard.type("¿Qué temperatura hubo hoy?");
    await page.keyboard.press("Shift+Enter");
    expect(estado.enviadas).toEqual([]);
    await page.keyboard.press("Enter");

    const hilo = page.getByRole("log", { name: t("assistant.chat.log") });
    await expect(hilo.getByText("La temperatura promedio de hoy fue de 24.6 °C.")).toBeVisible();
    await expect(hilo.getByText(t("assistant.generated"))).toBeVisible();
    await expect(hilo.getByText(t("assistant.data.title"))).toBeVisible();
    await expect(page.getByText(t("assistant.quota.remaining", { n: 3, limit: 5 }))).toBeVisible();
    expect(estado.enviadas).toEqual(["¿Qué temperatura hubo hoy?"]);
    await hilo.getByText(t("assistant.tool.summary")).click();
    await revisar(page, errores);
    await capturar(page, `asistente-respuesta-${medida.width}`);
    if (CAPTURAS) {
      await page.emulateMedia({ colorScheme: "dark" });
      await revisar(page, errores);
      await capturar(page, `asistente-oscuro-${medida.width}`);
    }
  });

  test(`al llegar al tope ofrece consultas guiadas a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    await page.emulateMedia({ colorScheme: "dark" });
    const errores = escuchar(page);
    const estado = await conAsistente(page, {
      cupo: { mode: "no_ai", reason: "quota_exhausted", questions_used: 5, questions_remaining: 0 },
    });
    await page.goto("/assistant");
    await expect(page.getByRole("heading", { name: t("assistant.mode.blockedTitle") })).toBeVisible();
    await expect(page.getByText(t("assistant.quota.exhausted", { limit: 5 }))).toBeVisible();
    await expect(page.getByRole("textbox", { name: t("assistant.composer.label") })).toHaveCount(0);
    const consultar = page.getByRole("button", { name: t("assistant.guided.run"), exact: true });
    await consultar.focus();
    await page.keyboard.press("Enter");
    await expect(page.getByRole("heading", { name: t("assistant.guided.result") })).toBeVisible();
    await expect(page.getByText("Temperatura por hora").first()).toBeVisible();
    expect(estado.consultas[0]).toMatchObject({ space_id: ESPACIO_ID, variable: expect.any(String) });
    expect(estado.enviadas).toEqual([]);
    await revisar(page, errores);
    await capturar(page, `asistente-tope-${medida.width}`);
  });
}

test("sin IA explica el motivo y valida las fechas de la consulta", async ({ page }) => {
  const errores = escuchar(page);
  const estado = await conAsistente(page, { cupo: { mode: "no_ai", reason: "ai_disabled" } });
  await page.goto("/assistant");
  await expect(page.getByRole("heading", { name: t("assistant.mode.title") })).toBeVisible();
  await expect(page.getByText(t("assistant.reason.aiDisabled"))).toBeVisible();
  await page.getByLabel(t("assistant.guided.from")).fill("");
  await page.getByRole("button", { name: t("assistant.guided.run"), exact: true }).click();
  await expect(page.getByText(t("assistant.guided.required"))).toBeVisible();
  expect(estado.consultas).toEqual([]);
  await revisar(page, errores);
  await capturar(page, "asistente-sin-ia-390");
});

test("operación ve su presupuesto y el aviso desde el 80 %", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const errores = escuchar(page);
  await conAsistente(page, {
    rol: "operator",
    cupo: { daily_budget_usd: 1, daily_spent_usd: 0.85, monthly_budget_usd: 10, monthly_spent_usd: 2 },
  });
  await page.goto("/assistant");
  await expect(page.getByText(t("assistant.budget.near"))).toBeVisible();
  await expect(page.getByRole("meter", { name: t("assistant.budget.day") })).toHaveAttribute("aria-valuenow", "85");
  await revisar(page, errores);
  await capturar(page, "asistente-operacion-1366");
});

test("un rechazo por ritmo muestra la espera y no deja reintentar antes", async ({ page }) => {
  await conAsistente(page, { rechazo: true });
  await page.goto("/assistant");
  await page.getByRole("button", { name: t("assistant.suggest.now") }).click();
  const aviso = page.getByRole("alert").filter({ hasText: t("assistant.failure.title") });
  await expect(aviso.getByText(t("assistant.failure.rate"))).toBeVisible();
  await expect(aviso.getByRole("button", { name: t("assistant.failure.retry") })).toBeDisabled();
});

test("borra una conversación con confirmación usando el teclado", async ({ page }) => {
  const errores = escuchar(page);
  const estado = await conAsistente(page, { conversaciones: 2 });
  await page.goto("/assistant");
  await page.getByRole("button", { name: t("assistant.history.show") }).click();
  const borrar = page.getByRole("button", {
    name: t("assistant.history.delete", { title: "Consulta sobre horarios 1" }),
  });
  await borrar.focus();
  await page.keyboard.press("Enter");
  const dialogo = page.getByRole("dialog", { name: t("assistant.delete.title") });
  await expect(dialogo).toBeVisible();
  await revisar(page, errores);
  await page.keyboard.press("Escape");
  await expect(dialogo).toBeHidden();
  expect(estado.borradas).toBe(0);
  await borrar.click();
  await dialogo.getByRole("button", { name: t("assistant.delete.confirm"), exact: true }).click();
  await expect(borrar).toHaveCount(0);
  expect(estado.borradas).toBe(1);
});
