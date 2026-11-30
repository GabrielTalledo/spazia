// FE-95 (DLT-051, CAMBIO-013 criterio 1) · Los formatos de hora y fecha elegidos valen en toda la interfaz.
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución (desde la raíz; requiere `npm ci` y `npx playwright install chromium` en frontend/, y Python con PyYAML):
//   node --experimental-strip-types --test tools/acceptance/frontend/FE-95_formatos-de-hora-y-fecha.spec.ts
// Variables opcionales: ACCEPT_DIST=<compilación ya hecha> evita reconstruir; ACCEPT_ROUTES=/a,/b limita las vistas.
// Caja negra: sirve la compilación, simula la API con respuestas generadas desde contracts/openapi y recorre cada vista
// como administrador con las preferencias guardadas en el navegador; solo juzga el texto visible.
import { after, before, test } from "node:test";
import assert from "node:assert/strict";
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { existsSync, mkdtempSync, readFileSync, readdirSync } from "node:fs";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const FRONTEND = join(ROOT, "frontend");
const CONTRACT = join(ROOT, "contracts", "openapi", "spazia-api.openapi.yaml");
const WIN = process.platform === "win32";
const req = createRequire(join(FRONTEND, "package.json"));

// 19:05 del 12 de octubre de 2026 en Lima: la hora distingue 24 h de 12 h y la fecha, numérica de larga.
const INSTANTE = "2026-10-13T00:05:00Z";
const DIA = "2026-10-12";
const UUID = "00000000-0000-4000-8000-000000000001";

const MESES = "enero|febrero|marzo|abril|mayo|junio|julio|agosto|setiembre|septiembre|octubre|noviembre|diciembre";
const HORA = /(?<![\d:.,])([01]?\d|2[0-3]):[0-5]\d(?![\d])/;
const HORA_24 = /(?<![\d:.,])(?:00|1[3-9]|2[0-3]):[0-5]\d(?![\d])/;
const MARCA_12 = /(?<![a-záéíóúñ])[ap]\.\s*m\.|\d\s*[AP]M\b/i;
const FECHA_NUMERICA = /(?<![\d/])(?:\d{1,2}\/\d{1,2}\/\d{2,4}|(?:0\d|[12]\d|3[01])\/(?:0\d|1[0-2]))(?![\d/])|(?<![\w-])20\d\d-[01]\d-[0-3]\d(?![\w-])/;
const FECHA_ABREVIADA = /(?<![\d.,])\d{1,2}[ \u00a0\u202f-](?:de )?(?:ene|feb|mar|abr|may|jun|jul|ago|set|sep|sept|oct|nov|dic)\.?(?![a-záéíóúñ])/i;
const FECHA_LARGA = new RegExp(`\\b\\d{1,2}\\s+de\\s+(?:${MESES})\\b`, "i");

let dist = "";
let base = "";
let servidor: ChildProcess | undefined;
let navegador: any;
let contrato: any;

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

function leerContrato(): any {
  const codigo = "import yaml,json,sys;print(json.dumps(yaml.load(open(sys.argv[1],encoding='utf-8'),Loader=yaml.CSafeLoader),default=str))";
  const r = spawnSync("python", ["-X", "utf8", "-c", codigo, CONTRACT], { encoding: "utf-8", maxBuffer: 128 << 20 });
  assert.equal(r.status, 0, `no se pudo leer el contrato: ${r.stderr?.slice(-400)}`);
  return JSON.parse(r.stdout);
}

before(async () => {
  contrato = leerContrato();
  dist = process.env.ACCEPT_DIST ?? "";
  if (!dist) {
    dist = mkdtempSync(join(tmpdir(), "spazia-fe95-"));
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

// --- Respuestas generadas desde el contrato ---------------------------------------------------------------------------

function resolver(esquema: any): any {
  let s = esquema;
  while (s?.$ref) s = s.$ref.slice(2).split("/").reduce((o: any, k: string) => o?.[k], contrato);
  return s ?? {};
}

function muestra(esquema: any, nombre = "", hondura = 0): any {
  const s = resolver(esquema);
  if (hondura > 8) return null;
  if (nombre === "next_cursor") return null;
  if (s.const !== undefined) return s.const;
  if (s.allOf) {
    const partes = s.allOf.map((p: any) => muestra(p, nombre, hondura + 1));
    return partes.every((p: any) => p && typeof p === "object") ? Object.assign({}, ...partes) : partes[0];
  }
  const union = s.oneOf ?? s.anyOf;
  if (union && !s.properties) return muestra(union.find((u: any) => resolver(u).type !== "null") ?? union[0], nombre, hondura + 1);
  if (s.enum) return s.enum.find((v: any) => v !== null) ?? null;
  const tipo = Array.isArray(s.type) ? s.type.find((t: string) => t !== "null") : s.type;
  if (tipo === "array" || s.items) return [muestra(s.items ?? {}, nombre, hondura + 1)];
  if (tipo === "object" || s.properties || s.additionalProperties) {
    const o: Record<string, any> = {};
    for (const [k, v] of Object.entries(s.properties ?? {})) o[k] = muestra(v, k, hondura + 1);
    return o;
  }
  if (tipo === "integer" || tipo === "number") return Math.min(Math.max(3, s.minimum ?? 3), s.maximum ?? 1e9);
  if (tipo === "boolean") return true;
  if (tipo === "null") return null;
  if (s.format === "date-time") return INSTANTE;
  if (s.format === "date") return DIA;
  if (s.format === "uuid" || /_id$/.test(nombre)) return UUID;
  if (s.format === "email") return "ana@example.org";
  if (s.format === "uri") return "https://example.org/aviso";
  if (nombre === "timezone") return "America/Lima";
  if (nombre === "slug") return "cancha-norte";
  if (/time$|_from$|_to$/.test(nombre) || String(s.pattern ?? "").includes(":")) return "19:05";
  return "Cancha Norte";
}

function responder(metodo: string, camino: string): { status: number; json: unknown } {
  const partes = camino.split("/");
  let mejor: { puntos: number; op: any } | null = null;
  for (const [plantilla, item] of Object.entries<any>(contrato.paths)) {
    const p = plantilla.split("/");
    if (p.length !== partes.length || !item[metodo]) continue;
    if (!p.every((x, i) => x.startsWith("{") || x === partes[i])) continue;
    const puntos = p.filter((x, i) => x === partes[i]).length;
    if (!mejor || puntos > mejor.puntos) mejor = { puntos, op: item[metodo] };
  }
  if (!mejor) return { status: 404, json: { title: "x", status: 404 } };
  const exito = resolver(mejor.op.responses?.["200"] ?? mejor.op.responses?.["201"]);
  const esquema = exito.content?.["application/json"]?.schema;
  if (!esquema) return { status: 404, json: { title: "x", status: 404 } };
  return { status: 200, json: muestra(esquema) };
}

function rutasDeLaInterfaz(): string[] {
  if (process.env.ACCEPT_ROUTES) return process.env.ACCEPT_ROUTES.split(",");
  const archivos = [join(FRONTEND, "src", "app", "routeList.ts"), join(FRONTEND, "src", "app", "f5Declared.ts")];
  const features = join(FRONTEND, "src", "features");
  for (const f of readdirSync(features)) {
    const a = join(features, f, "f5Routes.ts");
    if (existsSync(a)) archivos.push(a);
  }
  const todas = new Set<string>();
  for (const a of archivos) for (const m of readFileSync(a, "utf-8").matchAll(/path:\s*"(\/[a-z0-9/-]*)"/g)) todas.add(m[1]);
  return [...todas].sort();
}

async function textosPorRuta(preferencias: Record<string, string>): Promise<Map<string, string>> {
  const ctx = await navegador.newContext({ viewport: { width: 1366, height: 900 }, locale: "es-PE", timezoneId: "America/Lima", reducedMotion: "reduce" });
  const salida = new Map<string, string>();
  try {
    await ctx.addInitScript((p: Record<string, string>) => {
      window.localStorage.setItem("spazia.session", "1");
      window.localStorage.setItem("spazia.prefs.v1", JSON.stringify({ v: 1, ...p }));
    }, preferencias);
    await ctx.route("**/api/v1/**", (ruta: any) => {
      const peticion = ruta.request();
      const camino = new URL(peticion.url()).pathname;
      if (camino.endsWith("/stream")) return ruta.fulfill({ status: 200, contentType: "text/event-stream", body: "retry: 3600000\n\n" });
      if (camino === "/api/v1/me") return ruta.fulfill({ json: { user_id: UUID, display_name: "Ana Quispe", email: "ana@example.org", role: "admin", totp_enabled: true } });
      if (camino === "/api/v1/me/preferences") return ruta.fulfill({ json: { stored: false, version: 0, values: {} } });
      return ruta.fulfill(responder(peticion.method().toLowerCase(), camino));
    });
    for (const ruta of rutasDeLaInterfaz()) {
      const page = await ctx.newPage();
      try {
        await page.goto(base + ruta, { waitUntil: "load", timeout: 15_000 });
        await page.waitForLoadState("networkidle", { timeout: 5_000 }).catch(() => {});
        await page.waitForTimeout(500);
        // Los gráficos vectoriales usan rótulos compactos de eje; las opciones de un selector (p. ej. los propios
        // formatos) muestran alternativas. Se juzga el resto del texto visible.
        const texto: string = await page.evaluate(() => {
          document.querySelectorAll("svg, [role=radiogroup]").forEach((e) => ((e as HTMLElement).style.display = "none"));
          return document.body.innerText;
        });
        // La frase de muestra tipográfica del perfil es texto fijo ilustrativo, no un dato.
        salida.set(ruta, texto.split("\n").filter((l) => !/índice UV máximo fue/i.test(l)).join("\n"));
      } finally {
        await page.close();
      }
    }
  } finally {
    await ctx.close();
  }
  return salida;
}

const lineas = (t: string) => t.split("\n").map((l) => l.trim()).filter(Boolean);

test("FE-95 · con 12 h y fecha larga, todas las vistas muestran horas y fechas en esos formatos", { timeout: 600_000 }, async (t) => {
  const textos = await textosPorRuta({ hourFormat: "12h", dateFormat: "long" });
  const faltas: string[] = [];
  const conHora: string[] = [];
  const conFecha: string[] = [];
  for (const [ruta, texto] of textos) {
    const propias = new Set<string>();
    for (const l of lineas(texto)) {
      if (HORA_24.test(l) || (HORA.test(l) && !MARCA_12.test(l))) propias.add(`hora en 24 h: «${l.slice(0, 90)}»`);
      if (FECHA_NUMERICA.test(l)) propias.add(`fecha numérica: «${l.slice(0, 90)}»`);
      if (FECHA_ABREVIADA.test(l)) propias.add(`fecha abreviada: «${l.slice(0, 90)}»`);
    }
    if (HORA.test(texto) && MARCA_12.test(texto)) conHora.push(ruta);
    if (FECHA_LARGA.test(texto)) conFecha.push(ruta);
    if (propias.size) faltas.push(`${ruta}: ${[...propias].slice(0, 4).join(" | ")}`);
  }
  t.diagnostic(`vistas recorridas: ${textos.size}`);
  t.diagnostic(`con hora en 12 h (${conHora.length}): ${conHora.join(" ")}`);
  t.diagnostic(`con fecha larga (${conFecha.length}): ${conFecha.join(" ")}`);
  assert.deepEqual(faltas, [], `vistas que no respetan la preferencia:\n${faltas.join("\n")}`);
  if (!process.env.ACCEPT_ROUTES) {
    assert.ok(conHora.length >= 5, `muy pocas vistas muestran horas en 12 h: ${conHora.join(" ")}`);
    assert.ok(conFecha.length >= 5, `muy pocas vistas muestran fechas largas: ${conFecha.join(" ")}`);
  }
});

test("FE-95 · con 24 h y fecha numérica, ninguna vista muestra marcas de 12 h", { timeout: 600_000 }, async () => {
  const textos = await textosPorRuta({ hourFormat: "24h", dateFormat: "numeric" });
  const faltas: string[] = [];
  for (const [ruta, texto] of textos) {
    // Las muestras del propio selector de formato en el perfil enseñan ambas opciones.
    if (ruta === "/profile") continue;
    const malas = lineas(texto).filter((l) => HORA.test(l) && MARCA_12.test(l));
    if (malas.length) faltas.push(`${ruta}: ${malas.slice(0, 3).map((l) => `«${l.slice(0, 90)}»`).join(" | ")}`);
  }
  assert.deepEqual(faltas, [], `vistas con horas en 12 h pese a elegir 24 h:\n${faltas.join("\n")}`);
});
