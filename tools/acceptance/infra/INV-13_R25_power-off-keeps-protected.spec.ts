// INV-13 · SPEC-007 R25, R24, R19 · Con `power_on=false` el plan de `environment` retira solo lo efímero y conserva lo protegido.
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/infra/INV-13_R25_power-off-keeps-protected.spec.ts
// Requiere OpenTofu en el PATH. Sin cuenta ni red de AWS: genera fuera del repositorio una prueba de `tofu test` con proveedor
// simulado (carpeta efímera dentro del conjunto, borrada al terminar). La comprobación contra el estado real (retiros de un
// `plan` verdadero) es de ventana: ver INV-14_PV-07_window-live-origin.spec.ts.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join, relative } from "node:path";

const ENV_DIR = join(import.meta.dirname, "..", "..", "..", "infra", "tofu", "environment");
const TEN_MIN = 600_000;
// Las locales de cadena simple (`local.a` o `local.mapa.clave`) se sustituyen por su valor para que el escenario
// reconozca la misma intención aunque la IaC la declare mediante `locals` (cambio de forma, no de criterio).
function expandLocals(src: string): string {
  const defs = new Map<string, string>();
  for (const lm of src.matchAll(/^\s*locals\s*\{/gm)) {
    const open = src.indexOf("{", lm.index);
    let d = 0, end = src.length - 1;
    for (let i = open; i < src.length; i++) { if (src[i] === "{") d++; else if (src[i] === "}" && --d === 0) { end = i; break; } }
    const stack: (string | null)[] = [];
    for (const line of src.slice(open + 1, end).split("\n")) {
      const bare = line.replace(/"(?:[^"\\]|\\.)*"/g, '""');
      const km = /^\s*(\w+)\s*=\s*\{\s*$/.exec(bare);
      const sm = /^\s*(\w+)\s*=\s*"(.*)"\s*$/.exec(line);
      if (sm && !stack.includes(null)) defs.set([...stack, sm[1]].join("."), sm[2]);
      const opens = (bare.match(/\{/g) ?? []).length, closes = (bare.match(/\}/g) ?? []).length;
      const net = opens - closes;
      for (let i = 0; i < -net; i++) stack.pop();
      for (let i = 0; i < net; i++) stack.push(i === net - 1 && km ? km[1] : null);
    }
  }
  let out = src;
  for (let pass = 0; pass < 6; pass++) {
    for (const [k, v] of [...defs].sort((a, b) => b[0].length - a[0].length)) {
      const e = k.replace(/\./g, "\\.");
      out = out.replace(new RegExp(`\\$\\{local\\.${e}\\}`, "g"), () => v).replace(new RegExp(`local\\.${e}(?![\\w])`, "g"), () => v);
    }
  }
  return out;
}
const SRC = expandLocals(readdirSync(ENV_DIR).filter((f) => f.endsWith(".tf")).map((f) => readFileSync(join(ENV_DIR, f), "utf-8")).join("\n")
  .replace(/\/\*[\s\S]*?\*\//g, "").replace(/^\s*(#|\/\/).*$/gm, ""));

function balanced(s: string, open: number): number {
  let d = 0;
  for (let i = open; i < s.length; i++) { if (s[i] === "{") d++; else if (s[i] === "}" && --d === 0) return i; }
  return s.length - 1;
}
function resources(type: string): { name: string; body: string }[] {
  const out: { name: string; body: string }[] = [];
  const re = new RegExp(`^\\s*resource\\s+"${type}"\\s+"([\\w-]+)"\\s*\\{`, "gm");
  for (let m; (m = re.exec(SRC)); ) {
    const open = SRC.indexOf("{", m.index + m[0].length - 1);
    out.push({ name: m[1], body: SRC.slice(open + 1, balanced(SRC, open)) });
  }
  return out;
}
function variables(): { name: string; required: boolean; type: string }[] {
  const out: { name: string; required: boolean; type: string }[] = [];
  const re = /variable\s+"([\w-]+)"\s*\{/g;
  for (let m; (m = re.exec(SRC)); ) {
    const open = SRC.indexOf("{", m.index);
    const b = SRC.slice(open + 1, balanced(SRC, open));
    out.push({ name: m[1], required: !/^\s*default\s*=/m.test(b), type: b.match(/^\s*type\s*=\s*(\w+)\s*$/m)?.[1] ?? "" });
  }
  return out;
}
const hcl = (s: string) => JSON.stringify(s).replace(/\$\{/g, "$${").replace(/%\{/g, "%%{");
const addr = (type: string, name: string) => `${type}.${name}`;

function runTofu(args: string[]) {
  const r = spawnSync("tofu", args, { cwd: ENV_DIR, encoding: "utf-8", maxBuffer: 32 << 20 });
  return { status: r.status, out: `${r.stdout ?? ""}\n${r.stderr ?? ""}${r.error ? `\n${r.error.message}` : ""}` };
}
const tail = (t: string, n = 30) => t.split("\n").filter((l) => l.trim()).slice(-n).join("\n");

// Efímeros: deben existir encendidos y desaparecer apagados (R25). Con ≥1 declaración cada uno.
const EPHEMERAL = ["aws_db_instance", "aws_autoscaling_group", "aws_launch_template", "aws_eip", "aws_cloudfront_distribution"];
// Conservados con el entorno apagado (R25: la red no cuesta y se conserva).
const KEPT = ["aws_vpc", "aws_subnet", "aws_security_group", "aws_vpc_endpoint"];

test("INV-13 · R25 · prevent_destroy no puede recaer sobre recursos que `power_on=false` retira", () => {
  for (const type of [...EPHEMERAL, "aws_cloudwatch_metric_alarm", "aws_wafv2_web_acl"]) {
    for (const r of resources(type)) {
      assert.doesNotMatch(r.body, /prevent_destroy\s*=\s*true/, `${addr(type, r.name)} se retira al apagar y no puede llevar prevent_destroy`);
    }
  }
  for (const type of KEPT) {
    for (const r of resources(type)) {
      assert.ok(!/\b(count|for_each)\s*=[^\n]*power_on/.test(r.body), `${addr(type, r.name)} se retira al apagar, pero R25 conserva la red`);
    }
  }
});

test("INV-13 · R25 · el plan apagado retira lo efímero, conserva la red y mantiene el estado publicado (R24)", { timeout: TEN_MIN }, () => {
  for (const t of EPHEMERAL) assert.ok(resources(t).length >= 1, `environment no declara ${t}`);
  for (const t of KEPT) assert.ok(resources(t).length >= 1, `environment no declara ${t}`);
  const state = resources("aws_ssm_parameter").filter((p) => /environment\/state/.test(p.body));
  assert.equal(state.length, 1, "falta el parámetro /tesis-spazia/prod/environment/state (R24), o hay más de uno");

  const vars = variables();
  const known: Record<string, string> = { environment: '"prod"' };
  for (const v of ["cdn_enabled", "waf_enabled"]) if (vars.some((x) => x.name === v)) known[v] = "true";
  const neutral: Record<string, string> = { number: "1", bool: "false", string: '"acceptance"' };
  for (const v of vars) if (v.required && !(v.name in known) && v.name !== "power_on" && v.type in neutral) known[v.name] = neutral[v.type];
  const missing = vars.filter((v) => v.required && !(v.name in known) && v.name !== "power_on").map((v) => v.name);
  assert.deepEqual(missing, [], `variables obligatorias sin valor conocido por el escenario: ${missing.join(", ")}`);
  const vblock = (on: boolean) => `  variables {\n    power_on = ${on}\n${Object.entries(known).map(([k, v]) => `    ${k} = ${v}`).join("\n")}\n  }`;

  const off: string[] = [], on: string[] = [];
  const effimeral = [
    ...EPHEMERAL.flatMap((t) => resources(t).map((r) => addr(t, r.name))),
    ...resources("aws_cloudwatch_metric_alarm").map((r) => addr("aws_cloudwatch_metric_alarm", r.name)),
    ...resources("aws_wafv2_web_acl").map((r) => addr("aws_wafv2_web_acl", r.name)),
  ];
  for (const a of effimeral) {
    if (EPHEMERAL.some((t) => a.startsWith(`${t}.`))) {
      on.push(`  assert {\n    condition     = length(${a}[*]) >= 1\n    error_message = ${hcl(`${a}: con power_on=true debe crearse`)}\n  }`);
    }
    off.push(`  assert {\n    condition     = length(${a}[*]) == 0\n    error_message = ${hcl(`${a}: con power_on=false sigue en el plan (R25)`)}\n  }`);
  }
  for (const t of KEPT) for (const r of resources(t)) {
    const a = addr(t, r.name);
    for (const [list, label] of [[on, "encendido"], [off, "apagado"]] as const) {
      list.push(`  assert {\n    condition     = length(${a}[*]) >= 1\n    error_message = ${hcl(`${a}: la red debe existir ${label} (R25)`)}\n  }`);
    }
  }
  const sa = addr("aws_ssm_parameter", state[0].name);
  for (const [list, label] of [[on, "encendido"], [off, "apagado"]] as const) {
    list.push(`  assert {\n    condition     = length(${sa}[*]) == 1\n    error_message = ${hcl(`el estado del entorno debe publicarse ${label} (R24)`)}\n  }`);
  }
  const body = [
    // Mismos datos simulados que usa la IaC en sus pruebas (cuenta de 12 dígitos y partición válidas para los ARN).
    'mock_provider "aws" {\n  mock_data "aws_caller_identity" {\n    defaults = { account_id = "111111111111" }\n  }\n  mock_data "aws_partition" {\n    defaults = { partition = "aws" }\n  }\n  mock_data "aws_iam_policy_document" {\n    defaults = { json = "{\\"Version\\":\\"2012-10-17\\",\\"Statement\\":[]}" }\n  }\n}',
    'mock_provider "aws" {\n  alias = "us_east_1"\n}',
    `run "acceptance_power_on" {\n  command = plan\n${vblock(true)}\n${on.join("\n")}\n}`,
    `run "acceptance_power_off" {\n  command = plan\n${vblock(false)}\n${off.join("\n")}\n}`,
  ].join("\n");

  const work = mkdtempSync(join(ENV_DIR, ".acceptance-"));
  try {
    writeFileSync(join(work, "acceptance.tftest.hcl"), body + "\n");
    const rel = relative(ENV_DIR, work).replace(/\\/g, "/");
    const init = runTofu(["init", "-backend=false", "-input=false", "-no-color"]);
    assert.equal(init.status, 0, `tofu init falló:\n${tail(init.out)}`);
    const run = runTofu(["test", "-no-color", `-test-directory=${rel}`]);
    assert.match(run.out, /run "acceptance_power_on"... pass/, `el plan encendido no pasó:\n${tail(run.out)}`);
    assert.match(run.out, /run "acceptance_power_off"... pass/, `el plan apagado no pasó:\n${tail(run.out)}`);
    assert.equal(run.status, 0, `tofu test terminó con ${run.status}:\n${tail(run.out)}`);
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
});
