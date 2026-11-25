// PV-07 / RNF-13 · Cabeceras de seguridad de la web en la política de respuesta de la CDN (SPEC-003 R35, §2.6; INV-14 por la CDN).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/infra/PV-07_RNF-13_cdn-security-headers.spec.ts
// Requiere OpenTofu (`tofu`) en el PATH. Caja negra sobre el conjunto `environment`: localiza la política de cabeceras de
// respuesta que declara la CSP, genera fuera del repositorio una prueba de `tofu test` con proveedor simulado (sin cuenta
// ni red de AWS; vive solo durante la corrida) y afirma cada cabecera de §2.6 y que la CSP desplegada es la del archivo único de la web.
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { existsSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join, relative } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const ENV_DIR = join(ROOT, "infra", "tofu", "environment");
const POLICY_FILE = join(ROOT, "frontend", "csp", "content-security-policy.json");
const TEN_MIN = 600_000;

type Csp = Map<string, string[]>;

// §2.6: valor exacto por directiva; img-src admite además orígenes https de teselas (pregunta abierta del lote).
const SPEC_EXACT: Record<string, string[]> = {
  "default-src": ["'self'"], "style-src": ["'self'"], "connect-src": ["'self'"], "font-src": ["'self'"],
  "frame-ancestors": ["'none'"], "base-uri": ["'none'"], "form-action": ["'self'"], "object-src": ["'none'"],
};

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
  const hashes = script.filter((v) => /^'sha256-[A-Za-z0-9+/]{43}='$/.test(v));
  assert.ok(hashes.length >= 1, `${origin}: script-src sin hash sha256 del guion previo al pintado`);
  assert.equal(script.length, hashes.length + 1, `${origin}: script-src admite fuentes fuera de 'self' y los hash`);
  const img = csp.get("img-src") ?? [];
  for (const v of ["'self'", "data:", "blob:"]) assert.ok(img.includes(v), `${origin}: img-src sin ${v}`);
  for (const v of img.filter((x) => !["'self'", "data:", "blob:"].includes(x))) {
    assert.match(v, /^https:\/\/[^*\s]+$/i, `${origin}: img-src admite ${v} (solo orígenes https de teselas)`);
  }
}

// Forma normalizada (directivas y valores ordenados) idéntica a la que calcula la expresión HCL de abajo.
function normalized(csp: Csp): string[] {
  return [...csp].map(([d, v]) => [d, ...v].sort().join(" ")).sort();
}

function tfFiles(): string[] {
  return readdirSync(ENV_DIR).filter((f) => f.endsWith(".tf")).map((f) => readFileSync(join(ENV_DIR, f), "utf-8"));
}

// Devuelve el bloque `resource "tipo" "nombre" { ... }` completo (conteo de llaves).
function resourceBlocks(src: string, type: string): { name: string; body: string }[] {
  const out: { name: string; body: string }[] = [];
  const re = new RegExp(`resource\\s+"${type}"\\s+"([\\w-]+)"\\s*\\{`, "g");
  for (let m; (m = re.exec(src)); ) {
    let depth = 1, i = re.lastIndex;
    while (i < src.length && depth > 0) { if (src[i] === "{") depth++; else if (src[i] === "}") depth--; i++; }
    out.push({ name: m[1], body: src.slice(m.index, i) });
  }
  return out;
}

// Variables declaradas: si son obligatorias (sin valor por defecto) y su tipo primitivo, si lo declaran.
function variables(src: string): { name: string; required: boolean; type: string }[] {
  const out: { name: string; required: boolean; type: string }[] = [];
  const re = /variable\s+"([\w-]+)"\s*\{/g;
  for (let m; (m = re.exec(src)); ) {
    let depth = 1, i = re.lastIndex;
    while (i < src.length && depth > 0) { if (src[i] === "{") depth++; else if (src[i] === "}") depth--; i++; }
    const block = src.slice(re.lastIndex, i);
    out.push({ name: m[1], required: !/^\s*default\s*=/m.test(block), type: block.match(/^\s*type\s*=\s*(\w+)\s*$/m)?.[1] ?? "" });
  }
  return out;
}

const hcl = (s: string) => JSON.stringify(s).replace(/\$\{/g, "$${").replace(/%\{/g, "%%{");

function runTofu(args: string[]) {
  const r = spawnSync("tofu", args, { cwd: ENV_DIR, encoding: "utf-8", maxBuffer: 32 << 20 });
  return { status: r.status, out: `${r.stdout ?? ""}\n${r.stderr ?? ""}${r.error ? `\n${r.error.message}` : ""}` };
}

function tail(text: string, n = 25): string {
  return text.split("\n").filter((l) => l.trim()).slice(-n).join("\n");
}

test("PV-07 · R35 · el archivo único de la política cumple §2.6 y no admite 'unsafe-inline'", () => {
  assertSpecCsp(readPolicy(), "archivo de la política");
});

test("PV-07 · R35 · la política de cabeceras de respuesta de la CDN declara cada cabecera de §2.6 y la CSP del archivo", { timeout: TEN_MIN }, () => {
  const csp = readPolicy();
  assert.ok(existsSync(ENV_DIR), "no existe infra/tofu/environment");
  const src = tfFiles().join("\n");
  const policies = resourceBlocks(src, "aws_cloudfront_response_headers_policy");
  assert.ok(policies.length >= 1, "environment no declara una política de cabeceras de respuesta de la CDN");
  const web = policies.find((p) => /content_security_policy/.test(p.body));
  assert.ok(web, "ninguna política de cabeceras de respuesta de la CDN declara la Content-Security-Policy");

  const vars = variables(src);
  const known: Record<string, string> = { environment: '"prod"' };
  for (const v of ["cdn_enabled", "power_on", "waf_enabled"]) if (vars.some((x) => x.name === v)) known[v] = "true";
  // Las obligatorias ajenas a las cabeceras (umbrales de alarma, etc.) reciben un valor neutro de su tipo.
  const neutral: Record<string, string> = { number: "1", bool: "false", string: '"acceptance"' };
  for (const v of vars) if (v.required && !(v.name in known) && v.type in neutral) known[v.name] = neutral[v.type];
  const missing = vars.filter((v) => v.required && !(v.name in known)).map((v) => v.name);
  assert.deepEqual(missing, [], `variables obligatorias sin valor conocido por el escenario: ${missing.join(", ")}`);

  const R = `aws_cloudfront_response_headers_policy.${web.name}`;
  const P = `one(${R}[*])`;
  const SH = `${P}.security_headers_config[0]`;
  const custom = `[for i in try(${P}.custom_headers_config[0].items, []) : "\${lower(trimspace(i.header))}=\${replace(lower(i.value), " ", "")}"]`;
  const cspExpr = `sort([for d in compact([for p in split(";", ${SH}.content_security_policy[0].content_security_policy) : trimspace(p)]) : join(" ", sort(compact(split(" ", d))))])`;
  const asserts: [string, string][] = [
    [`length(${R}[*]) == 1`, "con la CDN encendida no se crea exactamente una política de cabeceras para la web"],
    [`try(${SH}.strict_transport_security[0].access_control_max_age_sec == 31536000, false)`, "Strict-Transport-Security sin max-age=31536000"],
    [`try(${SH}.strict_transport_security[0].include_subdomains == true, false)`, "Strict-Transport-Security sin includeSubDomains"],
    [`try(length(${SH}.content_type_options) == 1, false)`, "falta X-Content-Type-Options: nosniff"],
    [`try(${SH}.referrer_policy[0].referrer_policy == "strict-origin-when-cross-origin", false)`, "Referrer-Policy distinta de strict-origin-when-cross-origin"],
    [`contains(${custom}, "permissions-policy=camera=(),microphone=(),geolocation=(self)")`, "Permissions-Policy distinta de §2.6"],
    [`contains(${custom}, "cross-origin-opener-policy=same-origin")`, "falta Cross-Origin-Opener-Policy: same-origin"],
    [`contains(${custom}, "cross-origin-resource-policy=same-origin")`, "falta Cross-Origin-Resource-Policy: same-origin"],
    [`try(jsonencode(${cspExpr}) == ${hcl(JSON.stringify(normalized(csp)))}, false)`, "la Content-Security-Policy de la CDN no es la del archivo único de la política"],
  ];
  const body = [
    // Mismos datos simulados que usa la IaC en sus pruebas (cuenta de 12 dígitos y partición válidas para los ARN).
    'mock_provider "aws" {\n  mock_data "aws_caller_identity" {\n    defaults = { account_id = "111111111111" }\n  }\n  mock_data "aws_partition" {\n    defaults = { partition = "aws" }\n  }\n  mock_data "aws_iam_policy_document" {\n    defaults = { json = "{\\"Version\\":\\"2012-10-17\\",\\"Statement\\":[]}" }\n  }\n}',
    'mock_provider "aws" {\n  alias = "us_east_1"\n}',
    'run "acceptance_cdn_headers" {\n  command = plan',
    `  variables {\n${Object.entries(known).map(([k, v]) => `    ${k} = ${v}`).join("\n")}\n  }`,
    ...asserts.map(([c, e]) => `  assert {\n    condition     = ${c}\n    error_message = ${hcl(e)}\n  }`),
    "}",
  ].join("\n");

  // OpenTofu solo busca pruebas bajo el directorio del conjunto: carpeta efímera dentro de él, borrada al terminar.
  const work = mkdtempSync(join(ENV_DIR, ".acceptance-"));
  try {
    writeFileSync(join(work, "acceptance.tftest.hcl"), body + "\n");
    const rel = relative(ENV_DIR, work).replace(/\\/g, "/");
    const init = runTofu(["init", "-backend=false", "-input=false", "-no-color"]);
    assert.equal(init.status, 0, `tofu init falló:\n${tail(init.out)}`);
    const run = runTofu(["test", "-no-color", `-test-directory=${rel}`]);
    assert.match(run.out, /run "acceptance_cdn_headers"... pass/, `tofu test del escenario no pasó:\n${tail(run.out)}`);
    assert.equal(run.status, 0, `tofu test terminó con ${run.status}:\n${tail(run.out)}`);
  } finally {
    rmSync(work, { recursive: true, force: true });
  }
});
