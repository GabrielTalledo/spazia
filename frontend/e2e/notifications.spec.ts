// Avisos (LOTE-F3-04): bandeja con lectura individual y masiva, canal preferido con permiso de correo, presupuesto del
// administrador, reglas de destinatarios y textos de consejos; axe, teclado, 390 px y términos vetados.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { registerMessages, t } from "../src/i18n";
import { notificationsMessages } from "../src/features/notifications/messages";
import { recommendationTextsMessages } from "../src/features/recommendations/texts/messages";
import { ESPACIO_ID, conPanel, conSesion, type Rol } from "./apoyo";

registerMessages(notificationsMessages);
registerMessages(recommendationTextsMessages);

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

interface Aviso {
  notification_id: string;
  source_kind: string;
  source_id?: string;
  stage?: string | null;
  title: string;
  body?: string;
  space_id?: string;
  created_at: string;
  read_at: string | null;
}

interface Estado {
  avisos: Aviso[];
  canal: "platform" | "email";
  permisos: { channel: "email"; granted: boolean; decided_at: string; notice_version: string }[];
  reglas: Record<string, unknown>[];
  textos: { recommendation_code: string; text: string; updated_at: string }[];
  leidas: string[];
  masivas: number;
}

function estadoInicial(): Estado {
  return {
    avisos: [
      {
        notification_id: "11111111-0000-4000-8000-000000000001",
        source_kind: "alert",
        source_id: "a1",
        stage: "initial",
        title: "Calor alto en Cancha Norte",
        body: "La temperatura superó el umbral.",
        space_id: ESPACIO_ID,
        created_at: hace(5),
        read_at: null,
      },
      {
        notification_id: "11111111-0000-4000-8000-000000000002",
        source_kind: "reservation",
        source_id: "r1",
        title: "Tu reserva quedó confirmada",
        space_id: ESPACIO_ID,
        created_at: hace(60),
        read_at: null,
      },
      {
        notification_id: "11111111-0000-4000-8000-000000000003",
        source_kind: "closure",
        title: "Cierre programado el sábado",
        space_id: ESPACIO_ID,
        created_at: hace(60 * 30),
        read_at: hace(60 * 29),
      },
    ],
    canal: "platform",
    permisos: [],
    reglas: [
      {
        recipient_rule_id: "22222222-0000-4000-8000-000000000001",
        space_id: ESPACIO_ID,
        stage: "initial",
        min_severity: "medium",
        target_role: "operator",
        target_user_id: null,
        channel: "platform",
        quiet_enabled: true,
        quiet_start: "22:00",
        quiet_end: "07:00",
        enabled: true,
      },
    ],
    textos: [
      { recommendation_code: "sunscreen", text: "Usa protector solar: UV {iuv}.", updated_at: hace(600) },
      { recommendation_code: "hydration", text: "Hidrátate: {temperatura} °C.", updated_at: hace(600) },
    ],
    leidas: [],
    masivas: 0,
  };
}

async function conAvisos(page: Page, rol: Rol, s: Estado) {
  await conSesion(page, rol);
  await conPanel(page);
  await page.route("**/api/v1/me/notifications**", async (ruta) => {
    const req = ruta.request();
    const url = new URL(req.url());
    const camino = url.pathname.replace("/api/v1/me/notifications", "");
    if (req.method() === "POST" && camino === "/read-all") {
      s.masivas += 1;
      const ahora = new Date().toISOString();
      let n = 0;
      for (const a of s.avisos)
        if (!a.read_at) {
          a.read_at = ahora;
          n++;
        }
      return ruta.fulfill({ json: { updated: n } });
    }
    const una = /^\/([^/]+)\/read$/.exec(camino);
    if (req.method() === "POST" && una) {
      s.leidas.push(una[1]);
      const a = s.avisos.find((x) => x.notification_id === una[1]);
      if (a && !a.read_at) a.read_at = new Date().toISOString();
      return ruta.fulfill({ status: 204, body: "" });
    }
    const items = url.searchParams.get("unread") === "true" ? s.avisos.filter((a) => !a.read_at) : s.avisos;
    return ruta.fulfill({ json: { items, next_cursor: null } });
  });
  await page.route("**/api/v1/me/notification-settings", async (ruta) => {
    if (ruta.request().method() === "PUT") {
      const b = ruta.request().postDataJSON() as {
        preferred_channel?: "platform" | "email";
        consent?: { granted: boolean; notice_version: string };
      };
      if (b.consent)
        s.permisos.push({
          channel: "email",
          granted: b.consent.granted,
          decided_at: new Date().toISOString(),
          notice_version: b.consent.notice_version,
        });
      const vigente = s.permisos.at(-1)?.granted === true;
      if (b.preferred_channel === "email" && !vigente)
        return ruta.fulfill({ status: 422, json: { title: "Sin permiso" } });
      if (b.preferred_channel) s.canal = b.preferred_channel;
    }
    return ruta.fulfill({ json: { preferred_channel: s.canal, consents: s.permisos } });
  });
  await page.route("**/api/v1/me/notification-consents", (ruta) => ruta.fulfill({ json: { items: s.permisos } }));
  await page.route("**/api/v1/email-budget", (ruta) =>
    ruta.fulfill({ json: { day: "2026-11-26", daily_limit: 80, used: 66, pending_budget_count: 2 } }),
  );
  await page.route("**/api/v1/users**", (ruta) =>
    ruta.fulfill({
      json: {
        items: [
          {
            user_id: "33333333-0000-4000-8000-000000000001",
            display_name: "Luis Rojas",
            email: "luis@spazia.pe",
            role: "operator",
            status: "active",
          },
        ],
        next_cursor: null,
      },
    }),
  );
  await page.route(`**/api/v1/spaces/${ESPACIO_ID}/recipient-rules**`, async (ruta) => {
    const req = ruta.request();
    if (req.method() === "POST") {
      const r = {
        ...(req.postDataJSON() as object),
        recipient_rule_id: `22222222-0000-4000-8000-00000000000${s.reglas.length + 1}`,
        space_id: ESPACIO_ID,
      };
      s.reglas.push(r);
      return ruta.fulfill({ status: 201, json: r });
    }
    if (req.method() === "PATCH") {
      const id = new URL(req.url()).pathname.split("/").at(-1);
      const r = s.reglas.find((x) => x.recipient_rule_id === id);
      if (r) Object.assign(r, req.postDataJSON());
      return ruta.fulfill({ json: r });
    }
    return ruta.fulfill({ json: s.reglas });
  });
  await page.route(`**/api/v1/spaces/${ESPACIO_ID}/recommendation-texts`, async (ruta) => {
    if (ruta.request().method() === "PUT") {
      const { items } = ruta.request().postDataJSON() as { items: { recommendation_code: string; text: string }[] };
      for (const i of items) {
        const x = s.textos.find((y) => y.recommendation_code === i.recommendation_code);
        if (x) Object.assign(x, { text: i.text, updated_at: new Date().toISOString() });
      }
    }
    return ruta.fulfill({ json: { items: s.textos } });
  });
}

test("la persona usuaria lee sus avisos, marca todo y elige el correo solo tras dar permiso", async ({ page }) => {
  const errores = escuchar(page);
  const s = estadoInicial();
  await conAvisos(page, "user", s);
  await page.goto("/notices");
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  await expect(page.getByRole("tab")).toHaveCount(0);
  const campana = page.getByRole("banner").getByRole("link", { name: t("notif.bell.label", { n: "2" }) });
  await expect(campana).toBeVisible();
  await page.getByText("Tu reserva quedó confirmada").first().click();
  await expect.poll(() => s.leidas).toContain("11111111-0000-4000-8000-000000000002");
  await page.getByRole("button", { name: t("notif.markAll") }).click();
  await expect.poll(() => s.masivas).toBe(1);
  await expect(page.getByRole("banner").getByRole("link", { name: t("notif.bell.none") })).toBeVisible();
  await revisar(page, errores);

  // El canal y el permiso de correo viven en el perfil (SPEC-004 §2.9); la bandeja solo enlaza.
  await page.getByRole("link", { name: t("notif.channel.go") }).click();
  await expect(page).toHaveURL(/\/profile$/);

  const correo = page.getByRole("radio", { name: new RegExp(t("notif.channel.email")) });
  await correo.click();
  await expect(page.getByText(t("notif.channel.needsConsent"))).toBeVisible();
  expect(s.canal).toBe("platform");
  await page.getByRole("switch", { name: t("notif.consent.label") }).click();
  await expect(page.getByText(t("notif.consent.saved"))).toBeVisible();
  await correo.click();
  await expect.poll(() => s.canal).toBe("email");
  await revisar(page, errores);
});

test("el operador configura destinatarios con silencio y edita un texto de consejo con su variable", async ({
  page,
}) => {
  const errores = escuchar(page);
  const s = estadoInicial();
  await conAvisos(page, "operator", s);
  await page.goto("/notices?tab=rules");
  await expect(page.getByRole("heading", { name: t("notif.rules.title") })).toBeVisible();
  await page.getByRole("button", { name: t("notif.rules.addEscalation") }).click();
  await page.getByRole("button", { name: t("notif.rules.form.save") }).click();
  await expect.poll(() => s.reglas.length).toBe(2);
  expect(s.reglas[1]).toMatchObject({ stage: "escalation", quiet_start: "22:00", quiet_end: "07:00" });

  await page.getByRole("tab", { name: t("notif.tab.rules") }).focus();
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("tab", { name: t("notif.tab.texts") })).toHaveAttribute("aria-selected", "true");
  const campo = page.getByRole("textbox").first();
  await campo.fill("Protégete: UV {viento}");
  await expect(page.getByRole("button", { name: t("recsTexts.save") })).toBeDisabled();
  await campo.fill("Protégete del sol: UV {iuv}.");
  await page.getByRole("button", { name: t("recsTexts.save") }).click();
  await expect(page.getByText(t("recsTexts.saved"))).toBeVisible();
  expect(s.textos[0].text).toBe("Protégete del sol: UV {iuv}.");
  await revisar(page, errores);
});

test("el administrador ve el correo del día y la vista cabe en 390 px", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  const errores = escuchar(page);
  await conAvisos(page, "admin", estadoInicial());
  await page.goto("/notices");
  await expect(page.getByRole("meter", { name: t("notif.budget.meter") })).toHaveAttribute("aria-valuenow", "66");
  await revisar(page, errores);
  await page.goto("/notices?tab=rules");
  await expect(page.getByRole("heading", { name: t("notif.rules.title") })).toBeVisible();
  await revisar(page, errores);
});
