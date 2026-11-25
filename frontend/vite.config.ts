// Configuración de Vite y Vitest: manifiesto para medir el presupuesto (R13), guion previo al pintado en línea y proxy a la API.
import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import { readFileSync } from "node:fs";
import type { Plugin } from "vite";
import { defineConfig } from "vitest/config";

/** Inserta src/theme/prepaint.js en línea para que las preferencias estén aplicadas antes del primer pintado (R2). */
function prepaint(): Plugin {
  const guion = readFileSync(new URL("./src/theme/prepaint.js", import.meta.url), "utf8");
  return {
    name: "spazia-prepaint",
    transformIndexHtml: (html) => html.replace("<!--prepaint-->", `<script>${guion}</script>`),
  };
}

export default defineConfig({
  plugins: [react(), tailwindcss(), prepaint()],
  build: { manifest: true, target: "es2022" },
  server: { port: 5173, proxy: { "/api": "http://localhost:8080" } },
  test: {
    environment: "jsdom",
    include: ["src/**/*.test.{ts,tsx}", "eslint-rules/**/*.test.js", "scripts/**/*.test.mjs"],
  },
});
