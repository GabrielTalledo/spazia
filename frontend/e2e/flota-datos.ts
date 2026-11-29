// Datos y rutas simuladas en el borde de la red para las pruebas de la flota de F5 (LOTE-F5-04): salud, certificados,
// actualización por etapas y modos con las formas del contrato `spazia-api`.
import type { Page } from "@playwright/test";
import type { components } from "../src/api/schema";
import { ESPACIO_ID, conPanel, conSesion, type Rol } from "./apoyo";

type Schemas = components["schemas"];
type Modo = Schemas["NodeModeChange"]["mode"];

export const OTRO_ESPACIO = "00000000-0000-4000-8000-0000000000a2";
export const idNodo = (n: number) => `00000000-0000-4000-8000-0000000000b${n}`;
const hace = (min: number) => new Date(Date.now() - min * 60_000).toISOString();
const enDias = (d: number) => new Date(Date.now() + d * 86_400_000).toISOString();
const huella = (n: number) => String(n).repeat(64);

const nodo = (n: number, p: Partial<Schemas["Node"]> = {}): Schemas["Node"] => ({
  node_id: idNodo(n),
  hardware_model: "rpi5",
  has_camera: true,
  is_emulated: n === 3,
  status: "active",
  space_id: ESPACIO_ID,
  online: n !== 2,
  agent_version: "1.4.2",
  config_version: 3,
  config_sync: "in_sync",
  last_seen_at: hace(1),
  display_name: ["Nodo de la entrada", "Nodo de las gradas", "Nodo del patio"][n - 1],
  queue_depth: 0,
  quarantine_state: null,
  mode: "normal",
  mode_source: "default",
  fleet_group: n === 1 ? "canary" : "general",
  cert_not_after: enDias(n * 12),
  ...p,
});

const conteos = {
  total: 3,
  online: 2,
  offline: 1,
  with_alarm: 1,
  outdated_agent: 1,
  cert_expiring: 2,
  quarantined: 0,
  maintenance: 0,
};

export const SALUD: Schemas["FleetHealth"] = {
  ...conteos,
  latest_agent_version: "1.5.0",
  computed_at: hace(0),
  by_space: [
    { space_id: ESPACIO_ID, space_name: "Cancha Norte", ...conteos },
    {
      space_id: OTRO_ESPACIO,
      space_name: "Piscina",
      ...conteos,
      total: 1,
      online: 1,
      offline: 0,
      with_alarm: 0,
      outdated_agent: 0,
      cert_expiring: 0,
    },
  ],
};

const certificado = (
  n: number,
  dias: number,
  p: Partial<Schemas["NodeCertificate"]> = {},
): Schemas["NodeCertificate"] => ({
  certificate_id: huella(n),
  node_id: idNodo(n),
  status: "active",
  not_before: enDias(dias - 365),
  not_after: enDias(dias),
  days_left: dias,
  activated_at: enDias(dias - 365),
  revoked_at: null,
  revoke_reason: null,
  ...p,
});

const perfil = (mode: Modo, reading: number, beat: number, capture: number | null): Schemas["NodeModeProfile"] => ({
  mode,
  reading_interval_s: reading,
  heartbeat_interval_s: beat,
  capture_interval_s: capture,
  display_template: mode === "normal" ? "standard" : mode,
  version: 1,
});

const rotacion = (status: Schemas["CertificateRotation"]["status"]): Schemas["CertificateRotation"] => ({
  rotation_id: "00000000-0000-4000-8000-0000000000d1",
  node_id: idNodo(2),
  trigger: "manual",
  status,
  old_certificate_id: huella(2),
  new_certificate_id: status === "succeeded" ? huella(7) : null,
  failure_code: null,
  created_at: hace(0),
  finished_at: status === "succeeded" ? hace(0) : null,
});

const despliegue = (
  state: Schemas["AgentDeployment"]["state"],
  p: Partial<Schemas["AgentDeployment"]> = {},
): Schemas["AgentDeployment"] => ({
  agent_deployment_id: "00000000-0000-4000-8000-0000000000d2",
  version: "1.5.0",
  abort_failure_ratio: 0.1,
  abort_threshold_pct: 10,
  promotion: "manual",
  state,
  abort_reason: null,
  stages: [
    { stage: 1, node_ids: [idNodo(1)], status: "succeeded", failed_count: 0, total_count: 1 },
    {
      stage: 2,
      node_ids: [idNodo(2), idNodo(3)],
      status: state === "aborted" ? "aborted" : state === "in_progress" ? "in_progress" : "pending",
      failed_count: 0,
      total_count: 2,
    },
  ],
  nodes: [
    { node_id: idNodo(1), stage: 1, status: "active" },
    { node_id: idNodo(2), stage: 2, status: state === "aborted" ? "aborted" : "sent" },
    { node_id: idNodo(3), stage: 2, status: state === "aborted" ? "aborted" : "sent" },
  ],
  ...p,
});

export interface Registro {
  rotaciones: string[];
  modos: { url: string; body: unknown }[];
  perfiles: unknown[];
  acciones: string[];
}

export interface Opciones {
  demora?: number;
  vacia?: boolean;
  fallo?: boolean;
  conflicto?: boolean;
}

export async function conFlotaF5(page: Page, rol: Rol, op: Opciones = {}): Promise<Registro> {
  const reg: Registro = { rotaciones: [], modos: [], perfiles: [], acciones: [] };
  const esperar = () => new Promise((r) => setTimeout(r, op.demora ?? 0));
  const modos = new Map<string, Modo>();
  let segundoFactor = false;
  let estado: Schemas["AgentDeployment"]["state"] = "awaiting_promotion";
  const actuales = () =>
    [1, 2, 3].map((n) => {
      const m = modos.get(idNodo(n));
      return nodo(n, m ? { mode: m, mode_source: "node" } : {});
    });
  await conSesion(page, rol);
  await conPanel(page);
  await page.route("**/api/v1/spaces**", async (ruta) => {
    const req = ruta.request();
    if (req.method() === "PUT") {
      reg.modos.push({ url: req.url(), body: req.postDataJSON() });
      const mode = (req.postDataJSON() as { mode: Modo }).mode;
      const json: Schemas["SpaceModeResult"] = {
        space_id: ESPACIO_ID,
        mode,
        nodes: [1, 2].map((n) => ({
          node_id: idNodo(n),
          mode,
          mode_source: "space",
          applied: false,
          changed_at: hace(0),
        })),
        skipped: [{ node_id: idNodo(3), reason: "node_override" }],
      };
      return ruta.fulfill({ json });
    }
    await esperar();
    return ruta.fulfill({
      json: {
        items: [
          { space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" },
          { space_id: OTRO_ESPACIO, name: "Piscina", slug: "piscina", kind: "pool", status: "active" },
        ],
        next_cursor: null,
      },
    });
  });
  await page.route("**/api/v1/nodes**", async (ruta) => {
    const req = ruta.request();
    const url = new URL(req.url());
    const [, id, resto = ""] = /\/nodes\/([^/]+)\/?(.*)$/.exec(url.pathname) ?? [];
    await esperar();
    if (!id) return ruta.fulfill({ json: { items: op.vacia ? [] : actuales(), next_cursor: null } });
    if (resto === "mode") {
      const mode = (req.postDataJSON() as { mode: Modo }).mode;
      reg.modos.push({ url: req.url(), body: req.postDataJSON() });
      modos.set(id, mode);
      return ruta.fulfill({ json: { node_id: id, mode, mode_source: "node", applied: false, changed_at: hace(0) } });
    }
    if (resto === "certificates")
      return ruta.fulfill({
        json: {
          items: [
            certificado(2, 24),
            certificado(6, -200, { status: "revoked", revoked_at: hace(9000), revoke_reason: "rotated" }),
          ],
        },
      });
    if (resto === "certificate/rotate") {
      if (!segundoFactor) {
        segundoFactor = true;
        return ruta.fulfill({ status: 403, json: { title: "x", status: 403, code: "totp_required" } });
      }
      reg.rotaciones.push(id);
      return ruta.fulfill({ status: 202, json: rotacion("requested") });
    }
    if (resto.startsWith("certificate-rotations/")) return ruta.fulfill({ json: rotacion("succeeded") });
    return ruta.fulfill({ json: actuales().find((n) => n.node_id === id) ?? nodo(1) });
  });
  await page.route("**/api/v1/fleet/health", async (ruta) => {
    await esperar();
    if (op.fallo) return ruta.fulfill({ status: 500, json: { title: "x", status: 500 } });
    const vacia = { ...SALUD, total: 0, by_space: [] };
    return ruta.fulfill({ json: op.vacia ? vacia : SALUD });
  });
  await page.route("**/api/v1/fleet/certificates**", async (ruta) => {
    await esperar();
    const items = op.vacia ? [] : [certificado(1, 120), certificado(2, 24), certificado(3, 5)];
    return ruta.fulfill({ json: { items, next_cursor: null } });
  });
  await page.route("**/api/v1/node-mode-profiles**", async (ruta) => {
    const req = ruta.request();
    if (req.method() === "PUT") {
      reg.perfiles.push(req.postDataJSON());
      if (op.conflicto)
        return ruta.fulfill({ status: 409, json: { title: "x", status: 409, code: "version_conflict" } });
      return ruta.fulfill({ json: perfil("event", 20, 60, 60) });
    }
    await esperar();
    return ruta.fulfill({
      json: [perfil("normal", 60, 60, 300), perfil("event", 30, 60, 60), perfil("maintenance", 300, 120, null)],
    });
  });
  await page.route("**/api/v1/agent-deployments**", async (ruta) => {
    const camino = new URL(ruta.request().url()).pathname;
    const accion = /\/(promote|abort)$/.exec(camino)?.[1];
    if (accion) {
      reg.acciones.push(accion);
      estado = accion === "promote" ? "in_progress" : "aborted";
      return ruta.fulfill({ json: despliegue(estado, accion === "abort" ? { abort_reason: "manual" } : {}) });
    }
    const actual = despliegue(estado, estado === "aborted" ? { abort_reason: "manual" } : {});
    if (camino.endsWith("/agent-deployments")) return ruta.fulfill({ json: { items: [actual] } });
    return ruta.fulfill({ json: actual });
  });
  await page.route("**/api/v1/auth/sessions/totp", (ruta) => ruta.fulfill({ status: 204, body: "" }));
  return reg;
}
