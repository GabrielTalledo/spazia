// PV-11 / RNF-17 · Presupuesto de paquete inicial de /panel en gzip (SPEC-005 R13, C8; SPEC-004 §2.11; X-24, X-26).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/frontend/PV-11_RNF-17_bundle-budget.spec.ts
// Caja negra: construye un dist/.vite/manifest.json sintético en un directorio temporal, copia frontend/scripts/
// junto a él y ejecuta `node scripts/budget.mjs` con ese directorio como cwd. kB = 1000 bytes (convención de Vite y de X-26).
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { cpSync, existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { gzipSync } from "node:zlib";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const FRONTEND = join(ROOT, "frontend");
const WIN = process.platform === "win32";

// Bytes pseudoaleatorios (incompresibles) cuyo tamaño gzip nivel 9 es exactamente `target`.
function blobWithGzipSize(target: number, seed: number): Buffer {
  let s = seed >>> 0;
  const rand = () => { s = (s + 0x6d2b79f5) >>> 0; let t = Math.imul(s ^ (s >>> 15), 1 | s); t ^= t + Math.imul(t ^ (t >>> 7), 61 | t); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
  const big = Buffer.from(Array.from({ length: target + 200 }, () => Math.floor(rand() * 256)));
  for (let n = target - 100; n <= target + 100; n++) {
    const buf = big.subarray(0, n);
    if (gzipSync(buf, { level: 9 }).length === target) return Buffer.from(buf);
  }
  assert.fail(`no se pudo fabricar un recurso de ${target} bytes gzip`);
}

type Sizes = { js: number; css: number; font?: number };

function runBudget(sizes: Sizes) {
  assert.ok(existsSync(join(FRONTEND, "scripts", "budget.mjs")), "no existe frontend/scripts/budget.mjs: el esqueleto de la web no está construido");
  const work = mkdtempSync(join(tmpdir(), "spazia-budget-"));
  try {
    cpSync(join(FRONTEND, "scripts"), join(work, "scripts"), { recursive: true });
    writeFileSync(join(work, "package.json"), '{"type":"module"}');
    mkdirSync(join(work, "dist", ".vite"), { recursive: true });
    mkdirSync(join(work, "dist", "assets"), { recursive: true });
    const files: Record<string, Buffer> = {
      "assets/index-aaaa1111.js": blobWithGzipSize(Math.round(sizes.js * 0.6), 1),
      "assets/vendor-bbbb2222.js": blobWithGzipSize(Math.round(sizes.js * 0.4), 2),
      "assets/index-cccc3333.css": blobWithGzipSize(sizes.css, 3),
    };
    if (sizes.font) files["assets/font-dddd4444.woff2"] = blobWithGzipSize(sizes.font, 4);
    for (const [name, data] of Object.entries(files)) writeFileSync(join(work, "dist", name), data);
    const manifest = {
      "index.html": {
        file: "assets/index-aaaa1111.js", name: "index", src: "index.html", isEntry: true,
        imports: ["_vendor.js"], css: ["assets/index-cccc3333.css"],
        assets: sizes.font ? ["assets/font-dddd4444.woff2"] : [],
      },
      "_vendor.js": { file: "assets/vendor-bbbb2222.js", name: "vendor" },
    };
    writeFileSync(join(work, "dist", ".vite", "manifest.json"), JSON.stringify(manifest));
    const run = spawnSync("node", ["scripts/budget.mjs"], { cwd: work, encoding: "utf-8" });
    return { status: run.status, out: `${run.stdout}\n${run.stderr}` };
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
}

const kB = (n: number) => Math.round(n * 1000);

test("PV-11 · C8 · JS + CSS = 155 kB (JS 135, CSS 20) pasa", () => {
  const r = runBudget({ js: kB(135), css: kB(20) });
  assert.equal(r.status, 0, `155 kB debía pasar:\n${r.out}`);
});

test("PV-11 · C8 · JS + CSS = 156 kB (JS 136, CSS 20) falla y nombra el JavaScript", () => {
  const r = runBudget({ js: kB(136), css: kB(20) });
  assert.notEqual(r.status, 0, "156 kB debía fallar");
  assert.match(r.out, /js|javascript/i, `el mensaje no identifica el recurso:\n${r.out}`);
});

test("PV-11 · R13 · un CSS sobre su tope (21 kB) falla aunque el total sea 100 kB", () => {
  const r = runBudget({ js: kB(79), css: kB(21) });
  assert.notEqual(r.status, 0, "CSS de 21 kB debía fallar");
  assert.match(r.out, /css/i);
});

// Tope de la fuente: 51 kB desde DLT-051 (antes 50 kB). Los topes de JS, CSS y total no cambian.
test("PV-11 · R13 · DLT-051 · una fuente sobre su tope de 51 kB (51 001 B) falla aunque JS y CSS pasen", () => {
  const r = runBudget({ js: kB(60), css: kB(10), font: kB(51) + 1 });
  assert.notEqual(r.status, 0, "fuente de 51 001 B debía fallar");
  assert.match(r.out, /fuente|font|woff2/i);
});

test("PV-11 · R13 · DLT-051 · la fuente en su tope (51 kB) no cuenta en el total JS + CSS y pasa", () => {
  const r = runBudget({ js: kB(120), css: kB(19), font: kB(51) });
  assert.equal(r.status, 0, `debía pasar:\n${r.out}`);
});

test("PV-11 · R13 · la medida real del build de producción cumple los topes (npm run build && npm run budget)", { timeout: 600_000 }, () => {
  assert.ok(existsSync(join(FRONTEND, "package.json")), "no existe frontend/package.json: el esqueleto de la web no está construido");
  const build = spawnSync("npm", ["run", "build"], { cwd: FRONTEND, encoding: "utf-8", shell: WIN, maxBuffer: 32 << 20 });
  assert.equal(build.status, 0, `npm run build falló:\n${(build.stdout + build.stderr).split("\n").slice(-15).join("\n")}`);
  const budget = spawnSync("npm", ["run", "budget"], { cwd: FRONTEND, encoding: "utf-8", shell: WIN });
  assert.equal(budget.status, 0, `npm run budget falló:\n${(budget.stdout + budget.stderr).split("\n").slice(-15).join("\n")}`);
});
