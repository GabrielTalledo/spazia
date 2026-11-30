// Presupuesto de paquete de /panel (SPEC-005 R13, SPEC-004 §2.11): kB = 1000 B, gzip nivel 9, solo lo que carga la ruta.
// Lee dist/.vite/manifest.json; solo cuenta los fragmentos estáticos del grafo de entrada.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { gzipSync } from "node:zlib";

export const CAPS_KB = { js: 135, css: 20, font: 51, total: 155 };

/** Compara medidas (en kB) con los topes; devuelve las infracciones en español. */
export function evaluate(sizes, caps = CAPS_KB) {
  const fallas = [];
  for (const clave of ["js", "css", "font"]) {
    if (sizes[clave] > caps[clave]) {
      fallas.push(`${clave}: ${sizes[clave].toFixed(2)} kB supera el tope de ${caps[clave]} kB`);
    }
  }
  const suma = sizes.js + sizes.css;
  if (suma > caps.total) fallas.push(`js+css: ${suma.toFixed(2)} kB supera el tope de ${caps.total} kB`);
  return fallas;
}

/** Archivos del grafo estático de la entrada: js, css y tipografías. */
export function graphFiles(manifest) {
  const clave = Object.keys(manifest).find((k) => manifest[k].isEntry);
  if (!clave) throw new Error("El manifiesto no tiene entrada");
  const vistos = new Set();
  const archivos = { js: new Set(), css: new Set(), font: new Set() };
  const visitar = (k) => {
    if (vistos.has(k)) return;
    vistos.add(k);
    const chunk = manifest[k];
    archivos.js.add(chunk.file);
    for (const c of chunk.css ?? []) archivos.css.add(c);
    for (const a of chunk.assets ?? []) if (/\.woff2?$/.test(a)) archivos.font.add(a);
    for (const i of chunk.imports ?? []) visitar(i);
  };
  visitar(clave);
  return archivos;
}

export function measure(dist, manifest) {
  const gz = (f) => gzipSync(readFileSync(join(dist, f)), { level: 9 }).length / 1000;
  const archivos = graphFiles(manifest);
  const suma = (conj) => [...conj].reduce((n, f) => n + gz(f), 0);
  return { js: suma(archivos.js), css: suma(archivos.css), font: suma(archivos.font) };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const dist = join(import.meta.dirname, "..", "dist");
  const manifest = JSON.parse(readFileSync(join(dist, ".vite", "manifest.json"), "utf8"));
  const m = measure(dist, manifest);
  const k = (n) => n.toFixed(2);
  console.log(
    `/panel (gzip nivel 9, kB=1000 B): js ${k(m.js)} · css ${k(m.css)} · tipografía ${k(m.font)} · js+css ${k(m.js + m.css)}`,
  );
  const fallas = evaluate(m);
  if (fallas.length) {
    for (const f of fallas) console.error(`FALLA ${f}`);
    process.exit(1);
  }
  console.log("Presupuesto cumplido");
}
