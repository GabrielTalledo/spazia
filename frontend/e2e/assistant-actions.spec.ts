// Acciones propuestas y redacción asistida (CP-31, FE-114, FE-203..205, DLT-047): tarjeta en el chat y en la bandeja,
// confirmar, descartar, segundo paso bajo la CSP, tope diario y borrador de aviso; axe, teclado, 390/1366/1920 px.
import { expect, test, type Page } from "@playwright/test";
import { registerMessages, t } from "../src/i18n";
import { assistantMessages } from "../src/i18n/es/assistant";
import { commsMessages } from "../src/i18n/es/comms";
import { conPanel, conSesion } from "./apoyo";
import { capturar, enOscuro, escuchar, revisar } from "./superficies";

registerMessages(assistantMessages);
registerMessages(commsMessages);

const CONVERSACION = "00000000-0000-4000-8000-00000000c001";
const ESPACIO = "00000000-0000-4000-8000-0000000000a1";
const PROPIA = "00000000-0000-4000-8000-00000000f001";
const AJENA = "00000000-0000-4000-8000-00000000f002";
const AHORA = new Date().toISOString();

function propuesta(id: string, verbo: string, titulo: string, segundo = false) {
  return {
    action_id: id,
    kind: segundo ? "space_closure" : "reservation_create",
    status: "pending",
    space: { space_id: ESPACIO, name: "Cancha Norte" },
    summary: {
      verb: verbo,
      title: titulo,
      when: { starts_at: "2026-12-05T21:00:00Z", ends_at: "2026-12-05T22:00:00Z" },
      people: segundo ? null : 8,
      reason: segundo ? "Mantenimiento del piso" : "Partido del barrio",
      consequences: segundo
        ? ["Se cancelarán 3 reservas de otras personas.", "Se les avisará por la plataforma."]
        : ["El horario quedará a tu nombre."],
      second_step: segundo,
    },
    created_at: AHORA,
    expires_at: new Date(Date.now() + 14 * 60_000 + 30_000).toISOString(),
    decided_at: null as string | null,
    failure_code: null,
    failure_message: null,
    result: null,
  };
}

const RESERVA = () => propuesta(PROPIA, "Reservar", "Reserva de la cancha");
const CIERRE = () => propuesta(AJENA, "Cerrar el espacio", "Cierre por mantenimiento", true);

const flujo = [
  ["tool.call", { tool: "propose_reservation" }],
  [
    "tool.result",
    { result_id: "p1", tool: "propose_reservation", generated_at: AHORA, data: { pending_action_id: PROPIA } },
  ],
  ["message.delta", { text: "Preparé la reserva. Revísala y confírmala." }],
  ["message.done", { message_id: "00000000-0000-4000-8000-00000000c002", questions_remaining: 3 }],
]
  .map(([nombre, datos]) => `event: ${nombre as string}\ndata: ${JSON.stringify(datos)}\n\n`)
  .join("");

interface Opciones {
  acciones?: ReturnType<typeof propuesta>[];
  tope?: boolean;
}

async function preparar(page: Page, op: Opciones = {}) {
  await page.addInitScript(() => {
    const w = window as unknown as { violaciones: string[] };
    w.violaciones = [];
    document.addEventListener("securitypolicyviolation", (e) => w.violaciones.push(e.effectiveDirective));
  });
  await conSesion(page, "operator");
  await conPanel(page);
  const acciones = new Map((op.acciones ?? []).map((a) => [a.action_id, a]));
  const decisiones: { camino: string; cuerpo: string | null }[] = [];
  let conversado = false;
  await page.route("**/api/v1/assistant/**", async (ruta) => {
    const url = new URL(ruta.request().url());
    const camino = url.pathname.replace("/api/v1/assistant", "");
    const metodo = ruta.request().method();
    if (camino === "/quota")
      return ruta.fulfill({
        json: {
          mode: "ai",
          reason: null,
          role: "operator",
          questions_limit: 20,
          questions_used: 1,
          questions_remaining: 19,
          resets_at: "2026-11-30T05:00:00Z",
        },
      });
    if (camino === "/guided-queries") return ruta.fulfill({ json: { items: [] } });
    if (camino === "/proposed-actions") {
      const estado = url.searchParams.get("status");
      const items = [...acciones.values()].filter((a) => !estado || a.status === estado);
      return ruta.fulfill({ json: { items, next_cursor: null } });
    }
    const [, id, verbo] = camino.match(/^\/proposed-actions\/([^/]+)(?:\/(confirm|reject))?$/) ?? [];
    if (id) {
      const actual = acciones.get(id) ?? RESERVA();
      if (!verbo) return ruta.fulfill({ json: actual });
      decisiones.push({ camino, cuerpo: ruta.request().postData() });
      if (op.tope)
        return ruta.fulfill({
          status: 429,
          headers: { "Retry-After": "3600" },
          contentType: "application/problem+json",
          body: JSON.stringify({ title: "x", status: 429, code: "proposal_quota" }),
        });
      const decidida = { ...actual, status: verbo === "confirm" ? "confirmed" : "rejected", decided_at: AHORA };
      acciones.set(id, decidida);
      return ruta.fulfill({
        json: verbo === "confirm" ? { action: decidida, message: "Hecho: la reserva quedó creada." } : decidida,
      });
    }
    if (camino === "/conversations" && metodo === "GET")
      return ruta.fulfill({ json: { items: [], next_cursor: null } });
    if (camino === "/conversations")
      return ruta.fulfill({
        status: 201,
        json: { conversation_id: CONVERSACION, title: null, created_at: AHORA, space_id: ESPACIO },
      });
    if (camino.endsWith("/messages")) {
      conversado = true;
      acciones.set(PROPIA, RESERVA());
      return ruta.fulfill({ status: 200, contentType: "text/event-stream", body: flujo });
    }
    return ruta.fulfill({
      json: {
        conversation_id: CONVERSACION,
        created_at: AHORA,
        messages: conversado
          ? [
              { role: "user", content: "Reserva el sábado", created_at: AHORA },
              {
                message_id: "00000000-0000-4000-8000-00000000c002",
                role: "assistant",
                content: "Preparé la reserva. Revísala y confírmala.",
                tool_results: [
                  {
                    result_id: "p1",
                    tool: "propose_reservation",
                    generated_at: AHORA,
                    data: { pending_action_id: PROPIA },
                  },
                ],
                created_at: AHORA,
              },
            ]
          : [],
      },
    });
  });
  return decisiones;
}

const violaciones = (page: Page) => page.evaluate(() => (window as unknown as { violaciones: string[] }).violaciones);

const tarjeta = (page: Page, verbo: string) =>
  page.getByRole("article", { name: t("assistant.action.card", { verb: verbo }) });

for (const medida of [
  { width: 390, height: 800 },
  { width: 1366, height: 768 },
]) {
  test(`la propuesta del chat se confirma con el teclado a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    const decisiones = await preparar(page);
    await page.goto("/assistant");
    await page.getByRole("textbox", { name: t("assistant.composer.label") }).fill("Reserva el sábado");
    await page.keyboard.press("Enter");

    const carta = page.getByRole("log", { name: t("assistant.chat.log") }).getByRole("article");
    await expect(carta).toHaveAccessibleName(t("assistant.action.card", { verb: "Reservar" }));
    for (const texto of ["Cancha Norte", "16:00 a 17:00", "Partido del barrio", "El horario quedará a tu nombre."])
      await expect(carta.getByText(texto, { exact: false })).toBeVisible();
    await expect(carta.getByText(t("assistant.action.remaining", { n: 14 }), { exact: false })).toBeVisible();
    const confirmar = carta.getByRole("button", { name: t("assistant.action.confirm") });
    await expect(confirmar).not.toBeFocused();
    // La conversación acompaña a la tarjeta: la decisión queda a la vista sin desplazarse a mano.
    await expect(confirmar).toBeInViewport({ ratio: 1 });
    expect(decisiones).toEqual([]);
    await revisar(page, errores);
    await capturar(page, `accion-chat-${medida.width}`, medida.height);
    if (medida.width > 390) await enOscuro(page, errores, "accion-chat-oscuro", medida.height);

    await confirmar.focus();
    await page.keyboard.press("Enter");
    await expect(carta.getByRole("status")).toContainText("Hecho: la reserva quedó creada.");
    await expect(carta).toBeFocused();
    await expect(confirmar).toHaveCount(0);
    expect(decisiones).toEqual([{ camino: `/proposed-actions/${PROPIA}/confirm`, cuerpo: null }]);
    await revisar(page, errores);
  });

  test(`lo que afecta a terceros pide un segundo paso bajo la política a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    const decisiones = await preparar(page, { acciones: [CIERRE()] });
    await page.goto("/assistant");
    const carta = tarjeta(page, "Cerrar el espacio");
    const confirmar = carta.getByRole("button", { name: t("assistant.action.confirm") });
    await confirmar.focus();
    await page.keyboard.press("Enter");
    const dialogo = page.getByRole("alertdialog");
    await expect(dialogo.getByText("Se cancelarán 3 reservas de otras personas.")).toBeVisible();
    await expect(dialogo.getByRole("button", { name: t("assistant.action.secondCancel") })).toBeFocused();
    // El bloqueo de desplazamiento entra por hoja construida: se aplica y la política no registra nada.
    await expect(page.locator("body")).toHaveCSS("overflow", "hidden");
    await revisar(page, errores);
    await capturar(page, `accion-segundo-paso-${medida.width}`, medida.height);
    expect(await violaciones(page)).toEqual([]);

    await page.keyboard.press("Escape");
    await expect(dialogo).toBeHidden();
    await expect(page.locator("body")).not.toHaveCSS("overflow", "hidden");
    await expect(confirmar).toBeFocused();
    expect(decisiones).toEqual([]);

    await confirmar.click();
    await dialogo.getByRole("button", { name: t("assistant.action.secondOk") }).click();
    await expect(carta.getByText(t("assistant.action.status.confirmed"))).toBeVisible();
    await expect(carta.getByRole("status")).toContainText("Hecho");
    expect(decisiones).toEqual([{ camino: `/proposed-actions/${AJENA}/confirm`, cuerpo: null }]);
    expect(await violaciones(page)).toEqual([]);
    await revisar(page, errores);
  });
}

test("bandeja: descartar deja el resultado a la vista y «Todas» conserva el historial", async ({ page }) => {
  await page.setViewportSize({ width: 1920, height: 1080 });
  const errores = escuchar(page);
  const decisiones = await preparar(page, { acciones: [RESERVA(), CIERRE()] });
  await page.goto("/assistant");
  await expect(page.getByRole("heading", { name: t("assistant.inbox.title") })).toBeVisible();
  await revisar(page, errores);
  await capturar(page, "accion-bandeja-1920", 1080);
  const carta = tarjeta(page, "Reservar");
  await carta.getByRole("button", { name: t("assistant.action.reject") }).click();
  await expect(carta.getByRole("status")).toContainText(t("assistant.action.rejectedDone"));
  expect(decisiones).toEqual([{ camino: `/proposed-actions/${PROPIA}/reject`, cuerpo: null }]);
  await page
    .getByRole("radio", { name: t("assistant.inbox.all") })
    .or(page.getByRole("button", { name: t("assistant.inbox.all"), exact: true }))
    .click();
  await expect(page.getByText(t("assistant.action.status.rejected"))).toBeVisible();
  await revisar(page, errores);
});

test("el tope diario de confirmaciones se explica y la propuesta sigue pendiente", async ({ page }) => {
  await preparar(page, { acciones: [RESERVA()], tope: true });
  await page.setViewportSize({ width: 1366, height: 768 });
  await page.goto("/assistant");
  const carta = tarjeta(page, "Reservar");
  await carta.getByRole("button", { name: t("assistant.action.confirm") }).click();
  await expect(carta.getByRole("status")).toContainText(t("assistant.action.error.quota"));
  await expect(carta.getByText(t("assistant.action.status.pending"))).toBeVisible();
});

for (const medida of [
  { width: 390, height: 800 },
  { width: 1440, height: 900 },
]) {
  test(`redactar un aviso con el asistente guarda un borrador a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    const errores = escuchar(page);
    await preparar(page);
    const pedidos: unknown[] = [];
    await page.route("**/api/v1/spaces/*/notice*", (ruta) => ruta.fulfill({ json: [] }));
    await page.route("**/api/v1/spaces/*/message-templates**", (ruta) => ruta.fulfill({ json: { items: [] } }));
    await page.route("**/api/v1/spaces/*/assistant/drafts", (ruta) => {
      pedidos.push(ruta.request().postDataJSON());
      return ruta.fulfill({
        status: 201,
        json: {
          notice_id: "00000000-0000-4000-8000-0000000000b9",
          title: "Riego este sábado",
          body: "El sábado habrá riego en la zona sur.",
          status: "draft",
          assisted: true,
          sent: false,
        },
      });
    });
    await page.goto("/ops/comms");
    await page.getByRole("button", { name: t("comms.notices.new") }).click();
    const abrir = page.getByRole("button", { name: t("assistant.draft.open") });
    await abrir.focus();
    await page.keyboard.press("Enter");
    const dialogo = page.getByRole("dialog", { name: t("assistant.draft.title") });
    await dialogo.getByRole("button", { name: t("assistant.draft.generate") }).click();
    await expect(dialogo.getByText(t("assistant.draft.summaryError"))).toBeVisible();
    expect(pedidos).toEqual([]);
    await page.keyboard.press("Escape");
    await expect(dialogo).toBeHidden();
    await expect(abrir).toBeFocused();

    await abrir.click();
    await dialogo.getByLabel(t("assistant.draft.summary")).fill("Riego el sábado en la zona sur");
    await revisar(page, errores);
    await dialogo.getByRole("button", { name: t("assistant.draft.generate") }).click();
    await expect(dialogo.getByText("El sábado habrá riego en la zona sur.")).toBeVisible();
    await expect(dialogo.getByText(t("assistant.draft.generated"))).toBeVisible();
    expect(pedidos).toEqual([
      { kind: expect.any(String), audience: "space_users", fact: { summary: "Riego el sábado en la zona sur" } },
    ]);
    await revisar(page, errores);
    await capturar(page, `aviso-borrador-${medida.width}`, medida.height);
    await dialogo.getByRole("button", { name: t("assistant.draft.finish") }).click();
    await expect(dialogo).toBeHidden();
    await expect(page.getByText(t("assistant.draft.done"))).toBeVisible();
    await revisar(page, errores);
  });
}
