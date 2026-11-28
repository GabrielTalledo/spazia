// «Modelos de conteo» (LOTE-F4-06, SPEC-023, FE-64, FE-65): registro, requisitos y aprobación, despliegue canario, avance,
// detención, reversión, rol, teclado, axe, 390 px, términos vetados y CLS. La API se simula en el borde de la red.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import "../src/features/identity/registerMessages";
import { registerMessages, t } from "../src/i18n";
import { devicesMessages } from "../src/i18n/devices";
import { modelsMessages } from "../src/i18n/es/models";
import { ESPACIO_ID, conPanel, conSesion, medirCls, tarde, type Rol } from "./apoyo";

registerMessages(devicesMessages);
registerMessages(modelsMessages);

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
  // El contraste se mide con las transiciones de entrada ya terminadas.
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

const id = (grupo: string, n: number) => `00000000-0000-4000-8000-000000000${grupo}${n}`;
const hace = (min: number) => new Date(Date.now() - min * 60_000).toISOString();
const NODO = [id("0b", 1), id("0b", 2)];
const [V_ANTERIOR, V_ACTUAL] = [id("0c", 1), id("0c", 2)];
const FIRMA = `${"A".repeat(86)}==`;
const METRICAS = {
  precision: 0.91,
  recall: 0.86,
  mae: 0.8,
  interval_coverage: 0.93,
  dataset_label: "Evaluación local de canchas",
  evaluated_at: "2026-11-20",
};

type Version = Record<string, unknown> & { model_version_id: string; status: string };
type Despliegue = Record<string, unknown> & { rollout_id: string; node_id: string; status: string };

const version = (n: number, p: object): Version => ({
  model_version_id: id("0c", n),
  name: "conteo-personas",
  version: `1.${n}.0`,
  sha256: String(n).repeat(64),
  source_weights_sha256: "f".repeat(64),
  size_bytes: 6_400_000,
  input_size: 640,
  min_agent_version: "1.4.0",
  format: "ncnn",
  counter: n,
  status: "approved",
  artifact_status: "verified",
  signature_status: "valid",
  metrics: METRICAS,
  active_nodes: 0,
  created_at: hace(60 * 24 * (4 - n)),
  ...p,
});

const despliegue = (
  rollout: string,
  versionId: string,
  nodo: number,
  status: string,
  min: number,
  p: object = {},
): Despliegue => ({
  model_deployment_id: `${rollout}-${nodo}`,
  rollout_id: rollout,
  model_version_id: versionId,
  node_id: NODO[nodo],
  status,
  stage: nodo + 1,
  operation: "deploy_model",
  requested_at: hace(min),
  finished_at: hace(min - 3),
  ...p,
});

interface Escenario {
  versiones: Version[];
  historial: Despliegue[];
  rollouts: Record<string, object>;
  enviado: { metodo: string; ruta: string; cuerpo: unknown; cabeceras: Record<string, string> }[];
  exigirCodigo: boolean;
  firmaRechazada: boolean;
}

function escenario(): Escenario {
  return {
    versiones: [
      version(1, {}),
      version(2, { active_nodes: 2 }),
      version(3, {
        status: "candidate",
        artifact_status: "awaiting_upload",
        signature_status: "missing",
        metrics: null,
      }),
    ],
    historial: [
      despliegue("r1", V_ANTERIOR, 0, "superseded", 3000),
      despliegue("r1", V_ANTERIOR, 1, "superseded", 3000),
      despliegue("r2", V_ACTUAL, 0, "active", 90),
      despliegue("r2", V_ACTUAL, 1, "active", 90),
    ],
    rollouts: {},
    enviado: [],
    exigirCodigo: false,
    firmaRechazada: false,
  };
}

const rollout = (rolloutId: string, versionId: string, state: string, deps: Despliegue[], p: object = {}) => ({
  rollout_id: rolloutId,
  model_version_id: versionId,
  operation: "deploy_model",
  canary_node_id: NODO[0],
  state,
  created_at: hace(2),
  finished_at: null,
  abort_reason: null,
  deployments: deps,
  ...p,
});

async function conModelos(page: Page, rol: Rol, e: Escenario = escenario(), demora = 0) {
  await conSesion(page, rol);
  await conPanel(page);
  await page.route(
    "**/api/v1/spaces**",
    tarde(demora, {
      items: [{ space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" }],
      next_cursor: null,
    }),
  );
  await page.route(
    "**/api/v1/nodes**",
    tarde(demora, {
      items: NODO.map((node_id, i) => ({
        node_id,
        display_name: `Cámara ${i + 1}`,
        hardware_model: "rpi5",
        has_camera: true,
        is_emulated: false,
        status: "active",
        space_id: ESPACIO_ID,
        online: true,
        quarantine_state: null,
      })),
      next_cursor: null,
    }),
  );
  await page.route("**/api/v1/auth/sessions/totp", (r) => r.fulfill({ status: 204, body: "" }));
  await page.route("**/subida-de-archivo", (r) => {
    const req = r.request();
    e.enviado.push({ metodo: req.method(), ruta: "subida", cuerpo: null, cabeceras: req.headers() });
    return r.fulfill({ status: 200, body: "" });
  });
  await page.route("**/api/v1/model-**", async (r) => {
    const req = r.request();
    const metodo = req.method();
    const ruta = new URL(req.url()).pathname.replace("/api/v1/", "");
    const cuerpo = req.postData() ? (req.postDataJSON() as Record<string, unknown>) : null;
    if (metodo !== "GET") e.enviado.push({ metodo, ruta, cuerpo, cabeceras: req.headers() });
    if (demora) await new Promise((ok) => setTimeout(ok, demora));
    const [recurso, clave, accion, extra] = ruta.split("/");

    if (recurso === "model-rollouts") {
      if (accion === "abort")
        e.rollouts[clave] = { ...e.rollouts[clave], state: "aborted", abort_reason: "manual", finished_at: hace(0) };
      return r.fulfill({ json: e.rollouts[clave] });
    }
    if (recurso === "model-deployments") {
      if (metodo === "GET") return r.fulfill({ json: { items: e.historial, next_cursor: null } });
      const pedido = cuerpo as { model_version_id: string; node_ids: string[]; operation: string };
      const creados = pedido.node_ids.map((n, i) =>
        despliegue("r9", pedido.model_version_id, NODO.indexOf(n), i === 0 ? "deploying" : "pending", 1, {
          finished_at: null,
          operation: pedido.operation,
        }),
      );
      e.historial = [...creados, ...e.historial];
      e.rollouts.r9 = rollout("r9", pedido.model_version_id, "canary", creados, { operation: pedido.operation });
      return r.fulfill({ status: 202, json: creados });
    }

    if (!clave) {
      if (metodo === "GET") return r.fulfill({ json: e.versiones });
      const nueva = version(4, {
        ...cuerpo,
        status: "candidate",
        artifact_status: "awaiting_upload",
        signature_status: "missing",
        metrics: null,
      });
      e.versiones.push(nueva);
      return r.fulfill({
        status: 201,
        json: {
          ...nueva,
          upload: {
            url: "/subida-de-archivo",
            method: "PUT",
            headers: { "x-amz-checksum-sha256": "c3VtYQ==", "content-length": 5 },
            expires_at: new Date(Date.now() + 900_000).toISOString(),
          },
        },
      });
    }
    const v = e.versiones.find((x) => x.model_version_id === clave)!;
    if (accion === "manifest") return r.fulfill({ body: '{"counter":3}', contentType: "application/json" });
    if (accion === "artifact" && extra === "verify") v.artifact_status = "verified";
    if (accion === "signature") {
      if (e.firmaRechazada) {
        e.firmaRechazada = false;
        return r.fulfill({ status: 422, json: { title: "x", status: 422, code: "signature_invalid" } });
      }
      v.signature_status = "valid";
    }
    if (accion === "metrics") v.metrics = cuerpo;
    if (accion === "approve") {
      if (e.exigirCodigo) {
        e.exigirCodigo = false;
        return r.fulfill({ status: 403, json: { title: "x", status: 403, code: "totp_required" } });
      }
      v.status = "approved";
    }
    if (accion === "retire") v.status = "retired";
    return r.fulfill({ json: v });
  });
  return e;
}

const titulo = (page: Page) => page.getByRole("heading", { level: 1, name: t("models.title") });
const ficha = (page: Page, nombre: string) =>
  page.getByRole("group", { name: t("models.detail.label", { name: nombre }) });
const elegir = (page: Page, nombre: string) =>
  page.getByRole("button", { name: t("models.select", { name: nombre }) }).click();

test("/admin/models: lista, resumen, ficha con métricas y firma comprobada", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await conModelos(page, "admin");
  await page.goto("/admin/models");
  await expect(titulo(page)).toBeVisible();
  const resumen = page.getByRole("list", { name: t("models.sum.label") });
  await expect(resumen.getByRole("listitem").filter({ hasText: t("models.sum.inUse") })).toContainText("2");
  await expect(resumen.getByRole("listitem").filter({ hasText: t("models.sum.pending") })).toContainText("1");
  await elegir(page, "conteo-personas 1.2.0");
  const detalle = ficha(page, "conteo-personas 1.2.0");
  await expect(detalle).toContainText(/91\s?%/);
  await expect(detalle).toContainText(t("models.gate.signDone"));
  await expect(detalle).toContainText(METRICAS.dataset_label);
  await expect(detalle.getByRole("button", { name: t("models.retire") })).toBeDisabled();
  await expect(detalle).toContainText(t("models.retire.blocked"));
  await expect(page).toHaveURL(/version=/);
  await revisar(page);
});

test("/admin/models: no se aprueba sin archivo, firma y métricas; al completarlos se aprueba con segundo factor", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = escenario();
  e.firmaRechazada = true;
  e.exigirCodigo = true;
  await conModelos(page, "admin", e);
  await page.goto("/admin/models");
  const detalle = ficha(page, "conteo-personas 1.3.0");
  const aprobar = detalle.getByRole("button", { name: t("models.approve") });
  await expect(aprobar).toBeDisabled();
  await expect(aprobar).toHaveAccessibleDescription(/verificar el archivo.*registrar la firma.*registrar las métricas/);
  await revisar(page);

  await detalle.getByRole("button", { name: t("models.upload.verify") }).click();
  await expect(detalle.getByText(t("models.gate.fileDone"))).toBeVisible();
  const descarga = page.waitForEvent("download");
  await detalle.getByRole("button", { name: t("models.manifest.download") }).click();
  const archivo = await descarga;
  expect(archivo.suggestedFilename()).toContain("1.3.0");
  expect(readFileSync(await archivo.path(), "utf8")).toBe('{"counter":3}');

  await detalle.getByLabel(t("models.signature.label"), { exact: true }).fill("corta");
  await detalle.getByRole("button", { name: t("models.signature.save") }).click();
  await expect(detalle.getByText(t("models.signature.format"))).toBeVisible();
  await detalle.getByLabel(t("models.signature.label"), { exact: true }).fill(FIRMA);
  await detalle.getByRole("button", { name: t("models.signature.save") }).click();
  await expect(detalle.getByText(t("models.signature.invalid"))).toBeVisible();
  await detalle.getByRole("button", { name: t("models.signature.save") }).click();
  await expect(detalle.getByText(t("models.gate.signDone"), { exact: true })).toBeVisible();
  await expect(aprobar).toBeDisabled();
  await expect(aprobar).toHaveAccessibleDescription(t("models.approve.blocked", { what: t("models.approve.metrics") }));

  await detalle.getByRole("button", { name: t("models.metrics.add") }).click();
  await detalle.getByRole("button", { name: t("models.metrics.save") }).click();
  await expect(detalle.getByText(t("models.metrics.ratioError")).first()).toBeVisible();
  await detalle.getByLabel(t("models.metrics.precision")).fill("0.92");
  await detalle.getByLabel(t("models.metrics.recall")).fill("0,88");
  await detalle.getByLabel(t("models.metrics.mae")).fill("0.7");
  await detalle.getByLabel(t("models.metrics.coverage")).fill("0.94");
  await detalle.getByLabel(t("models.metrics.dataset")).fill("Evaluación local");
  await detalle.getByLabel(t("models.metrics.date")).fill("2026-11-25");
  await detalle.getByRole("button", { name: t("models.metrics.save") }).click();
  await expect(detalle.getByText(t("models.metrics.saved"))).toBeVisible();
  expect(e.enviado.find((x) => x.ruta.endsWith("/metrics"))!.cuerpo).toMatchObject({ recall: 0.88 });

  await aprobar.click();
  await page.getByLabel(t("totp.codeLabel")).fill("123456");
  await page.keyboard.press("Enter");
  await expect(detalle.getByText(t("models.gate.approvalDone"))).toBeVisible();
  expect(e.enviado.filter((x) => x.ruta.endsWith("/approve"))).toHaveLength(2);
});

test("/admin/models: registrar calcula la huella, sube el archivo y lo verifica", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = await conModelos(page, "admin");
  await page.goto("/admin/models");
  await page.getByRole("button", { name: t("models.register") }).click();
  const dialogo = page.getByRole("dialog", { name: t("models.reg.title") });
  await dialogo.getByRole("button", { name: t("models.reg.submit") }).click();
  await expect(dialogo.getByText(t("models.reg.nameError"))).toBeVisible();
  await expect(dialogo.getByText(t("models.reg.fileError"))).toBeVisible();
  const contenido = Buffer.from("pesos");
  await dialogo
    .getByLabel(t("models.reg.file"))
    .setInputFiles({ name: "modelo.bin", mimeType: "application/octet-stream", buffer: contenido });
  await dialogo.getByLabel(t("models.reg.name")).fill("conteo-personas");
  await dialogo.getByLabel(t("models.reg.version")).fill("1.4.0");
  await dialogo.getByLabel(t("models.reg.agent")).fill("1.4.0");
  await dialogo.getByLabel(t("models.reg.source")).fill("e".repeat(64));
  await revisar(page);
  await dialogo.getByRole("button", { name: t("models.reg.submit") }).click();
  await expect(page.getByText(t("models.reg.done"))).toBeVisible();
  const alta = e.enviado.find((x) => x.ruta === "model-versions")!;
  expect(alta.cuerpo).toMatchObject({
    sha256: createHash("sha256").update(contenido).digest("hex"),
    size_bytes: 5,
    status: "candidate",
    format: "ncnn",
  });
  const subida = e.enviado.find((x) => x.ruta === "subida")!;
  expect(subida.metodo).toBe("PUT");
  expect(subida.cabeceras["x-amz-checksum-sha256"]).toBe("c3VtYQ==");
  expect(e.enviado.some((x) => x.ruta.endsWith("/artifact/verify"))).toBe(true);
});

test("/admin/models: despliegue primero al canario, avance por estados hasta completarse", async ({ page }) => {
  test.setTimeout(60_000);
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = await conModelos(page, "admin");
  await page.goto("/admin/models");
  await elegir(page, "conteo-personas 1.1.0");
  const detalle = ficha(page, "conteo-personas 1.1.0");
  await detalle.getByRole("button", { name: t("models.deploy.start") }).click();
  await expect(detalle.getByText(t("models.deploy.pickError"))).toBeVisible();
  await detalle.getByRole("checkbox").nth(0).check();
  await detalle.getByRole("checkbox").nth(1).check();
  await detalle.getByLabel(t("models.deploy.canary")).selectOption({ label: "Cámara 2" });
  await detalle.getByRole("button", { name: t("models.deploy.start") }).click();
  await expect(page).toHaveURL(/rollout=r9/);
  expect(e.enviado.find((x) => x.ruta === "model-deployments")!.cuerpo).toMatchObject({
    model_version_id: V_ANTERIOR,
    node_ids: NODO,
    canary_node_id: NODO[1],
    operation: "deploy_model",
  });
  const avance = page.getByRole("region", {
    name: t("models.roll.title", { op: t("models.op.deploy_model"), name: "conteo-personas 1.1.0" }),
  });
  await expect(avance).toContainText(t("models.roll.restWaiting"));
  await expect(avance).toContainText(t("models.dep.deploying"));
  await revisar(page);

  const listos = [despliegue("r9", V_ANTERIOR, 0, "active", 1), despliegue("r9", V_ANTERIOR, 1, "active", 1)];
  e.rollouts.r9 = rollout("r9", V_ANTERIOR, "succeeded", listos, { finished_at: hace(0) });
  await expect(avance).toContainText(t("models.state.succeeded"), { timeout: 15_000 });
  await expect(avance.getByRole("button", { name: t("models.roll.abort") })).toHaveCount(0);
});

test("/admin/models: falla del canario en palabras y detención con confirmación", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = escenario();
  const fallidos = [
    despliegue("r7", V_ANTERIOR, 0, "rolled_back", 40, { result_code: "smoke_failed" }),
    despliegue("r7", V_ANTERIOR, 1, "aborted", 40),
  ];
  const enCurso = [
    despliegue("r8", V_ANTERIOR, 0, "deploying", 2, { finished_at: null }),
    despliegue("r8", V_ANTERIOR, 1, "pending", 2, { finished_at: null }),
  ];
  e.historial = [...enCurso, ...fallidos, ...e.historial];
  e.rollouts.r7 = rollout("r7", V_ANTERIOR, "aborted", fallidos, { abort_reason: "canary_failed" });
  e.rollouts.r8 = rollout("r8", V_ANTERIOR, "canary", enCurso);
  await conModelos(page, "admin", e);
  await page.goto("/admin/models?rollout=r7");
  await expect(page.getByText(t("models.code.smoke_failed"))).toBeVisible();
  await expect(page.getByText(t("models.reason.canary_failed"))).toBeVisible();
  await expect(page.getByText(t("models.roll.restSkipped"))).toBeVisible();
  await expect(page.locator("body")).not.toContainText("smoke_failed");

  await page.goto("/admin/models?rollout=r8");
  await page.getByRole("button", { name: t("models.roll.abort") }).click();
  const dialogo = page.getByRole("dialog", { name: t("models.roll.abortTitle") });
  await dialogo.getByRole("button", { name: t("models.roll.abort") }).click();
  await expect(page.getByText(t("models.roll.aborted"))).toBeVisible();
  await expect(page.getByText(t("models.reason.manual"))).toBeVisible();
  expect(e.enviado.at(-1)!.ruta).toBe("model-rollouts/r8/abort");
});

test("/admin/models: reversión de un paso a la versión anterior", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = await conModelos(page, "admin");
  await page.goto("/admin/models");
  await elegir(page, "conteo-personas 1.2.0");
  const nombre = "conteo-personas 1.1.0";
  await page
    .getByRole("button", {
      name: t("models.rollback.action", { nodes: t("models.nodes.other", { n: 2 }), name: nombre }),
    })
    .click();
  await page.getByRole("button", { name: t("models.rollback.confirm") }).click();
  await expect(page).toHaveURL(/rollout=r9/);
  expect(e.enviado.at(-1)!.cuerpo).toMatchObject({ model_version_id: V_ANTERIOR, operation: "rollback_model" });
  await expect(
    page.getByRole("heading", { name: t("models.roll.title", { op: t("models.op.rollback_model"), name: nombre }) }),
  ).toBeVisible();
});

test("/admin/models a 390 px con teclado: ficha, diálogo y sin desplazamiento horizontal", async ({ page }) => {
  await conModelos(page, "admin");
  await page.goto("/admin/models");
  await expect(titulo(page)).toBeVisible();
  const fila = page.getByRole("button", { name: t("models.select", { name: "conteo-personas 1.1.0" }) });
  await fila.focus();
  await page.keyboard.press("Enter");
  await expect(fila).toHaveAttribute("aria-pressed", "true");
  await expect(ficha(page, "conteo-personas 1.1.0")).toBeInViewport();
  await revisar(page);
  await page.getByRole("button", { name: t("models.register") }).focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog", { name: t("models.reg.title") })).toBeVisible();
  await revisar(page);
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toHaveCount(0);
});

test("/admin/models: vacío y fallo de lectura con reintento", async ({ page }) => {
  const e = escenario();
  e.versiones = [];
  await conModelos(page, "admin", e);
  await page.goto("/admin/models");
  await expect(page.getByText(t("models.empty.title"))).toBeVisible();
  await revisar(page);
  await page.route("**/api/v1/model-versions", (r) => r.fulfill({ status: 500, json: { title: "x", status: 500 } }));
  await page.reload();
  await expect(page.getByText(t("models.error.title"))).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole("button", { name: t("state.retry") })).toBeVisible();
});

test("/admin/models: un operador no la ve", async ({ page }) => {
  await conModelos(page, "operator");
  await page.goto("/admin/models");
  await expect(titulo(page)).toHaveCount(0);
});

for (const [ancho, alto] of [
  [390, 800],
  [1366, 768],
] as const) {
  test(`CLS de /admin/models a ${ancho} px con datos tardíos`, async ({ page }) => {
    await page.setViewportSize({ width: ancho, height: alto });
    await conModelos(page, "admin", escenario(), 400);
    const leer = await medirCls(page);
    await page.goto("/admin/models");
    await expect(page.getByRole("list", { name: t("models.sum.label") })).toBeVisible();
    expect(await leer()).toBeLessThanOrEqual(0.1);
  });
}
