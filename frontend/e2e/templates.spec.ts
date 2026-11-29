// Plantillas de espacio (LOTE-F5-07, FE-81, SPEC-030 R5-R7): tarjetas, validación del formulario, alta con versión,
// archivo con confirmación y foco, rol, axe, 390 px y términos vetados. La API se simula en el borde de la red.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { conPanel, conSesion } from "./apoyo";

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
  await page.evaluate(() =>
    Promise.all(
      document
        .getAnimations()
        .filter((a) => a.effect?.getTiming().iterations !== Infinity)
        .map((a) => a.finished.catch(() => undefined)),
    ),
  );
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(
    axe.violations
      .filter((v) => v.impact === "serious" || v.impact === "critical")
      .map((v) => [v.id, v.nodes.map((n) => `${n.html} ${n.failureSummary}`)]),
  ).toEqual([]);
  const medidas = await page.evaluate(() => ({
    horizontal: document.documentElement.scrollWidth - window.innerWidth,
    texto: document.body.innerText,
  }));
  expect(medidas.horizontal).toBeLessThanOrEqual(0);
  expect(medidas.texto).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-/i);
  expect(
    vetados()
      .filter((re) => re.test(medidas.texto))
      .map(String),
  ).toEqual([]);
}

const PARQUE = {
  template_id: "00000000-0000-4000-8000-0000000000b1",
  name: "Parque vecinal",
  template_kind: "park",
  description: "Áreas verdes con juegos y bancas.",
  version: 2,
  status: "active",
  system: true,
  profile: {
    space_kind: "park",
    capacity: 200,
    timezone: "America/Lima",
    opening_hours: { mon: [["06:00", "22:00"]] },
    reservable: false,
    variables: ["temperature", "uv_index"],
    alert_rules: [{ variable: "uv_index", operator: "gt", threshold: 8, duration_minutes: 30, severity: "medium" }],
    booking_policy: { slot_minutes: 60, min_minutes: 60, max_minutes: 120, max_advance_days: 14 },
  },
};

async function conPlantillas(page: Page, escrituras: { method: string; body: unknown }[]) {
  const activas = [structuredClone(PARQUE)];
  const archivadas: (typeof PARQUE)[] = [];
  await page.route(/\/api\/v1\/space-templates(\?|\/|$)/, (r) => {
    const req = r.request();
    if (req.method() === "GET") {
      const estado = new URL(req.url()).searchParams.get("status");
      return r.fulfill({ json: estado === "archived" ? archivadas : activas });
    }
    const body = req.postDataJSON() as Record<string, unknown>;
    escrituras.push({ method: req.method(), body });
    if (req.method() === "POST") {
      const nueva = {
        ...PARQUE,
        ...body,
        template_id: "00000000-0000-4000-8000-0000000000b2",
        version: 1,
        system: false,
      };
      activas.push(nueva as typeof PARQUE);
      return r.fulfill({ status: 201, json: nueva });
    }
    if (body.status === "archived") archivadas.push(...activas.splice(0, 1));
    return r.fulfill({ json: { ...PARQUE, ...body } });
  });
}

test("plantillas: tarjeta legible, alta validada y archivo con confirmación", async ({ page }) => {
  const escrituras: { method: string; body: unknown }[] = [];
  await conSesion(page, "admin");
  await conPanel(page);
  await conPlantillas(page, escrituras);
  await page.goto("/admin/space-templates");

  const tarjeta = page.getByRole("listitem").filter({ hasText: "Parque vecinal" });
  await expect(tarjeta).toContainText("versión 2");
  await expect(tarjeta).toContainText("Inicial");
  await expect(tarjeta).toContainText("Uso libre");
  await revisar(page);

  await page.getByRole("button", { name: "Nueva plantilla" }).first().click();
  const panel = page.getByRole("dialog");
  await panel.getByLabel("Nombre de la plantilla").fill("");
  await panel.getByRole("button", { name: /Crear/ }).click();
  await expect(panel.getByRole("alert")).toBeVisible();
  await expect(panel.getByLabel("Nombre de la plantilla")).toHaveAttribute("aria-invalid", "true");
  expect(escrituras).toHaveLength(0);

  await panel.getByLabel("Nombre de la plantilla").fill("Losa del barrio");
  await panel.getByLabel(/Aforo/).fill("80");
  await panel.getByRole("button", { name: /Crear/ }).click();
  await expect(panel).toBeHidden();
  await expect(page.getByRole("status").filter({ hasText: "Plantilla creada." })).toBeVisible();
  expect(escrituras[0]?.method).toBe("POST");
  expect((escrituras[0]?.body as { profile: { capacity: number } }).profile.capacity).toBe(80);

  const archivar = page.getByRole("button", { name: "Archivar la plantilla Parque vecinal" });
  await archivar.click();
  await expect(page.getByRole("alertdialog")).toContainText("Los espacios ya creados no cambian");
  await page.getByRole("button", { name: "Conservarla" }).click();
  await expect(archivar).toBeFocused();
  expect(escrituras).toHaveLength(1);
  await archivar.click();
  await page.getByRole("button", { name: "Archivar plantilla" }).click();
  await expect(page.getByRole("status").filter({ hasText: "Plantilla archivada." })).toBeVisible();
  expect(escrituras[1]?.body).toEqual({ status: "archived" });
});

test("plantillas a 390 px sin desborde", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await conSesion(page, "admin");
  await conPanel(page);
  await conPlantillas(page, []);
  await page.goto("/admin/space-templates");
  await expect(page.getByText("Parque vecinal")).toBeVisible();
  await revisar(page);
});
