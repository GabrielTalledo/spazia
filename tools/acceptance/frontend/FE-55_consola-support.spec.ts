// Soporte de los escenarios protegidos de la consola /ops/devices (LOTE-F1-10). No es un escenario: lo importan los *.spec.ts.
// Método (igual que FE-96): se trabaja en una COPIA temporal de frontend/ (con node_modules enlazado); allí se compila la web,
// se escriben las sondas de Playwright y la API simulada en el borde de la red, y se ejecutan. Nada se escribe en frontend/.
// Requiere `npm ci` en frontend/ y Chromium de Playwright instalado (`npx playwright install chromium`).
// Entrada: el texto de una sonda (e2e/*.spec.ts de la copia). Salida: estado y cola de la salida del ejecutor.
import { spawnSync } from "node:child_process";
import { cpSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import assert from "node:assert/strict";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const FRONTEND = join(ROOT, "frontend");
const WIN = process.platform === "win32";

/** API simulada (se escribe en la copia como e2e/fake-api.ts). Hace de «servidor»: filtra por rol y espacio, valida y converge. */
const FAKE_API = String.raw`
import type { Page } from "@playwright/test";
export type FakeNode = { node_id: string; display_name: string | null; space_id: string; is_emulated: boolean; online?: boolean };
export type Call = { method: string; path: string; query: URLSearchParams; body: any };
const ts = (offsetMs: number) => new Date(Date.now() + offsetMs).toISOString();

export async function instalar(page: Page, o: {
  role: "operator" | "admin"; visible: FakeNode[]; hidden?: string[]; converge_ms?: number; reject422_once?: boolean;
}) {
  const calls: Call[] = [];
  await page.addInitScript(() => window.localStorage.setItem("spazia.session", "1")); // marca de sesión que la web exige antes de consultar /me
  let desired: any = { schema: "node-config/2", version: 3, sampling: { read_every_s: 10 }, publishing: { every_s: 60, idle_every_s: 300, on_change: true, heartbeat_every_s: 300 } };
  let reportedVersion = 3, putAt = 0, rejected = false;
  const reported = () => ({ config_version: reportedVersion, agent_version: "1.2.0", config_error: null });
  const view = () => {
    if (putAt && Date.now() - putAt >= (o.converge_ms ?? 3000)) reportedVersion = desired.version;
    return { desired, reported: reported(), in_sync: reportedVersion === desired.version };
  };
  const nodo = (n: FakeNode) => ({
    node_id: n.node_id, hardware_model: "Raspberry Pi 5", has_camera: true, status: "active", space_id: n.space_id, online: n.online ?? true,
    agent_version: "1.2.0", config_version: reportedVersion, model_version: "m-1", last_seen_at: ts(-20000), location: null,
    ...(n.display_name ? { display_name: n.display_name } : {}), ...(o.role === "admin" ? { is_emulated: n.is_emulated } : {}),
  });
  const problema = (status: number, extra: object = {}) => ({ status, contentType: "application/problem+json",
    json: { type: "about:blank", title: "Problema", status, correlation_id: "c-1", ...extra } });

  await page.route("**/api/v1/**", async (ruta) => {
    const req = ruta.request(); const url = new URL(req.url()); const path = url.pathname;
    let body: any = null; try { body = req.postDataJSON(); } catch { /* sin cuerpo */ }
    calls.push({ method: req.method(), path, query: url.searchParams, body });
    if ((req.headers()["accept"] ?? "").includes("text/event-stream")) return ruta.fulfill({ status: 200, contentType: "text/event-stream", body: ":ok\n\n" });
    if (path.endsWith("/api/v1/me")) return ruta.fulfill({ json: { user_id: "00000000-0000-4000-8000-000000000001", display_name: "Ana Quispe", role: o.role, totp_enabled: false } });
    if (path.endsWith("/api/v1/nodes")) return ruta.fulfill({ json: { items: o.visible.map(nodo), next_cursor: null } });
    const m = path.match(/\/nodes\/([0-9a-f-]{36})(\/.*)?$/);
    if (!m) return ruta.fulfill({ json: { items: [], next_cursor: null } });
    const [, id, resto = ""] = m;
    const n = o.visible.find((x) => x.node_id === id);
    if (!n) return ruta.fulfill(problema(404));                       // ajeno o inexistente: el núcleo no distingue (INV-05, DLT-037)
    if (resto === "" && req.method() === "GET") return ruta.fulfill({ json: nodo(n) });
    if (resto === "/config" && req.method() === "GET") return ruta.fulfill({ json: view() });
    if (resto === "/config" && req.method() === "PUT") {
      const b = body ?? {};
      if (o.reject422_once && !rejected) { rejected = true; return ruta.fulfill(problema(422, { errors: [{ field: "publishing.every_s", message: "Valor no admitido por el nodo" }] })); }
      if (!(b.version === desired.version + 1)) return ruta.fulfill(problema(409));
      desired = b; putAt = Date.now(); return ruta.fulfill({ status: 202, json: view() });
    }
    if (resto === "/heartbeats/series") {
      const to = Date.parse(url.searchParams.get("to") ?? ts(0)); const from = Date.parse(url.searchParams.get("from") ?? ts(-86400000));
      const k = 120; const points = Array.from({ length: k }, (_, i) => {
        const hueco = i === 40; const v = 55 + (i % 10);
        return { ts: new Date(from + ((to - from) * i) / k).toISOString(), mean: hueco ? null : v, min: hueco ? null : v - 2, max: hueco ? null : v + 3, n: hueco ? 0 : 12 };
      });
      return ruta.fulfill({ json: { variable: url.searchParams.get("metric") ?? "", granularity: "hour", points, completeness: 0.99, next_cursor: null } });
    }
    if (resto === "/heartbeats") return ruta.fulfill({ json: { items: [{ ts: ts(-20000), uptime_s: 3600, cpu_pct: 20, mem_pct: 40, disk_pct: 30, soc_temp_c: 58, throttled: false, queue_depth: 2, link_type: "wifi", rssi_dbm: -60, inference_p95_ms: 90, valid_capture_ratio: 0.98 }], next_cursor: null } });
    if (resto === "/events") return ruta.fulfill({ json: { items: [{ message_type: "event", kind: "service_restarted", detail: {}, sent_at: ts(-60000), received_at: ts(-59000) }], next_cursor: null } });
    return ruta.fulfill({ json: { items: [], next_cursor: null } });
  });
  return { calls, puts: () => calls.filter((c) => c.method === "PUT") };
}

export const UUID_A = "11111111-1111-4111-8111-111111111111";
export const UUID_B = "22222222-2222-4222-8222-222222222222";
export const UUID_AJENO = "33333333-3333-4333-8333-333333333333";
export const SPACE_PROPIO = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
export const SPACE_AJENO = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb";
`;

let built: string | null = null;
let builtRoot: string | null = null;

/** Compila la web una vez por proceso en una copia temporal; devuelve su ruta. */
function copiaCompilada(): string {
  if (built && existsSync(built)) return built;
  assert.ok(existsSync(join(FRONTEND, "package.json")), "no existe frontend/package.json");
  assert.ok(existsSync(join(FRONTEND, "node_modules")), "faltan las dependencias: ejecute `npm ci` en frontend/");
  // La copia vive en <tmp>/<raiz>/frontend para que las rutas relativas a ../contracts del producto resuelvan igual que en el repositorio.
  const raiz = mkdtempSync(join(tmpdir(), "spazia-consola-"));
  mkdirSync(join(raiz, "frontend"));
  const work = join(raiz, "frontend");
  if (existsSync(join(ROOT, "contracts"))) cpSync(join(ROOT, "contracts"), join(raiz, "contracts"), { recursive: true });
  cpSync(FRONTEND, work, { recursive: true, filter: (s) => !/[\\/](node_modules|dist|coverage|\.resultados)([\\/]|$)/.test(s) });
  symlinkSync(join(FRONTEND, "node_modules"), join(work, "node_modules"), WIN ? "junction" : "dir");
  writeFileSync(join(work, "e2e", "fake-api.ts"), FAKE_API);
  // Puerto propio para la copia: evita chocar con otra ejecución de Playwright que use el 4173 del producto.
  const cfg = join(work, "playwright.config.ts");
  if (existsSync(cfg)) writeFileSync(cfg, readFileSync(cfg, "utf-8").replaceAll("4173", "4391"));
  const b = spawnSync("npm", ["run", "build"], { cwd: work, encoding: "utf-8", shell: WIN, maxBuffer: 64 << 20 });
  assert.equal(b.status, 0, `la copia de frontend/ no compila: ${(b.stdout + b.stderr).slice(-700)}`);
  built = work;
  builtRoot = raiz;
  return work;
}

/** Escribe la sonda en la copia y la ejecuta con Playwright. Devuelve estado y cola de la salida (≤ 1500 caracteres). */
export function correrSonda(nombre: string, fuente: string): { status: number | null; cola: string } {
  const work = copiaCompilada();
  writeFileSync(join(work, "e2e", `${nombre}.spec.ts`), fuente);
  const r = spawnSync("npx", ["--no-install", "playwright", "test", `e2e/${nombre}.spec.ts`, "--reporter=line"], {
    cwd: work, encoding: "utf-8", shell: WIN, maxBuffer: 64 << 20, env: { ...process.env, CI: "1" },
  });
  const util = (r.stdout + r.stderr).split(/\r?\n/).filter((l) => !l.includes("[WebServer]")).join("\n");
  return { status: r.status, cola: util.slice(-1500) };
}

process.on("exit", () => { if (builtRoot) rmSync(builtRoot, { recursive: true, force: true }); });
