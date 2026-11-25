// CP-03 · Fronteras de módulos verificadas automáticamente (SPEC-005 R1, R2, C1; D-02; RNF-22; DLT-026).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: JAVA_HOME=<JDK 21> node --experimental-strip-types --test tools/acceptance/backend/CP-03_module-boundaries.spec.ts
// La tabla de dependencias permitidas se lee de docs/architecture/modules.md §3 (no se duplica aquí).
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const BACKEND = join(ROOT, "backend");
const PKG_DIR = join(BACKEND, "src", "main", "java", "pe", "edu", "pucp", "tesis", "spazia");
const WIN = process.platform === "win32";
const TEN_MIN = 1_200_000;

const MODULES = ["shared", "space", "audit", "identity", "devices", "telemetry", "occupancy", "booking",
  "alerting", "scheduling", "reporting", "notification", "operations", "integration", "recommendation", "assistant"];

// Lee la tabla `| módulo | dependencias |` de modules.md §3.
function expectedTable(): Record<string, string[]> {
  const md = readFileSync(join(ROOT, "docs", "architecture", "modules.md"), "utf-8");
  const out: Record<string, string[]> = {};
  const start = md.indexOf("| Módulo | `allowedDependencies` |");
  assert.ok(start >= 0, "no se encontró la tabla allowedDependencies en modules.md");
  for (const line of md.slice(start).split("\n").slice(2)) {
    const m = line.match(/^\| `(\w+)` \| (.+) \|\s*$/);
    if (!m) break;
    out[m[1]] = [...m[2].matchAll(/`(\w+)`/g)].map((x) => x[1]).sort();
  }
  return out;
}

function declaredDeps(source: string): string[] | null {
  const ann = source.match(/@ApplicationModule\s*(?:\(([\s\S]*?)\))?\s*(?:\n|package)/);
  if (!ann) return null;
  const dep = (ann[1] ?? "").match(/allowedDependencies\s*=\s*(\{[\s\S]*?\}|"[^"]*")/);
  if (!dep) return [];
  return [...dep[1].matchAll(/"([\w]+)(?:::[\w*]+)?"/g)].map((x) => x[1]).sort();
}

function mvnw(cwd: string, goals: string[]) {
  assert.ok(process.env.JAVA_HOME, "JAVA_HOME debe apuntar al JDK 21");
  const args = ["-B", "-ntp", ...goals];
  const run = WIN
    ? spawnSync(`.${"\\"}mvnw.cmd`, args, { cwd, shell: true, encoding: "utf-8", env: process.env, maxBuffer: 64 << 20 })
    : spawnSync("./mvnw", args, { cwd, encoding: "utf-8", env: process.env, maxBuffer: 64 << 20 });
  return { status: run.status, out: `${run.stdout}\n${run.stderr}` };
}

const tail = (s: string, n = 15) => s.split("\n").slice(-n).join("\n");

test("CP-03 · R1 · existe el esqueleto: pom.xml, wrapper y aplicación en el paquete raíz", () => {
  assert.ok(existsSync(join(BACKEND, "pom.xml")), "no existe backend/pom.xml: el esqueleto del núcleo no está construido");
  assert.ok(existsSync(join(BACKEND, WIN ? "mvnw.cmd" : "mvnw")), "no existe el wrapper de Maven");
  assert.ok(existsSync(join(PKG_DIR, "SpaziaApplication.java")), "no existe SpaziaApplication en pe.edu.pucp.tesis.spazia");
});

test("CP-03 · R1/DLT-026 · los 16 módulos declaran allowedDependencies iguales a modules.md §3", () => {
  const table = expectedTable();
  assert.deepEqual(Object.keys(table).sort(), [...MODULES].sort(), "la tabla de modules.md no tiene los 16 módulos");
  const problems: string[] = [];
  for (const module of MODULES) {
    const file = join(PKG_DIR, module, "package-info.java");
    if (!existsSync(file)) { problems.push(`${module}: falta package-info.java`); continue; }
    const deps = declaredDeps(readFileSync(file, "utf-8"));
    if (deps === null) { problems.push(`${module}: falta @ApplicationModule`); continue; }
    if (JSON.stringify(deps) !== JSON.stringify(table[module])) {
      problems.push(`${module}: declara [${deps}] y debería [${table[module]}]`);
    }
  }
  assert.deepEqual(problems, []);
});

test("CP-03 · R2 · hay una prueba que verifica los módulos con Spring Modulith", () => {
  const tests = spawnSync("git", ["-C", ROOT, "grep", "-l", "ApplicationModules", "--", "backend/src/test"], { encoding: "utf-8" });
  const found = tests.stdout.trim() || (existsSync(join(BACKEND, "src", "test")) ? scan(join(BACKEND, "src", "test")) : "");
  assert.ok(found, "ninguna prueba de backend/src/test usa ApplicationModules");
  function scan(dir: string): string {
    const run = spawnSync(WIN ? "findstr" : "grep", WIN ? ["/s", "/m", "ApplicationModules", `${dir}\\*.java`] : ["-rl", "ApplicationModules", dir], { encoding: "utf-8" });
    return run.stdout.trim();
  }
});

test("CP-03 · R2/C1 · mvnw verify pasa limpio", { timeout: TEN_MIN }, () => {
  assert.ok(existsSync(join(BACKEND, "pom.xml")), "no existe backend/pom.xml: el esqueleto del núcleo no está construido");
  const run = mvnw(BACKEND, ["verify"]);
  assert.equal(run.status, 0, `mvnw verify falló:\n${tail(run.out)}`);
});

function withViolation(label: string, files: Record<string, string>) {
  assert.ok(existsSync(join(BACKEND, "pom.xml")), "no existe backend/pom.xml: el esqueleto del núcleo no está construido");
  const work = mkdtempSync(join(tmpdir(), "spazia-cp03-"));
  try {
    const copy = join(work, "backend");
    cpSync(BACKEND, copy, { recursive: true, filter: (src) => !/[\\/](target|node_modules)([\\/]|$)/.test(src) });
    for (const [rel, content] of Object.entries(files)) {
      const file = join(copy, "src", "main", "java", "pe", "edu", "pucp", "tesis", "spazia", rel);
      mkdirSync(join(file, ".."), { recursive: true });
      writeFileSync(file, content);
    }
    const run = mvnw(copy, ["verify"]);
    assert.notEqual(run.status, 0, `${label}: el build debía fallar y pasó`);
    assert.match(run.out, /booking/i, `${label}: el fallo no menciona el módulo infractor:\n${tail(run.out)}`);
    assert.match(run.out, /BUILD FAILURE|ERROR/i);
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
}

test("CP-03 · C1 · una clase de booking que importa identity.internal hace fallar el build", { timeout: TEN_MIN }, () => {
  withViolation("acceso a internal ajeno", {
    "identity/internal/ProbeHidden.java":
      "package pe.edu.pucp.tesis.spazia.identity.internal;\npublic class ProbeHidden { public static int value() { return 1; } }\n",
    "booking/ProbeViolation.java":
      "package pe.edu.pucp.tesis.spazia.booking;\nimport pe.edu.pucp.tesis.spazia.identity.internal.ProbeHidden;\n" +
      "class ProbeViolation { int use() { return ProbeHidden.value(); } }\n",
  });
});

test("CP-03 · R2 · una dependencia no declarada (booking → telemetry) hace fallar el build", { timeout: TEN_MIN }, () => {
  withViolation("dependencia no permitida", {
    "telemetry/ProbeApi.java":
      "package pe.edu.pucp.tesis.spazia.telemetry;\npublic class ProbeApi { public static int value() { return 1; } }\n",
    "booking/ProbeViolation.java":
      "package pe.edu.pucp.tesis.spazia.booking;\nimport pe.edu.pucp.tesis.spazia.telemetry.ProbeApi;\n" +
      "class ProbeViolation { int use() { return ProbeApi.value(); } }\n",
  });
});

test("CP-03 · R2 · un ciclo entre módulos (space → booking, que ya depende de space) hace fallar el build", { timeout: TEN_MIN }, () => {
  withViolation("ciclo", {
    "booking/ProbeApi.java":
      "package pe.edu.pucp.tesis.spazia.booking;\npublic class ProbeApi { public static int value() { return 1; } }\n",
    "space/ProbeCycle.java":
      "package pe.edu.pucp.tesis.spazia.space;\nimport pe.edu.pucp.tesis.spazia.booking.ProbeApi;\n" +
      "class ProbeCycle { int use() { return ProbeApi.value(); } }\n",
  });
});
