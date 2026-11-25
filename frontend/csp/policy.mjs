// Política de seguridad de contenido de la web (SPEC-003 §2.6, R35): lectura del archivo único, hash del guion previo al pintado y cabecera.
// La usan vite.config.ts (construcción y vista previa), csp/hash.mjs (npm run csp:hash) y la prueba de deriva; la CDN lee el mismo JSON.
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const DIR = dirname(fileURLToPath(import.meta.url));
export const POLICY_PATH = join(DIR, "content-security-policy.json");
export const PREPAINT_PATH = join(DIR, "..", "src", "theme", "prepaint.js");

/** Lee la política versionada. */
export function readPolicy(ruta = POLICY_PATH) {
  return JSON.parse(readFileSync(ruta, "utf8"));
}

/** Contenido exacto que se inserta en línea: el guion con finales de línea LF, igual en Windows y Linux. */
export function prepaintSource(ruta = PREPAINT_PATH) {
  return readFileSync(ruta, "utf8").replace(/\r\n/g, "\n");
}

/** Fuente CSP del hash SHA-256 de un texto, p. ej. 'sha256-AbC…='. */
export function hashSource(texto) {
  return `'sha256-${createHash("sha256").update(texto, "utf8").digest("base64")}'`;
}

/** Fuentes de hash declaradas en script-src. */
export function declaredHashes(policy) {
  const script = policy.directives.find((d) => d.name === "script-src");
  return script ? script.sources.filter((s) => s.startsWith("'sha256-")) : [];
}

/** Valor de la cabecera Content-Security-Policy en el orden del archivo. */
export function serialize(policy) {
  return policy.directives.map((d) => [d.name, ...d.sources].join(" ")).join("; ");
}

/** Cuerpos de los guiones en línea (sin src) de un HTML. */
export function inlineScripts(html) {
  const re = /<script\b(?![^>]*\bsrc=)[^>]*>([\s\S]*?)<\/script>/gi;
  return [...html.matchAll(re)].map((m) => m[1]);
}

/** Diferencias entre los guiones en línea de un HTML y la política; vacío si coinciden. */
export function checkHtml(html, policy) {
  const declarados = declaredHashes(policy);
  const fallas = inlineScripts(html)
    .map(hashSource)
    .filter((h) => !declarados.includes(h))
    .map(
      (h) =>
        `CSP: el guion en línea tiene hash ${h}, que no figura en script-src de csp/content-security-policy.json (${declarados.join(" ") || "sin hash"}); ejecuta npm run csp:hash`,
    );
  if (serialize(policy).includes("'unsafe-inline'"))
    fallas.push("CSP: la política no admite 'unsafe-inline' (SPEC-003 §2.6)");
  return fallas;
}

/** Reescribe el hash de script-src con el del guion actual; devuelve el hash. */
export function updatePolicyHash(ruta = POLICY_PATH, rutaGuion = PREPAINT_PATH) {
  const policy = readPolicy(ruta);
  const hash = hashSource(prepaintSource(rutaGuion));
  const script = policy.directives.find((d) => d.name === "script-src");
  script.sources = [...script.sources.filter((s) => !s.startsWith("'sha256-")), hash];
  writeFileSync(ruta, `${JSON.stringify(policy, null, 2)}\n`);
  return hash;
}
