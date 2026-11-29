// Configuración de Vite y Vitest: manifiesto para medir el presupuesto (R13), guion previo al pintado en línea con su hash en la CSP
// (SPEC-003 §2.6, R35), cabecera CSP en la vista previa y proxy a la API.
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { fileURLToPath } from "node:url";
import type { Plugin } from "vite";
import { defineConfig } from "vitest/config";
import { checkHtml, prepaintSource, readPolicy, serialize } from "./csp/policy.mjs";

/**
 * Inserta src/theme/prepaint.js en línea para aplicar las preferencias antes del primer pintado (SPEC-004 R2) y, en la
 * construcción, falla si el hash del guion insertado no figura en csp/content-security-policy.json (R35).
 */
function prepaint(): Plugin {
  const guion = prepaintSource();
  return {
    name: "spazia-prepaint",
    transformIndexHtml: (html) => html.replace("<!--prepaint-->", `<script>${guion}</script>`),
    generateBundle: {
      // Tras el HTML final de Vite: se comprueba el contenido exacto que se publica.
      order: "post",
      handler(_opciones, bundle) {
        const policy = readPolicy();
        for (const archivo of Object.values(bundle)) {
          if (archivo.type !== "asset" || !archivo.fileName.endsWith(".html")) continue;
          const fallas = checkHtml(String(archivo.source), policy);
          if (fallas.length > 0) this.error(fallas.join("\n"));
        }
      },
    },
  };
}

// Fragmentos que la entrada ya cargó cuando se pide cualquier vista diferida: listarlos en la precarga solo pesa (OC-03).
const alreadyLoaded = new Set<string>();

function entryGraph(): Plugin {
  return {
    name: "spazia-entry-graph",
    // Cada compilación (--watch, varias salidas) parte de cero: lo anotado en la anterior no vale para esta.
    buildStart: () => alreadyLoaded.clear(),
    generateBundle: {
      order: "pre",
      handler(_opciones, bundle) {
        const visitar = (archivo: string) => {
          const chunk = bundle[archivo];
          if (alreadyLoaded.has(archivo) || chunk?.type !== "chunk") return;
          alreadyLoaded.add(archivo);
          chunk.imports.forEach(visitar);
        };
        for (const c of Object.values(bundle)) if (c.type === "chunk" && c.isEntry) visitar(c.fileName);
      },
    },
  };
}

export default defineConfig({
  plugins: [react(), tailwindcss(), prepaint(), entryGraph()],
  // Los estilos de bloqueo de desplazamiento de Radix van por hoja construida: la CSP rechaza el <style> en línea.
  resolve: {
    alias: { "react-style-singleton": fileURLToPath(new URL("./src/lib/styleSingleton.ts", import.meta.url)) },
  },
  build: {
    manifest: true,
    target: "es2022",
    // Sin recursos en línea: font-src e img-src de la CSP no admiten data: para fuentes y se evita depender de ello.
    assetsInlineLimit: 0,
    // Margen del paquete inicial: los navegadores de es2022 precargan módulos sin relleno, la precarga de cada vista
    // omite lo ya cargado y los fragmentos se nombran solo por su huella.
    modulePreload: {
      polyfill: false,
      resolveDependencies: (_archivo, deps, { hostType }) =>
        hostType === "js" ? deps.filter((d) => !alreadyLoaded.has(d)) : deps,
    },
    rolldownOptions: { output: { chunkFileNames: "assets/[hash].js" } },
  },
  server: { port: 5173, proxy: { "/api": "http://localhost:8080" } },
  preview: { headers: { "Content-Security-Policy": serialize(readPolicy()) } },
  test: {
    environment: "jsdom",
    include: ["src/**/*.test.{ts,tsx}", "eslint-rules/**/*.test.js", "scripts/**/*.test.mjs"],
  },
});
