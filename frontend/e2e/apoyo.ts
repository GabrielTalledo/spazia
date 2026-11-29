// Apoyo común de las pruebas de extremo a extremo: la sesión se intercepta en el borde de la red.
import type { Page } from "@playwright/test";

export type Rol = "user" | "operator" | "admin";

/** Responde /api/v1/me con una sesión del rol pedido, sin núcleo detrás. */
export async function conSesion(page: Page, rol: Rol) {
  await page.addInitScript(() => window.localStorage.setItem("spazia.session", "1"));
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
  // Campana de la cabecera (F3): bandeja vacía salvo que la prueba registre la suya después.
  await page.route("**/api/v1/me/notifications**", (ruta) => ruta.fulfill({ json: { items: [], next_cursor: null } }));
  // Canal de avisos del perfil (FE-30): plataforma y sin decisiones sobre el correo.
  await page.route("**/api/v1/me/notification-settings", (ruta) =>
    ruta.fulfill({ json: { preferred_channel: "platform", consents: [] } }),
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
  /** Alertas del espacio (operador y administrador); por omisión, ninguna. */
  alertas?: AlertaSimulada[];
  /** Consejos vigentes; por omisión, dos. */
  consejos?: object[];
  /** Índice de condición del estado actual; `null` cuando el espacio no mide UV ni temperatura. */
  indice?: object | null;
  /** Respuesta propia a una acción sobre una alerta; sin ella, la acción se aplica y se devuelve la alerta. */
  alAccion?: (
    accion: string,
    alerta: AlertaSimulada,
    cabeceras: Record<string, string>,
  ) => { status: number; json: object } | null;
}

export interface AlertaSimulada {
  alert_id: string;
  space_id: string;
  alert_rule_id: string;
  state: "open" | "acknowledged" | "closing" | "closed";
  severity: "low" | "medium" | "high";
  opened_at: string;
  trigger_value?: number | null;
  variable?: string | null;
  acknowledged_at?: string | null;
  closed_at?: string | null;
  silenced_until?: string | null;
  escalated_at?: string | null;
}

const regla = (n: number, p: object) => ({
  alert_rule_id: `00000000-0000-4000-8000-0000000000f${n}`,
  space_id: ESPACIO_ID,
  threshold_low: null,
  escalation_minutes: null,
  enabled: true,
  ...p,
});

export const REGLAS = [
  regla(1, {
    source: "variable",
    variable: "temp_c",
    operator: "above",
    threshold_high: 30,
    hold_seconds: 300,
    severity: "high",
  }),
  regla(2, {
    source: "variable",
    variable: "uv_index",
    operator: "above",
    threshold_high: 7,
    hold_seconds: 600,
    severity: "medium",
  }),
  regla(3, {
    source: "node_silence",
    variable: null,
    operator: null,
    threshold_high: null,
    hold_seconds: 0,
    severity: "low",
  }),
];

/** Tres alertas activas de severidades distintas y una cerrada, abiertas hace minutos. */
export function alertasDeEjemplo(): AlertaSimulada[] {
  const hace = (min: number) => new Date(Date.now() - min * 60_000).toISOString();
  const base = (n: number, r: number) => ({
    alert_id: `00000000-0000-4000-8000-0000000000e${n}`,
    space_id: ESPACIO_ID,
    alert_rule_id: REGLAS[r].alert_rule_id,
  });
  return [
    { ...base(1, 0), state: "open", severity: "high", opened_at: hace(12), trigger_value: 33.2, variable: "temp_c" },
    { ...base(2, 1), state: "open", severity: "medium", opened_at: hace(25), trigger_value: 9, variable: "uv_index" },
    {
      ...base(3, 2),
      state: "acknowledged",
      severity: "low",
      opened_at: hace(40),
      acknowledged_at: hace(30),
      variable: null,
    },
    {
      ...base(4, 1),
      state: "closed",
      severity: "medium",
      opened_at: hace(300),
      closed_at: hace(240),
      trigger_value: 8,
      variable: "uv_index",
    },
  ];
}

const CONSEJOS = [
  {
    code: "sunscreen",
    level: "warning",
    message: "Usa protector solar FPS 50 y renuévalo cada dos horas.",
    variables: ["uv_index"],
    valid_until: null,
  },
  {
    code: "hydration",
    level: "caution",
    message: "Bebe agua con frecuencia aunque no tengas sed.",
    variables: ["temp_c"],
    valid_until: null,
  },
];

const INDICE = {
  level: "very_high",
  determined_by: "uv",
  uv_level: "very_high",
  heat_level: "moderate",
  occupancy_step: false,
};

const ACCION = /\/alerts\/([^/]+)\/(ack|silence|close)$/;
const UNA = /\/alerts\/([^/]+)$/;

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
  const alertas = op.alertas ?? [];
  await page.route("**/api/v1/spaces**", async (ruta) => {
    const url = new URL(ruta.request().url());
    const camino = url.pathname.replace("/api/v1/spaces", "");
    cuenta(camino || "/");
    if (camino.endsWith("/alert-rules")) return ruta.fulfill({ json: REGLAS });
    if (camino.endsWith("/recommendations")) return ruta.fulfill({ json: op.consejos ?? CONSEJOS });
    const accion = ACCION.exec(camino);
    if (accion && ruta.request().method() === "POST") {
      const alerta = alertas.find((a) => a.alert_id === accion[1]);
      if (!alerta) return ruta.fulfill({ status: 404, json: { title: "x" } });
      const propia = op.alAccion?.(accion[2], alerta, ruta.request().headers());
      if (propia) return ruta.fulfill(propia);
      const ahora = new Date().toISOString();
      if (accion[2] === "ack") Object.assign(alerta, { state: "acknowledged", acknowledged_at: ahora });
      if (accion[2] === "close") Object.assign(alerta, { state: "closed", closed_at: ahora });
      if (accion[2] === "silence") {
        const { minutes } = ruta.request().postDataJSON() as { minutes: number };
        alerta.silenced_until = new Date(Date.now() + minutes * 60_000).toISOString();
      }
      return ruta.fulfill({ json: alerta });
    }
    // Tareas enlazadas a una alerta (detalle de la alerta, LOTE-F5-06): sin ninguna.
    if (camino.endsWith("/work-items")) return ruta.fulfill({ json: [] });
    const una = UNA.exec(camino);
    if (una) {
      const alerta = alertas.find((a) => a.alert_id === una[1]);
      return alerta ? ruta.fulfill({ json: alerta }) : ruta.fulfill({ status: 404, json: { title: "x" } });
    }
    if (camino.endsWith("/alerts")) {
      const estado = url.searchParams.get("state");
      const items = alertas.filter((a) =>
        !estado ? true : estado === "active" ? a.state !== "closed" : a.state === estado,
      );
      return ruta.fulfill({ json: { items, next_cursor: null } });
    }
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
          condition_index: op.indice === undefined ? INDICE : op.indice,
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

/** Mide el desplazamiento acumulado del diseño (CLS, RNF-17 ≤ 0,1) desde antes de la primera pintura. */
export async function medirCls(page: Page) {
  await page.addInitScript(() => {
    const w = window as unknown as { __cls: number };
    w.__cls = 0;
    new PerformanceObserver((lista) => {
      for (const e of lista.getEntries() as unknown as { value: number; hadRecentInput: boolean }[])
        if (!e.hadRecentInput) w.__cls += e.value;
    }).observe({ type: "layout-shift", buffered: true });
  });
  return async () => {
    await page.waitForLoadState("networkidle");
    await page.waitForTimeout(600);
    return page.evaluate(() => (window as unknown as { __cls: number }).__cls);
  };
}

/** Responde tras una espera, como la red real: el contenido llega tarde y escalonado. */
export const tarde = (ms: number, cuerpo: object) => async (ruta: import("@playwright/test").Route) => {
  await new Promise((r) => setTimeout(r, ms));
  await ruta.fulfill({ json: cuerpo });
};
