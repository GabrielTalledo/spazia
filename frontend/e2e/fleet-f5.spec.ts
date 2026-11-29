// «Flota» de F5 (LOTE-F5-04: FE-53, FE-54, FE-57, FE-59, FE-60): salud, certificados y rotación, etapas y modos, con
// roles, teclado, axe en claro y oscuro, 390 px, términos vetados, estados vacíos y de error y CLS ≤ 0,1.
import { expect, test } from "@playwright/test";
import { registerMessages, t } from "../src/i18n";
import "../src/features/identity/registerMessages";
import { fleetMessages } from "../src/features/devices/fleetMessages";
import { devicesMessages } from "../src/i18n/devices";
import { fleetMessages as fleetOpsMessages } from "../src/i18n/es/fleet";
import { medirCls } from "./apoyo";
import { conFlotaF5, idNodo } from "./flota-datos";
import { MEDIDAS, capturar, enOscuro, escuchar, revisar } from "./superficies";

registerMessages(devicesMessages);
registerMessages(fleetMessages);
registerMessages(fleetOpsMessages);

for (const medida of MEDIDAS) {
  test(`/admin/fleet a ${medida.width} px: salud, certificados y modos en claro y oscuro`, async ({ page }) => {
    // Recorre tres pestañas con dos temas, axe y capturas: con la máquina cargada supera el plazo por defecto.
    test.slow();
    const errores = escuchar(page);
    await page.setViewportSize(medida);
    await conFlotaF5(page, "admin");
    await page.goto("/admin/fleet");
    await expect(page.getByRole("heading", { level: 1, name: t("fleetOps.title") })).toBeVisible();
    const salud = page.getByRole("list", { name: t("fleetOps.health.counts") });
    await expect(salud.getByRole("listitem").filter({ hasText: t("fleetOps.health.online") })).toContainText("2");
    await expect(salud.getByRole("listitem").filter({ hasText: t("fleetOps.health.expiring") })).toContainText("2");
    await expect(page.getByRole("row").filter({ hasText: "Piscina" })).toBeVisible();
    await revisar(page, errores);
    await capturar(page, `flota-salud-${medida.width}`, medida.height);
    await enOscuro(page, errores, `flota-salud-${medida.width}-oscuro`, medida.height);

    await page.getByRole("tab", { name: t("fleetOps.tab.certificates") }).click();
    await expect(page).toHaveURL(/vista=certificates/);
    await expect(page.getByTestId("cert-row")).toHaveCount(3);
    // El que vence antes va primero.
    await expect(page.getByTestId("cert-row").first()).toContainText("Nodo del patio");
    await revisar(page, errores);
    await capturar(page, `flota-certificados-${medida.width}`, medida.height);
    await enOscuro(page, errores, `flota-certificados-${medida.width}-oscuro`, medida.height);

    await page.getByRole("tab", { name: t("fleetOps.tab.modes") }).click();
    await expect(page.getByRole("list", { name: t("fleetOps.mode.spaceTitle") })).toBeVisible();
    await expect(page.getByText(t("fleetOps.profiles.paused"))).toBeVisible();
    await revisar(page, errores);
    await capturar(page, `flota-modos-${medida.width}`);
    await enOscuro(page, errores, `flota-modos-${medida.width}-oscuro`);
  });
}

test("rotación con confirmación, segundo factor, avance e historial", async ({ page }) => {
  const errores = escuchar(page);
  await page.setViewportSize({ width: 1366, height: 768 });
  const reg = await conFlotaF5(page, "admin");
  await page.goto("/admin/fleet?vista=certificates");
  const rotar = page.getByRole("button", { name: t("fleetOps.certs.rotateName", { name: "Nodo de las gradas" }) });
  await rotar.focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog", { name: t("fleetOps.certs.confirmTitle") })).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(rotar).toBeFocused();
  expect(reg.rotaciones).toHaveLength(0);
  await rotar.click();
  await page.getByRole("button", { name: t("fleetOps.certs.confirm") }).click();
  await page.getByLabel(t("totp.codeLabel")).fill("123456");
  await page.keyboard.press("Enter");
  await expect(page.getByText(t("fleetOps.rotation.ok"))).toBeVisible();
  expect(reg.rotaciones).toEqual([idNodo(2)]);
  await expect(page.getByRole("list", { name: t("fleetOps.rotation.chain") })).toBeVisible();
  await capturar(page, "flota-rotacion-1366", 768);
  await revisar(page, errores);

  await page.getByRole("button", { name: t("fleetOps.certs.historyName", { name: "Nodo de las gradas" }) }).click();
  const panel = page.getByRole("dialog", {
    name: t("fleetOps.certs.historyTitle", { name: "Nodo de las gradas" }),
  });
  await expect(panel.getByText(t("fleetOps.certs.reason.rotated"))).toBeVisible();
  await capturar(page, "flota-historial-1366", 768);
  await revisar(page, errores);
  await page.keyboard.press("Escape");
  await expect(panel).toHaveCount(0);
});

test("modo por espacio y por nodo hasta que el nodo lo confirma", async ({ page }) => {
  const errores = escuchar(page);
  await page.setViewportSize({ width: 1366, height: 768 });
  const reg = await conFlotaF5(page, "operator");
  await page.goto("/ops/devices?vista=flota");
  await expect(page.getByRole("list", { name: t("fleetOps.health.counts") })).toBeVisible();
  // El operador ve salud y modos, pero no edita perfiles ni ve el rótulo del administrador.
  await expect(
    page.getByRole("button", { name: t("fleetOps.profiles.editName", { mode: t("fleetOps.mode.event") }) }),
  ).toHaveCount(0);
  await expect(page.getByText(t("devices.emulated"))).toHaveCount(0);

  const espacio = page.getByRole("group", { name: t("fleetOps.mode.spacePick", { name: "Cancha Norte" }) });
  await espacio.getByRole("radio", { name: t("fleetOps.mode.event") }).check({ force: true });
  await page.getByRole("button", { name: t("fleetOps.mode.spaceApplyName", { name: "Cancha Norte" }) }).click();
  await expect(page.getByText(t("fleetOps.mode.spaceDone", { n: 2 }), { exact: false })).toBeVisible();
  await expect(page.getByText(t("fleetOps.mode.skippedOverride", { n: 1 }), { exact: false })).toBeVisible();
  expect(reg.modos[0].body).toEqual({ mode: "event" });

  // Solo con teclado: las flechas cambian la opción y Enter aplica.
  const grupo = page.getByRole("group", { name: t("fleetOps.mode.pick", { name: "Nodo de la entrada" }) });
  await grupo.getByRole("radio", { name: t("fleetOps.mode.normal") }).focus();
  await page.keyboard.press("ArrowRight");
  await page.getByRole("button", { name: t("fleetOps.mode.applyName", { name: "Nodo de la entrada" }) }).focus();
  await page.keyboard.press("Enter");
  await expect(page.getByText(t("fleetOps.apply.pendingTitle"))).toBeVisible();
  await expect(page.getByText(t("fleetOps.apply.appliedTitle"))).toBeVisible({ timeout: 15_000 });
  await capturar(page, "flota-modos-operador-1366", 1400);
  await revisar(page, errores);
});

test("perfil de modo: valida, muestra los cambios y avisa si otra persona lo cambió", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const reg = await conFlotaF5(page, "admin", { conflicto: true });
  await page.goto("/admin/fleet?vista=modes");
  await page.getByRole("button", { name: t("fleetOps.profiles.editName", { mode: t("fleetOps.mode.event") }) }).click();
  const guardar = page.getByRole("button", { name: t("fleetOps.profiles.save") });
  await expect(guardar).toBeDisabled();
  const lectura = page.getByLabel(t("fleetOps.profiles.readingField"));
  await lectura.fill("5");
  await expect(lectura).toHaveAttribute("aria-invalid", "true");
  await expect(guardar).toBeDisabled();
  await lectura.fill("20");
  await expect(
    page.getByText(t("fleetOps.profiles.change", { field: t("fleetOps.profiles.reading"), from: "30 s", to: "20 s" })),
  ).toBeVisible();
  await capturar(page, "flota-perfil-1366", 768);
  await guardar.click();
  await expect(page.getByText(t("fleetOps.profiles.conflict"))).toBeVisible();
  expect(reg.perfiles[0]).toMatchObject({ reading_interval_s: 20, expected_version: 1 });
});

test("/admin/nodes: avance por etapas, paso manual y detención con confirmación", async ({ page }) => {
  const errores = escuchar(page);
  await page.setViewportSize({ width: 1366, height: 768 });
  const reg = await conFlotaF5(page, "admin");
  await page.goto("/admin/nodes");
  // El resumen usa los mismos conteos del servidor que «Flota».
  const resumen = page.getByRole("list", { name: t("fleet.health.label") });
  await expect(resumen.getByRole("listitem").filter({ hasText: t("fleet.health.outdated") })).toContainText("1");
  await page.getByRole("button", { name: t("fleetOps.deploy.open", { version: "1.5.0" }) }).click();
  await expect(page.getByRole("list", { name: t("fleetOps.deploy.chain") })).toBeVisible();
  await expect(page.getByText(t("fleetOps.deploy.progressText", { done: 1, total: 3 }))).toBeVisible();
  await capturar(page, "flota-etapas-1366", 1600);
  await revisar(page, errores);
  await page.getByRole("button", { name: t("fleetOps.deploy.promote") }).click();
  await expect(page.getByRole("button", { name: t("fleetOps.deploy.promote") })).toHaveCount(0);
  await page.getByRole("button", { name: t("fleetOps.deploy.abort") }).click();
  await page.getByRole("button", { name: t("fleetOps.deploy.abortConfirm") }).click();
  await expect(page.getByText(t("fleetOps.deploy.reason.manual"))).toBeVisible();
  await expect(page.getByRole("button", { name: t("fleetOps.deploy.abort") })).toHaveCount(0);
  expect(reg.acciones).toEqual(["promote", "abort"]);
  await capturar(page, "flota-detenida-1366", 1600);
  await revisar(page, errores);
});

test("/admin/nodes: reasignar y dar de baja piden confirmación y devuelven el foco", async ({ page }) => {
  const errores = escuchar(page);
  await page.setViewportSize({ width: 1366, height: 768 });
  await conFlotaF5(page, "admin");
  await page.goto("/admin/nodes");
  await page.getByLabel(t("fleet.manage.node"), { exact: true }).selectOption({ label: "Nodo de la entrada" });
  await page.getByLabel(t("fleet.manage.space")).selectOption({ label: "Piscina" });

  const reasignar = page.getByRole("button", { name: t("fleet.manage.reassign") });
  await reasignar.focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog", { name: t("fleetOps.reassign.title") })).toContainText("Piscina");
  await capturar(page, "flota-reasignar-1366", 768);
  await revisar(page, errores);
  await page.keyboard.press("Escape");
  await expect(reasignar).toBeFocused();

  const baja = page.getByRole("button", { name: t("fleet.manage.retire") });
  await baja.focus();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog", { name: t("fleet.manage.confirmTitle") })).toBeVisible();
  await capturar(page, "flota-baja-1366", 768);
  await revisar(page, errores);
  await enOscuro(page, errores, "flota-baja-1366-oscuro", 768);
  await page.keyboard.press("Escape");
  await expect(baja).toBeFocused();
});

test("estados vacíos de salud y certificados", async ({ page }) => {
  const errores = escuchar(page);
  await conFlotaF5(page, "admin", { vacia: true });
  await page.goto("/admin/fleet");
  await expect(page.getByText(t("fleetOps.health.emptyTitle"))).toBeVisible();
  await revisar(page, errores);
  await page.getByRole("tab", { name: t("fleetOps.tab.certificates") }).click();
  await expect(page.getByText(t("fleetOps.certs.emptyTitle"))).toBeVisible();
  await revisar(page, errores);
});

test("si falla la salud ofrece reintentar", async ({ page }) => {
  await conFlotaF5(page, "admin", { fallo: true });
  await page.goto("/admin/fleet");
  await expect(page.getByText(t("fleetOps.health.errorTitle"))).toBeVisible({ timeout: 15_000 });
  await expect(page.getByRole("button", { name: t("state.retry") })).toBeVisible();
});

test("/admin/fleet: un operador no la ve", async ({ page }) => {
  await conFlotaF5(page, "operator");
  await page.goto("/admin/fleet");
  await expect(page.getByRole("tab", { name: t("fleetOps.tab.certificates") })).toHaveCount(0);
});

for (const [ruta, ancho, alto] of [
  ["/admin/fleet", 390, 800],
  ["/admin/fleet", 1366, 768],
  ["/ops/devices?vista=flota", 390, 800],
  ["/ops/devices?vista=flota", 1366, 768],
] as const) {
  test(`CLS de ${ruta} a ${ancho} px con datos tardíos`, async ({ page }) => {
    await page.setViewportSize({ width: ancho, height: alto });
    await conFlotaF5(page, "admin", { demora: 400 });
    const leer = await medirCls(page);
    await page.goto(ruta);
    await expect(page.getByRole("list", { name: t("fleetOps.health.counts") })).toBeVisible();
    await expect(page.getByRole("row").filter({ hasText: "Piscina" })).toBeVisible();
    expect(await leer()).toBeLessThanOrEqual(0.1);
  });
}
