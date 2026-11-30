// FE-206 (DLT-051, CAMBIO-013 criterio 5) · Fondos opcionales y animación de la primera carga.
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución (desde la raíz; requiere `npm ci` y `npx playwright install chromium` en frontend/, y Python con PyYAML):
//   node --experimental-strip-types --test tools/acceptance/frontend/FE-206_fondos-y-primera-carga.spec.ts
// Variable opcional: ACCEPT_DIST=<compilación ya hecha> evita reconstruir.
// Caja negra: sirve la compilación con su CSP, simula el perfil y observa preferencia guardada, atributo de <html>,
// peticiones de red, capturas de pantalla, ancho del documento y violaciones de la política de contenido.
import { after, before, test } from "node:test";
import assert from "node:assert/strict";
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { mkdtempSync } from "node:fs";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const FRONTEND = join(ROOT, "frontend");
const CONTRACT = join(ROOT, "contracts", "openapi", "spazia-api.openapi.yaml");
const WIN = process.platform === "win32";
const req = createRequire(join(FRONTEND, "package.json"));
const ESTATICOS = ["none", "subtle"];

let base = "";
let servidor: ChildProcess | undefined;
let navegador: any;
/** Valores de fondo que ofrece la interfaz; los llena la primera prueba. */
let ofrecidos: string[] = [];

function puerto(): Promise<number> {
  return new Promise((ok, ko) => {
    const s = createServer();
    s.listen(0, "127.0.0.1", () => {
      const p = (s.address() as any).port;
      s.close(() => ok(p));
    });
    s.on("error", ko);
  });
}

function fondosDelContrato(): string[] {
  const codigo = "import yaml,json,sys;d=yaml.load(open(sys.argv[1],encoding='utf-8'),Loader=yaml.CSafeLoader);print(json.dumps(d['components']['schemas']['PreferenceValues']['properties']['backdrop']['enum']))";
  const r = spawnSync("python", ["-X", "utf8", "-c", codigo, CONTRACT], { encoding: "utf-8" });
  assert.equal(r.status, 0, `no se pudo leer el contrato: ${r.stderr?.slice(-400)}`);
  return JSON.parse(r.stdout);
}

before(async () => {
  let dist = process.env.ACCEPT_DIST ?? "";
  if (!dist) {
    dist = mkdtempSync(join(tmpdir(), "spazia-fe206-"));
    const r = spawnSync("npx", ["--no-install", "vite", "build", "--outDir", dist, "--emptyOutDir"], { cwd: FRONTEND, encoding: "utf-8", shell: WIN, maxBuffer: 64 << 20 });
    assert.equal(r.status, 0, `vite build falló:\n${(r.stdout + r.stderr).split("\n").slice(-15).join("\n")}`);
  }
  const p = await puerto();
  servidor = spawn("npx", ["--no-install", "vite", "preview", "--outDir", dist, "--host", "127.0.0.1", "--port", String(p), "--strictPort"], { cwd: FRONTEND, shell: WIN, stdio: "ignore" });
  base = `http://127.0.0.1:${p}`;
  let listo = false;
  for (let i = 0; i < 60 && !listo; i++) {
    try { listo = (await fetch(base)).ok; } catch { /* aún no */ }
    if (!listo) await new Promise((r) => setTimeout(r, 500));
  }
  assert.ok(listo, "la vista previa no respondió");
  navegador = await req("@playwright/test").chromium.launch();
}, { timeout: 600_000 });

after(async () => {
  await navegador?.close();
  if (servidor) {
    if (WIN) spawnSync("taskkill", ["/pid", String(servidor.pid), "/T", "/F"]);
    else servidor.kill();
  }
});

interface Sesion {
  page: any;
  guardados: any[];
  csp: string[];
  errores: string[];
  scripts: string[];
}

interface Opciones {
  fondo?: string;
  movimiento?: "reduced" | "functional" | "expressive";
  reducidoPorSistema?: boolean;
  ancho?: number;
}

async function conSesion(op: Opciones, fn: (s: Sesion) => Promise<void>) {
  const ctx = await navegador.newContext({
    viewport: { width: op.ancho ?? 1280, height: 800 },
    locale: "es-PE",
    timezoneId: "America/Lima",
    reducedMotion: op.reducidoPorSistema ? "reduce" : "no-preference",
  });
  const s: Sesion = { page: null, guardados: [], csp: [], errores: [], scripts: [] };
  try {
    const prefs: Record<string, unknown> = { v: 1 };
    if (op.fondo) prefs.backdrop = op.fondo;
    if (op.movimiento) prefs.motion = op.movimiento;
    await ctx.exposeBinding("__violacion", (_: unknown, v: string) => void s.csp.push(v));
    await ctx.addInitScript((p: Record<string, unknown>) => {
      window.localStorage.setItem("spazia.session", "1");
      if (!window.localStorage.getItem("spazia.prefs.v1")) window.localStorage.setItem("spazia.prefs.v1", JSON.stringify(p));
      document.addEventListener("securitypolicyviolation", (e) => (window as any).__violacion(`${e.violatedDirective} ${e.blockedURI}`));
    }, prefs);
    await ctx.route("**/api/v1/**", (ruta: any) => {
      const peticion = ruta.request();
      const camino = new URL(peticion.url()).pathname;
      if (camino.endsWith("/stream")) return ruta.fulfill({ status: 200, contentType: "text/event-stream", body: "retry: 3600000\n\n" });
      if (camino === "/api/v1/me") return ruta.fulfill({ json: { user_id: "00000000-0000-4000-8000-000000000001", display_name: "Ana Quispe", role: "user", totp_enabled: false } });
      if (camino === "/api/v1/me/preferences") {
        if (peticion.method() === "GET") return ruta.fulfill({ json: { stored: false, version: 0, values: {} } });
        const cuerpo = peticion.postDataJSON();
        s.guardados.push(cuerpo);
        return ruta.fulfill({ json: { stored: true, version: s.guardados.length, values: cuerpo?.values ?? {} } });
      }
      if (camino === "/api/v1/me/notification-settings") return ruta.fulfill({ json: { preferred_channel: "platform", consents: [] } });
      if (camino === "/api/v1/privacy/retention") return ruta.fulfill({ json: { items: [] } });
      if (/\/(notifications|spaces)$/.test(camino)) return ruta.fulfill({ json: { items: [], next_cursor: null } });
      return ruta.fulfill({ status: 404, json: { title: "x", status: 404 } });
    });
    s.page = await ctx.newPage();
    s.page.on("pageerror", (e: Error) => s.errores.push(e.message));
    s.page.on("request", (r: any) => { if (/\.js(\?|$)/.test(r.url())) s.scripts.push(r.url()); });
    await fn(s);
  } finally {
    await ctx.close();
  }
}

async function abrir(page: any, ruta: string, espera = 700) {
  await page.goto(base + ruta, { waitUntil: "load", timeout: 15_000 });
  await page.waitForLoadState("networkidle", { timeout: 5_000 }).catch(() => {});
  await page.waitForTimeout(espera);
}

const grupoFondo = (page: any) => page.getByRole("radiogroup", { name: /fondo/i });
const guardado = (page: any): Promise<string> => page.evaluate(() => JSON.parse(window.localStorage.getItem("spazia.prefs.v1") ?? "{}").backdrop);
const atributo = (page: any): Promise<string> => page.evaluate(() => document.documentElement.getAttribute("data-backdrop") ?? "");

/** Dos capturas separadas en el tiempo: verdadero si la pantalla no cambió. */
async function quieto(page: any, intervalo = 1_500): Promise<boolean> {
  await page.mouse.move(0, 0);
  const a: Buffer = await page.screenshot();
  await page.waitForTimeout(intervalo);
  const b: Buffer = await page.screenshot();
  return a.equals(b);
}

function animados(): string[] {
  assert.ok(ofrecidos.length, "no se pudo leer la lista de fondos ofrecidos (ver la primera prueba)");
  const lista = ofrecidos.filter((v) => !ESTATICOS.includes(v));
  assert.ok(lista.length >= 3, `se piden al menos 3 fondos animados; la interfaz ofrece: ${ofrecidos}`);
  return lista;
}

test("FE-206 · el fondo se elige, se guarda y persiste; «ninguno» está disponible y sigue siendo el predeterminado", { timeout: 240_000 }, async () => {
  await conSesion({}, async (s) => {
    await abrir(s.page, "/profile");
    assert.equal(await atributo(s.page), "none", "el fondo predeterminado debe seguir siendo ninguno");
    const radios = grupoFondo(s.page).getByRole("radio");
    const total = await radios.count();
    const vistos: { indice: number; valor: string; rotulo: string }[] = [];
    // En orden inverso: la opción ya marcada se pulsa al final, cuando elegirla sí es un cambio.
    for (let i = total - 1; i >= 0; i--) {
      await radios.nth(i).click();
      await s.page.waitForTimeout(1_100);
      const valor = await guardado(s.page);
      assert.equal(await atributo(s.page), valor, `el atributo del documento no refleja el fondo ${valor}`);
      assert.equal(await radios.nth(i).getAttribute("aria-checked"), "true");
      assert.equal(s.guardados.at(-1)?.values?.backdrop, valor, `el perfil no recibió el fondo ${valor}`);
      vistos.push({ indice: i, valor, rotulo: (await radios.nth(i).innerText()).trim() });
    }
    ofrecidos = vistos.map((v) => v.valor);
    assert.equal(new Set(ofrecidos).size, total, `opciones repetidas: ${ofrecidos}`);
    for (const v of ESTATICOS) assert.ok(ofrecidos.includes(v), `falta la opción ${v}: ${ofrecidos}`);
    const n = total - ESTATICOS.length;
    assert.ok(n >= 3 && n <= 4, `se piden de 3 a 4 fondos animados; hay ${n}: ${ofrecidos}`);
    const ninguno = vistos.find((v) => v.valor === "none")!;
    assert.match(ninguno.rotulo, /ningun|sin fondo|liso/i, "la opción sin fondo debe reconocerse por su rótulo");
    const contrato = fondosDelContrato();
    for (const v of ofrecidos) assert.ok(contrato.includes(v), `el contrato de preferencias no admite «${v}» (admite ${contrato})`);
    const elegido = ofrecidos.find((v) => !ESTATICOS.includes(v))!;
    await radios.nth(vistos.find((v) => v.valor === elegido)!.indice).click();
    await s.page.waitForTimeout(1_100);
    await abrir(s.page, "/profile");
    assert.equal(await atributo(s.page), elegido, "el fondo elegido no persiste al recargar");
    assert.equal(await guardado(s.page), elegido);
    assert.deepEqual(s.csp, [], "violaciones de la política de contenido");
    assert.deepEqual(s.errores, []);
  });
});

test("FE-206 · cada fondo animado se descarga solo al activarse", { timeout: 120_000 }, async () => {
  const lista = animados();
  await conSesion({}, async (s) => {
    await abrir(s.page, "/profile", 1_500);
    const radios = grupoFondo(s.page).getByRole("radio");
    const sinDescarga: string[] = [];
    for (let i = 0; i < (await radios.count()); i++) {
      const antes = new Set(s.scripts);
      await radios.nth(i).click();
      await s.page.waitForTimeout(1_200);
      const valor = await guardado(s.page);
      if (lista.includes(valor) && !s.scripts.some((u) => !antes.has(u))) sinDescarga.push(valor);
    }
    assert.deepEqual(sinDescarga, [], "fondos cuyo código ya estaba descargado antes de activarlos (o comparten archivo)");
  });
});

test("FE-206 · con movimiento reducido (sistema o preferencia) cada fondo queda quieto", { timeout: 240_000 }, async () => {
  const enMovimiento: string[] = [];
  for (const fondo of animados()) {
    for (const modo of [{ reducidoPorSistema: true }, { movimiento: "reduced" as const }]) {
      await conSesion({ fondo, ...modo }, async (s) => {
        await abrir(s.page, "/privacy", 2_000);
        assert.equal(await atributo(s.page), fondo);
        if (!(await quieto(s.page, 2_500))) enMovimiento.push(`${fondo} (${"movimiento" in modo ? "preferencia" : "sistema"})`);
      });
    }
  }
  assert.deepEqual(enMovimiento, [], "fondos que siguen cambiando con movimiento reducido");
});

test("FE-206 · con movimiento permitido hay animación y se pausa con la pestaña oculta", { timeout: 240_000 }, async (t) => {
  const moviles: string[] = [];
  const sinPausa: string[] = [];
  for (const fondo of animados()) {
    await conSesion({ fondo, movimiento: "expressive" }, async (s) => {
      await abrir(s.page, "/privacy", 2_000);
      if (await quieto(s.page, 2_500)) return;
      moviles.push(fondo);
      await s.page.evaluate(() => {
        Object.defineProperty(document, "visibilityState", { configurable: true, get: () => "hidden" });
        Object.defineProperty(document, "hidden", { configurable: true, get: () => true });
        document.dispatchEvent(new Event("visibilitychange"));
      });
      await s.page.waitForTimeout(1_000);
      if (!(await quieto(s.page, 2_500))) sinPausa.push(fondo);
    });
  }
  t.diagnostic(`fondos con cambio visible: ${moviles.join(" ") || "ninguno"}`);
  assert.ok(moviles.length >= 1, "ningún fondo animado cambia con el movimiento permitido");
  assert.deepEqual(sinPausa, [], "fondos que siguen animándose con la pestaña oculta");
});

test("FE-206 · a 390 px ningún fondo produce desplazamiento horizontal y el texto mantiene contraste AA", { timeout: 300_000 }, async () => {
  const faltas: string[] = [];
  const AxeBuilder = req("@axe-core/playwright").default;
  assert.ok(ofrecidos.length, "no se pudo leer la lista de fondos ofrecidos (ver la primera prueba)");
  for (const fondo of ofrecidos) {
    await conSesion({ fondo, ancho: 390, movimiento: "expressive" }, async (s) => {
      for (const ruta of ["/profile", "/privacy", "/panel", "/bookings"]) {
        await abrir(s.page, ruta, 500);
        let exceso = 0;
        for (let i = 0; i < 4; i++) {
          exceso = Math.max(exceso, await s.page.evaluate(() => {
            window.scrollTo(10_000, window.scrollY);
            const sobra = Math.max(document.documentElement.scrollWidth, document.body.scrollWidth) - document.documentElement.clientWidth;
            return Math.max(sobra, window.scrollX);
          }));
          await s.page.waitForTimeout(500);
        }
        if (exceso > 0) faltas.push(`${fondo} ${ruta}: ${exceso} px de desborde`);
      }
      for (const modo of ["light", "dark"]) {
        await s.page.emulateMedia({ colorScheme: modo });
        await abrir(s.page, "/profile", 500);
        const axe = await new AxeBuilder({ page: s.page }).withRules(["color-contrast"]).analyze();
        if (axe.violations.length) faltas.push(`${fondo} ${modo}: contraste insuficiente en ${axe.violations[0].nodes.length} elementos`);
      }
      if (s.csp.length) faltas.push(`${fondo}: violación de la política de contenido (${s.csp[0]})`);
      if (s.errores.length) faltas.push(`${fondo}: error de la página (${s.errores[0]})`);
    });
  }
  assert.deepEqual(faltas, []);
});

test("FE-206 · la primera carga muestra una animación con el nombre Spazia y deja paso a la aplicación", { timeout: 60_000 }, async () => {
  await conSesion({ ancho: 390 }, async (s) => {
    let soltar!: () => void;
    const compuerta = new Promise<void>((ok) => (soltar = ok));
    await s.page.route(/\.js(\?|$)/, async (r: any) => {
      await compuerta;
      await r.continue();
    });
    try {
      await s.page.goto(`${base}/privacy`, { waitUntil: "commit" });
      await s.page.waitForTimeout(1_500);
      const vista = await s.page.evaluate(() => {
        const visibles = [...document.body.querySelectorAll("*")].filter((e) => {
          const c = getComputedStyle(e);
          const r = e.getBoundingClientRect();
          return c.display !== "none" && c.visibility !== "hidden" && r.width > 0 && r.height > 0;
        });
        return {
          nombre: /spazia/i.test(document.body.innerText) || visibles.some((e) => /spazia/i.test(e.getAttribute("aria-label") ?? "")),
          animaciones: document.getAnimations().length + document.querySelectorAll("animate, animateTransform").length,
          ancho: document.documentElement.scrollWidth - document.documentElement.clientWidth,
        };
      });
      assert.ok(vista.nombre, "antes de cargar el código no se ve el nombre Spazia (pantalla en blanco)");
      assert.ok(vista.animaciones > 0, "la pantalla de carga no tiene animación");
      assert.ok(vista.ancho <= 0, `la pantalla de carga desborda ${vista.ancho} px`);
    } finally {
      soltar();
    }
    await s.page.getByRole("heading", { level: 1 }).first().waitFor({ timeout: 15_000 });
    assert.deepEqual(s.csp, [], "violaciones de la política de contenido");
  });
});
