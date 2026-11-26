// Apoyo común de las pruebas de extremo a extremo: la sesión se intercepta en el borde de la red.
import type { Page } from "@playwright/test";

export type Rol = "user" | "operator" | "admin";

/** Responde /api/v1/me con una sesión del rol pedido, sin núcleo detrás. */
export async function conSesion(page: Page, rol: Rol) {
  await page.route("**/api/v1/me", (ruta) =>
    ruta.fulfill({
      json: {
        user_id: "00000000-0000-4000-8000-000000000001",
        display_name: "Ana Quispe",
        role: rol,
        totp_enabled: false,
      },
    }),
  );
  // Preferencias del perfil (F2): sin copia guardada, la interfaz conserva las locales.
  await page.route("**/api/v1/me/preferences", (ruta) =>
    ruta.fulfill({ json: { stored: false, version: 0, values: {} } }),
  );
}

export const ESPACIO_ID = "00000000-0000-4000-8000-0000000000a1";
export const ESPACIO_SLUG = "cancha-norte";

export interface OpcionesPanel {
  /** La temperatura llega sin valor, marcada vencida y con su edad. */
  sinTemperatura?: boolean;
  /** Sin conteo de personas (INV-03). */
  sinConteo?: boolean;
  /** Calidad del conteo; omitida, el panel usa la cobertura. */
  calidad?: "ok" | "low_confidence" | null;
  /** Cuenta las peticiones por ruta para medir el reposo (OC-03). */
  peticiones?: Record<string, number>;
}

const VARIABLES = [
  {
    code: "uv_index",
    unit: "",
    enabled: true,
    precision: 0,
    categories: [{ code: "high", label: "Alto", color: "#f85900" }],
  },
  { code: "temp_c", unit: "°C", enabled: true, precision: 1 },
  { code: "rh", unit: "%", enabled: true, precision: 0 },
];

/** Puntos por hora (o por minuto/día según el tramo), como los entrega el servidor: ≤ 500 y con un hueco. */
function puntos(desde: number, hasta: number, valor: (i: number) => number) {
  const tramo = hasta - desde;
  const paso = tramo <= 500 * 60_000 ? 60_000 : tramo <= 500 * 3_600_000 ? 3_600_000 : 86_400_000;
  const gran = paso === 60_000 ? "minute" : paso === 3_600_000 ? "hour" : "day";
  const lista = [];
  for (let t = desde, i = 0; t < hasta; t += paso, i++) {
    const hueco = i % 17 === 5;
    lista.push({ ts: new Date(t).toISOString(), v: hueco ? null : valor(i), n: hueco ? 0 : 12 });
  }
  return { gran, lista };
}

/** Simula la API del panel en el borde de la red: espacios, variables, estado, series y flujo. */
export async function conPanel(page: Page, op: OpcionesPanel = {}) {
  const cuenta = (ruta: string) => {
    if (op.peticiones) op.peticiones[ruta] = (op.peticiones[ruta] ?? 0) + 1;
  };
  await page.route("**/api/v1/stream", (ruta) =>
    ruta.fulfill({ status: 200, contentType: "text/event-stream", body: "retry: 3600000\n\n" }),
  );
  await page.route("**/api/v1/spaces**", async (ruta) => {
    const url = new URL(ruta.request().url());
    const camino = url.pathname.replace("/api/v1/spaces", "");
    cuenta(camino || "/");
    const resumen = {
      space_id: ESPACIO_ID,
      name: "Cancha Norte",
      slug: ESPACIO_SLUG,
      kind: "court",
      status: "active",
    };
    if (camino === "") return ruta.fulfill({ json: { items: [resumen], next_cursor: null } });
    if (camino === `/${ESPACIO_ID}`)
      return ruta.fulfill({
        json: {
          ...resumen,
          capacity: 120,
          timezone: "America/Lima",
          occupancy_low: 20,
          occupancy_high: 60,
          public_data_enabled: true,
        },
      });
    if (camino.endsWith("/variables")) return ruta.fulfill({ json: VARIABLES });
    // Disponibilidad del día (reservas de hoy en la columna lateral, F2): sin franjas.
    if (camino.endsWith("/availability"))
      return ruta.fulfill({
        json: { space_id: ESPACIO_ID, date: url.searchParams.get("date") ?? "2026-01-01", slots: [] },
      });
    if (camino.endsWith("/current")) {
      const hace = new Date(Date.now() - 90_000).toISOString();
      return ruta.fulfill({
        json: {
          space_id: ESPACIO_ID,
          version: 1,
          node_online: true,
          variables: [
            { code: "uv_index", value: 8, category: "high", ts: hace, age_s: 90 },
            op.sinTemperatura
              ? { code: "temp_c", value: null, ts: hace, stale: true, age_s: 10_800 }
              : { code: "temp_c", value: 27.4, ts: hace, age_s: 90 },
            { code: "rh", value: 58, ts: hace, age_s: 90 },
          ],
          occupancy: op.sinConteo
            ? { count: null, level: null, ts: null }
            : {
                count: 30,
                count_low: 26,
                count_high: 34,
                level: "medium",
                ts: hace,
                ...(op.calidad === null ? {} : { quality: op.calidad ?? "low_confidence" }),
              },
        },
      });
    }
    const desde = Date.parse(url.searchParams.get("from") ?? "");
    const hasta = Date.parse(url.searchParams.get("to") ?? "");
    if (camino.endsWith("/occupancy/series")) {
      const { gran, lista } = puntos(desde, hasta, (i) => 20 + (i % 40));
      return ruta.fulfill({
        json: {
          granularity: gran,
          next_cursor: null,
          points: lista.map((p) => ({
            ts: p.ts,
            mean: p.v,
            max: p.v === null ? null : p.v + 6,
            n_valid: p.n,
            n_expected: 12,
          })),
        },
      });
    }
    if (camino.endsWith("/series")) {
      const { gran, lista } = puntos(desde, hasta, (i) => 20 + (i % 10));
      return ruta.fulfill({
        json: {
          variable: url.searchParams.get("variable"),
          granularity: gran,
          next_cursor: null,
          completeness: 0.94,
          points: lista.map((p) => ({ ts: p.ts, mean: p.v, min: p.v, max: p.v, n: p.n })),
        },
      });
    }
    return ruta.fulfill({ status: 404, json: { title: "x" } });
  });
}
