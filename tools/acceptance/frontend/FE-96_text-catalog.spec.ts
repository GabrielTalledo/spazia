// FE-96 · Catálogo único de textos: 0 literales visibles fuera del catálogo (SPEC-005 R11, C7; DLT-019).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/frontend/FE-96_text-catalog.spec.ts
// Requiere `npm ci` hecho en frontend/. Los archivos de prueba se escriben en una copia temporal, no en frontend/.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const FRONTEND = join(ROOT, "frontend");
const WIN = process.platform === "win32";

function needFrontend() {
  assert.ok(existsSync(join(FRONTEND, "package.json")), "no existe frontend/package.json: el esqueleto de la web no está construido");
}

test("CP/FE-96 · R11 · existen el catálogo en español, t() y la regla local", () => {
  needFrontend();
  for (const rel of ["src/i18n/es.ts", "src/i18n/index.ts", "eslint-rules/no-ui-literals.js"]) {
    assert.ok(existsSync(join(FRONTEND, rel)), `falta frontend/${rel}`);
  }
  assert.match(readFileSync(join(FRONTEND, "src/i18n/index.ts"), "utf-8"), /export\s+(?:function|const)\s+t\b|export\s*\{[^}]*\bt\b/);
  assert.match(readFileSync(join(FRONTEND, "src/i18n/es.ts"), "utf-8"), /as const/);
});

test("FE-96 · R11 · el catálogo cae en tools/policy/ui-paths.txt para el control de términos", () => {
  assert.match(readFileSync(join(ROOT, "tools", "policy", "ui-paths.txt"), "utf-8"), /frontend\/src\/i18n/);
});

// Escribe sondas en una copia de frontend/ (con node_modules enlazado) y corre eslint sobre ellas.
function lintProbes(files: Record<string, string>): { file: string; line: number; ruleId: string | null; message: string }[] {
  needFrontend();
  assert.ok(existsSync(join(FRONTEND, "node_modules")), "faltan las dependencias: ejecute `npm ci` en frontend/");
  const work = mkdtempSync(join(tmpdir(), "spazia-fe96-"));
  try {
    cpSync(FRONTEND, work, { recursive: true, filter: (s) => !/[\\/](node_modules|dist|coverage)([\\/]|$)/.test(s) });
    symlinkSync(join(FRONTEND, "node_modules"), join(work, "node_modules"), WIN ? "junction" : "dir");
    mkdirSync(join(work, "src", "__probe__"), { recursive: true });
    for (const [name, content] of Object.entries(files)) writeFileSync(join(work, "src", "__probe__", name), content);
    const targets = Object.keys(files).map((n) => `src/__probe__/${n}`);
    const run = spawnSync("npx", ["--no-install", "eslint", "-f", "json", ...targets], { cwd: work, encoding: "utf-8", shell: WIN, maxBuffer: 32 << 20 });
    assert.ok(run.stdout.trim().startsWith("["), `eslint no produjo resultado JSON (rc=${run.status}): ${(run.stderr || run.stdout).slice(-600)}`);
    const out: any[] = [];
    for (const r of JSON.parse(run.stdout)) {
      for (const m of r.messages) out.push({ file: r.filePath.replace(/\\/g, "/").split("/").pop(), line: m.line, ruleId: m.ruleId, message: m.message });
    }
    return out;
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
}
const literalHits = (hits: ReturnType<typeof lintProbes>) => hits.filter((h) => h.ruleId?.endsWith("no-ui-literals"));

test("FE-96 · C7 · texto JSX literal y atributos visibles literales fallan con archivo y línea", () => {
  const hits = literalHits(lintProbes({
    "texto.tsx": `export function A() {\n  return (\n    <p>Hola</p>\n  );\n}\n`,
    "aria.tsx": `export function B() {\n  return <button aria-label="Cerrar" />;\n}\n`,
    "title.tsx": `export function C() {\n  return <span title="Ayuda" />;\n}\n`,
    "placeholder.tsx": `export function D() {\n  return <input placeholder="Buscar" />;\n}\n`,
    "alt.tsx": `export function E() {\n  return <img alt="Cancha" src="/x.png" />;\n}\n`,
    "label.tsx": `export function F() {\n  return <Field label="Nombre" />;\n}\n`,
  }));
  const at = (file: string, line: number) => hits.some((h) => h.file === file && h.line === line);
  assert.ok(at("texto.tsx", 3), "no detecta <p>Hola</p> en texto.tsx:3");
  assert.ok(at("aria.tsx", 2), "no detecta aria-label literal en aria.tsx:2");
  assert.ok(at("title.tsx", 2), "no detecta title literal en title.tsx:2");
  assert.ok(at("placeholder.tsx", 2), "no detecta placeholder literal en placeholder.tsx:2");
  assert.ok(at("alt.tsx", 2), "no detecta alt literal en alt.tsx:2");
  assert.ok(at("label.tsx", 2), "no detecta label literal en label.tsx:2");
});

test("FE-96 · C7 · el texto que sale de t() y los atributos no visibles pasan", () => {
  const hits = literalHits(lintProbes({
    "bien.tsx":
      `import { t } from "../i18n";\n` +
      `export function G({ n }: { n: number }) {\n` +
      `  return (\n    <section className="a" data-testid="x" aria-label={t("close")}>\n` +
      `      <p>{t("greeting")}</p>\n      <input placeholder={t("search")} type="text" />\n` +
      `      <img alt={t("court")} src="/x.png" />\n      <span>{n}</span>\n    </section>\n  );\n}\n`,
  }));
  assert.deepEqual(hits, [], `falsos positivos: ${JSON.stringify(hits)}`);
});

test("FE-96 · R11 · los literales dentro de src/i18n/ se permiten (es el catálogo)", () => {
  needFrontend();
  const run = spawnSync("npx", ["--no-install", "eslint", "-f", "json", "src/i18n"], { cwd: FRONTEND, encoding: "utf-8", shell: WIN, maxBuffer: 32 << 20 });
  assert.ok(run.stdout.trim().startsWith("["), `eslint sin salida JSON: ${(run.stderr || run.stdout).slice(-400)}`);
  const hits = JSON.parse(run.stdout).flatMap((r: any) => r.messages).filter((m: any) => m.ruleId?.endsWith("no-ui-literals"));
  assert.deepEqual(hits, []);
});

test("FE-96 · R11 · 0 literales visibles en todo frontend/src: npm run lint termina en 0", () => {
  needFrontend();
  const run = spawnSync("npm", ["run", "lint"], { cwd: FRONTEND, encoding: "utf-8", shell: WIN, maxBuffer: 32 << 20 });
  assert.equal(run.status, 0, `npm run lint falló:\n${(run.stdout + run.stderr).split("\n").slice(-20).join("\n")}`);
});
