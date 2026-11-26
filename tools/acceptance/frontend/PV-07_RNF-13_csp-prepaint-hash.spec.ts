// PV-07 / RNF-13 · CSP de la web con el guion previo al pintado admitido solo por su hash (SPEC-003 R35, §2.6; SPEC-004 R2).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución (desde la raíz; requiere `npm ci` y `npx playwright install chromium` en frontend/):
//   node --experimental-strip-types --test tools/acceptance/frontend/PV-07_RNF-13_csp-prepaint-hash.spec.ts
// Caja negra: lee el archivo único de la política, construye la web, sirve la compilación con `vite preview` y la abre en
// Chromium; comprueba la cabecera servida, el hash de cada guion en línea, cero violaciones y que la construcción falla
// cuando el hash del archivo no coincide con el guion (en una copia temporal, sin tocar el repositorio).
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { createHash } from "node:crypto";
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import { join, relative, sep } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const FRONTEND = join(ROOT, "frontend");
const POLICY_FILE = join(FRONTEND, "csp", "content-security-policy.json");
const WIN = process.platform === "win32";
const TEN_MIN = 600_000;

type Csp = Map<string, string[]>;

const SPEC_EXACT: Record<string, string[]> = {
  "default-src": ["'self'"], "style-src": ["'self'"], "connect-src": ["'self'"], "font-src": ["'self'"],
  "frame-ancestors": ["'none'"], "base-uri": ["'none'"], "form-action": ["'self'"], "object-src": ["'none'"],
};
const HASH_RE = /^'sha256-[A-Za-z0-9+/]{43}='$/;

function parseCsp(text: string): Csp {
  const out: Csp = new Map();
  for (const part of text.split(";")) {
    const [name, ...vals] = part.trim().split(/\s+/).filter(Boolean);
    if (name) out.set(name.toLowerCase(), vals);
  }
  return out;
}

// El archivo único puede expresar la política como texto o como objeto directiva → valor(es); se acepta cualquiera.
function cspFromPolicyFile(raw: unknown): Csp | null {
  if (typeof raw === "string") return raw.includes("default-src") ? parseCsp(raw) : null;
  // Lista de directivas [{ name, sources | values | value }]: se lee completa, no elemento por elemento.
  if (Array.isArray(raw) && raw.length > 0 && raw.every((x) => x && typeof x === "object" && typeof (x as { name?: unknown }).name === "string")) {
    const out: Csp = new Map();
    for (const x of raw as Array<Record<string, unknown>>) {
      const v = x.sources ?? x.values ?? x.value ?? [];
      const vals = Array.isArray(v) ? v.flatMap((y) => String(y).split(/\s+/)) : String(v).split(/\s+/);
      out.set(String(x.name).toLowerCase(), vals.filter(Boolean));
    }
    return out.has("default-src") ? out : null;
  }
  if (Array.isArray(raw)) { for (const x of raw) { const r = cspFromPolicyFile(x); if (r) return r; } return null; }
  if (raw && typeof raw === "object") {
    const obj = raw as Record<string, unknown>;
    if ("default-src" in obj) {
      const out: Csp = new Map();
      for (const [k, v] of Object.entries(obj)) {
        const vals = Array.isArray(v) ? v.flatMap((x) => String(x).split(/\s+/)) : String(v ?? "").split(/\s+/);
        out.set(k.toLowerCase(), vals.filter(Boolean));
      }
      return out;
    }
    for (const v of Object.values(obj)) { const r = cspFromPolicyFile(v); if (r) return r; }
  }
  return null;
}

function readPolicy(): Csp {
  assert.ok(existsSync(POLICY_FILE), "no existe el archivo único de la política de la web (frontend/csp/content-security-policy.json)");
  const csp = cspFromPolicyFile(JSON.parse(readFileSync(POLICY_FILE, "utf-8")));
  assert.ok(csp, "el archivo de la política no contiene una CSP reconocible (sin default-src)");
  return csp;
}

function assertSpecCsp(csp: Csp, origin: string) {
  for (const [d, vals] of csp) {
    for (const v of vals) assert.ok(!/^'unsafe-|^\*$/i.test(v), `${origin}: ${d} admite ${v}`);
  }
  for (const [d, want] of Object.entries(SPEC_EXACT)) {
    assert.deepEqual([...(csp.get(d) ?? [])].sort(), [...want].sort(), `${origin}: ${d} difiere de §2.6`);
  }
  const script = csp.get("script-src") ?? [];
  assert.ok(script.includes("'self'"), `${origin}: script-src sin 'self'`);
  const hashes = script.filter((v) => HASH_RE.test(v));
  assert.ok(hashes.length >= 1, `${origin}: script-src sin hash sha256 del guion previo al pintado`);
  assert.equal(script.length, hashes.length + 1, `${origin}: script-src admite fuentes fuera de 'self' y los hash`);
  const img = csp.get("img-src") ?? [];
  for (const v of ["'self'", "data:", "blob:"]) assert.ok(img.includes(v), `${origin}: img-src sin ${v}`);
  for (const v of img.filter((x) => !["'self'", "data:", "blob:"].includes(x))) {
    assert.match(v, /^https:\/\/[^*\s]+$/i, `${origin}: img-src admite ${v} (solo orígenes https de teselas)`);
  }
}

const sameCsp = (a: Csp, b: Csp) =>
  JSON.stringify([...a].map(([d, v]) => [d, [...v].sort()]).sort()) === JSON.stringify([...b].map(([d, v]) => [d, [...v].sort()]).sort());

const sha256 = (s: string) => `'sha256-${createHash("sha256").update(s, "utf8").digest("base64")}'`;

// Guiones en línea (sin src) del HTML construido.
function inlineScripts(html: string): string[] {
  return [...html.matchAll(/<script\b([^>]*)>([\s\S]*?)<\/script>/gi)].filter((m) => !/\bsrc\s*=/i.test(m[1])).map((m) => m[2]);
}

function tail(text: string, n = 15): string {
  return text.split("\n").filter((l) => l.trim()).slice(-n).join("\n");
}

function killTree(p: ChildProcess) {
  if (p.pid === undefined) return;
  if (WIN) spawnSync("taskkill", ["/pid", String(p.pid), "/T", "/F"]);
  else p.kill("SIGTERM");
}

let buildError: string | null | undefined; // undefined = sin construir; null = construida
function buildOnce() {
  if (buildError === undefined) {
    assert.ok(existsSync(join(FRONTEND, "package.json")), "no existe frontend/package.json");
    const b = spawnSync("npm", ["run", "build"], { cwd: FRONTEND, encoding: "utf-8", shell: WIN, maxBuffer: 32 << 20 });
    buildError = b.status === 0 ? null : `npm run build falló:\n${tail(b.stdout + b.stderr)}`;
  }
  assert.equal(buildError, null, buildError ?? "");
}

test("PV-07 · R35 · el archivo único de la política cumple §2.6 y no admite 'unsafe-inline'", () => {
  assertSpecCsp(readPolicy(), "archivo de la política");
});

test("PV-07 · R35 · cada guion en línea de la web construida tiene su sha256 en script-src", { timeout: TEN_MIN }, () => {
  const csp = readPolicy();
  buildOnce();
  const html = readFileSync(join(FRONTEND, "dist", "index.html"), "utf-8");
  const inline = inlineScripts(html);
  assert.ok(inline.length >= 1, "la página construida no lleva el guion previo al pintado en línea (SPEC-004 R2)");
  const allowed = csp.get("script-src") ?? [];
  for (const s of inline) assert.ok(allowed.includes(sha256(s)), "un guion en línea de la página construida no tiene su hash en script-src");
  assert.ok(!/\son[a-z]+\s*=/i.test(html.replace(/<script\b[\s\S]*?<\/script>/gi, "")), "la página construida usa manejadores de eventos en línea");
});

test("PV-07 · R35 · servida con la CSP del archivo, la página ejecuta el guion antes del pintado sin violaciones", { timeout: TEN_MIN }, async () => {
  const csp = readPolicy();
  buildOnce();
  const req = createRequire(join(FRONTEND, "package.json"));
  const { chromium } = req("@playwright/test") as typeof import("@playwright/test");
  const port = 4300 + Math.floor(Math.random() * 600);
  const base = `http://127.0.0.1:${port}`;
  const server = spawn("npx", ["vite", "preview", "--host", "127.0.0.1", "--port", String(port), "--strictPort"], { cwd: FRONTEND, shell: WIN, stdio: "ignore" });
  let browser: Awaited<ReturnType<typeof chromium.launch>> | undefined;
  try {
    let res: Response | undefined;
    for (let i = 0; i < 120 && !res; i++) {
      try { res = await fetch(`${base}/`); } catch { await new Promise((r) => setTimeout(r, 500)); }
    }
    assert.ok(res, "vite preview no respondió en 60 s");
    const header = res.headers.get("content-security-policy");
    assert.ok(header, "vite preview no sirve la cabecera Content-Security-Policy");
    assert.ok(sameCsp(parseCsp(header), csp), "la CSP servida por vite preview no es la del archivo único de la política");

    browser = await chromium.launch();
    const page = await browser.newPage();
    await page.route("**/api/**", (r) => r.fulfill({ status: 401, contentType: "application/problem+json", body: '{"status":401}' }));
    await page.addInitScript(() => {
      const w = window as unknown as { __csp: string[]; __prepaint: boolean | null };
      w.__csp = [];
      w.__prepaint = null;
      document.addEventListener("securitypolicyviolation", (e) => w.__csp.push(`${e.violatedDirective} ${e.blockedURI}`));
      new MutationObserver((recs, obs) => {
        if (recs.some((r) => r.target === document.documentElement && r.attributeName?.startsWith("data-"))) {
          w.__prepaint = document.body === null;
          obs.disconnect();
        }
      }).observe(document, { attributes: true, subtree: true });
    });
    const consoleCsp: string[] = [];
    page.on("console", (m) => { if (/content security policy/i.test(m.text())) consoleCsp.push(m.text()); });
    await page.goto(`${base}/`, { waitUntil: "load" });
    await page.waitForTimeout(1500);
    const r = await page.evaluate(() => {
      const w = window as unknown as { __csp: string[]; __prepaint: boolean | null };
      return { csp: w.__csp, prepaint: w.__prepaint, mode: document.documentElement.getAttribute("data-mode") };
    });
    assert.deepEqual([...r.csp, ...consoleCsp], [], `violaciones de la CSP al cargar la página: ${[...r.csp, ...consoleCsp].slice(0, 5).join(" | ")}`);
    assert.equal(r.prepaint, true, "las preferencias no se aplicaron a <html> antes de que exista el cuerpo (guion previo al pintado bloqueado o ausente)");
    assert.ok(r.mode, "<html> sin data-mode tras la carga");
  } finally {
    await browser?.close();
    killTree(server);
  }
});

test("PV-07 · R35 · si el hash del archivo no coincide con el guion, la construcción falla", { timeout: TEN_MIN }, () => {
  readPolicy();
  // La copia vive en <tmp>/<raiz>/frontend para que las rutas relativas a ../contracts del producto resuelvan como en el repositorio.
  const raiz = mkdtempSync(join(tmpdir(), "spazia-csp-"));
  const work = join(raiz, "frontend");
  try {
    mkdirSync(work);
    if (existsSync(join(ROOT, "contracts"))) cpSync(join(ROOT, "contracts"), join(raiz, "contracts"), { recursive: true });
    const skip = ["node_modules", "dist", join("e2e", ".resultados")].map((d) => join(FRONTEND, d));
    cpSync(FRONTEND, work, { recursive: true, filter: (s) => !skip.some((d) => s === d || s.startsWith(d + sep)) });
    symlinkSync(join(FRONTEND, "node_modules"), join(work, "node_modules"), WIN ? "junction" : "dir");
    const file = join(work, relative(FRONTEND, POLICY_FILE));
    const original = readFileSync(file, "utf-8");
    const wrong = sha256("// guion distinto").slice(1, -1);
    const altered = original.replace(/sha256-[A-Za-z0-9+/]{43}=/g, wrong);
    assert.notEqual(altered, original, "el archivo de la política no contiene un hash sha256 que alterar");
    writeFileSync(file, altered);
    const b = spawnSync("node", [join("node_modules", "vite", "bin", "vite.js"), "build"], { cwd: work, encoding: "utf-8", maxBuffer: 32 << 20 });
    assert.notEqual(b.status, 0, "la construcción terminó bien con un hash que no coincide con el guion previo al pintado");
    assert.match(b.stdout + b.stderr, /hash|sha256|csp|content-security/i, `la construcción falló sin nombrar el hash o la CSP:\n${tail(b.stdout + b.stderr)}`);
  } finally {
    rmSync(raiz, { recursive: true, force: true });
  }
});
