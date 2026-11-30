// Soporte de los escenarios protegidos del panel (LOTE-F1-09, SPEC-008). No es un escenario: lo importan los *.spec.ts.
// Compila frontend/ en un directorio temporal, lo sirve con `vite preview` y simula la API a partir de los esquemas de
// contracts/openapi (OpenAPI 1.1.0). Requiere `npm ci` en frontend/ y Chromium de Playwright instalado.
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { createRequire } from "node:module";
import { createServer } from "node:net";
import { mkdtempSync, existsSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import assert from "node:assert/strict";
import { test } from "node:test";

export const ROOT = join(import.meta.dirname, "..", "..", "..");
export const FRONTEND = join(ROOT, "frontend");
const WIN = process.platform === "win32";
const req = createRequire(join(FRONTEND, "package.json"));

export const SPACE_A = { space_id: "11111111-1111-4111-8111-111111111111", name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" };
export const SPACE_B = { space_id: "22222222-2222-4222-8222-222222222222", name: "Cancha Ajena", slug: "cancha-ajena", kind: "court", status: "active" };
export const ZONE = "33333333-3333-4333-8333-333333333333";

export type Mock = {
  /** Estado de /current que se devuelve; se reemplaza para simular el corte del nodo. */
  current: any;
  series: (q: URLSearchParams) => any;
  occupancySeries: (q: URLSearchParams) => any;
  seriesRequests: URLSearchParams[];
  requests: string[];
};

export const minute = (msAgo = 0) => new Date(Math.floor((Date.now() - msAgo) / 60000) * 60000).toISOString();

export function defaultMock(): Mock {
  return {
    current: {
      space_id: SPACE_A.space_id, version: 10, node_online: true,
      variables: [
        { code: "temperature", value: 23.4, category: null, ts: minute(120_000), stale: false, age_s: 120 },
        { code: "uv_index", value: 5, category: "moderate", ts: minute(120_000), stale: false, age_s: 120 },
      ],
      occupancy: { count: 12, count_low: 9, count_high: 15, level: "medium", ts: minute(60_000), quality: "ok" },
    },
    series: () => ({ variable: "temperature", granularity: "hour", unit: "°C", completeness: 1, next_cursor: null, points: [] }),
    occupancySeries: () => ({ zone_id: ZONE, granularity: "hour", next_cursor: null, points: [] }),
    seriesRequests: [], requests: [],
  };
}

function freePort(): Promise<number> {
  return new Promise((ok, ko) => {
    const s = createServer();
    s.listen(0, "127.0.0.1", () => { const p = (s.address() as any).port; s.close(() => ok(p)); });
    s.on("error", ko);
  });
}

let built: Promise<string> | undefined;
function build(): Promise<string> {
  built ??= (async () => {
    assert.ok(existsSync(join(FRONTEND, "node_modules")), "faltan las dependencias: ejecute `npm ci` en frontend/");
    const out = mkdtempSync(join(tmpdir(), "spazia-panel-"));
    const r = spawnSync("npx", ["--no-install", "vite", "build", "--outDir", out, "--emptyOutDir"], { cwd: FRONTEND, encoding: "utf-8", shell: WIN, maxBuffer: 32 << 20 });
    assert.equal(r.status, 0, `vite build falló:\n${(r.stdout + r.stderr).split("\n").slice(-15).join("\n")}`);
    return out;
  })();
  return built;
}

/** Sirve la compilación, abre una página con la API simulada y entrega `page`. Cierra todo al terminar. */
export async function withPanel(
  role: "user" | "operator" | "admin",
  mock: Mock,
  fn: (page: any, base: string) => Promise<void>,
  viewport = { width: 1366, height: 768 },
) {
  const out = await build();
  const port = await freePort();
  const srv: ChildProcess = spawn("npx", ["--no-install", "vite", "preview", "--outDir", out, "--host", "127.0.0.1", "--port", String(port), "--strictPort"], { cwd: FRONTEND, shell: WIN, stdio: "ignore" });
  const base = `http://127.0.0.1:${port}`;
  try {
    for (let i = 0; i < 60; i++) { try { if ((await fetch(base)).ok) break; } catch { /* aún no */ } await new Promise((r) => setTimeout(r, 500)); }
    const { chromium } = req("@playwright/test");
    const browser = await chromium.launch();
    try {
      const ctx = await browser.newContext({ viewport, locale: "es-PE" });
      await ctx.addInitScript(() => window.localStorage.setItem("spazia.session", "1")); // marca de sesión que la web exige antes de consultar /me
      const page = await ctx.newPage();
      await page.route("**/api/v1/**", (route: any) => {
        const u = new URL(route.request().url());
        const p = u.pathname.replace(/^\/api\/v1/, "");
        mock.requests.push(`${route.request().method()} ${p}${u.search}`);
        const json = (body: any, status = 200) => route.fulfill({ status, json: body });
        const problem = (status: number) => json({ type: "about:blank", title: "error", status }, status);
        if (p === "/me") return json({ user_id: "00000000-0000-4000-8000-000000000001", display_name: "Ana Quispe", role, totp_enabled: false, space_ids: [SPACE_A.space_id] });
        if (p === "/spaces") return json({ items: [SPACE_A], next_cursor: null });
        const m = p.match(/^\/spaces\/([^/]+)(\/.*)?$/);
        if (m) {
          const id = m[1], rest = m[2] ?? "";
          if (id !== SPACE_A.space_id && id !== SPACE_A.slug) return problem(403);
          if (rest === "") return json({ ...SPACE_A });
          if (rest === "/variables") return json([{ code: "temperature", unit: "°C", enabled: true, precision: 1 }, { code: "uv_index", unit: "", enabled: true, precision: 0 }]);
          if (rest === "/current") return json(mock.current);
          if (rest === "/series") { mock.seriesRequests.push(u.searchParams); return json(mock.series(u.searchParams)); }
          if (rest === "/occupancy/series") return json(mock.occupancySeries(u.searchParams));
          if (rest === "/stream") return route.abort();
        }
        return problem(404);
      });
      await fn(page, base);
    } finally { await browser.close(); }
  } finally {
    if (WIN) spawnSync("taskkill", ["/pid", String(srv.pid), "/T", "/F"]); else srv.kill();
  }
}

export const bodyText = (page: any): Promise<string> => page.locator("body").innerText();

test("SPEC-008 · soporte · el frontend existe", () => {
  assert.ok(existsSync(join(FRONTEND, "package.json")));
});
