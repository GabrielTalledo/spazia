// Humo de la interfaz (SPEC-005 T7): sirve la compilación y la recorre a 390 px con la sesión interceptada.
import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "e2e",
  outputDir: "e2e/.resultados",
  reporter: [["list"]],
  use: { baseURL: "http://127.0.0.1:4173", viewport: { width: 390, height: 800 }, locale: "es-PE" },
  webServer: {
    command: "npx vite preview --host 127.0.0.1 --port 4173 --strictPort",
    url: "http://127.0.0.1:4173",
    reuseExistingServer: !process.env.CI,
  },
});
