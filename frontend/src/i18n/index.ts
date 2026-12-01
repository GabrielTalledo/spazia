// Función `t()` con clave tipada: único camino para que un texto llegue a la interfaz.
import type { identityMessages } from "../features/identity/messages";
import type { aiAdminMessages } from "../features/ai-admin/messages";
import type { adminMessages } from "../features/admin/messages";
import type { spacesMessages } from "../features/spaces/messages";
import type { mapMessages } from "../features/map/messages";
import type { alertsMessages } from "../features/alerts/messages";
import type { recommendationsMessages } from "../features/recommendations/messages";
import type { bookingsMessages } from "../features/bookings/messages";
import type { statsMessages } from "../features/stats/messages";
import type { reportsMessages } from "../features/reports/messages";
import type { tasksMessages } from "../features/tasks/messages";
import type { notificationsMessages } from "../features/notifications/messages";
import type { recommendationTextsMessages } from "../features/recommendations/texts/messages";
import type { auditMessages } from "../features/audit/messages";
import type { opsMessages } from "../features/ops/messages";
import type { costsMessages } from "../features/ops/costsMessages";
import type { fleetMessages } from "../features/devices/fleetMessages";
import type { privacyMessages } from "../features/identity/privacy/messages";
import type { commsMessages } from "./es/comms";
import type { homeMessages } from "./es/home";
import type { unsubscribeMessages } from "./es/unsubscribe";
import type { devicesMessages } from "./devices";
import type { modelsMessages } from "./es/models";
import type { integrationMessages } from "./es/integration";
import type { eventsMessages } from "./es/events";
import type { fleetMessages as fleetF5Messages } from "./es/fleet";
import type { analysisMessages } from "./es/analysis";
import type { insightsMessages } from "./es/insights";
import type { boardMessages } from "./es/board";
import type { assetsMessages } from "./es/assets";
import type { alarmPerformanceMessages } from "../features/alarm-performance/messages";
import type { searchMessages } from "../features/search/messages";
import { es, type MessageKey } from "./es";

export type { MessageKey };
/** Clave de cualquier catálogo: el común y los de las rutas cargadas bajo demanda (presupuesto del paquete inicial). */
export type Key =
  | MessageKey
  | keyof typeof devicesMessages
  | keyof typeof identityMessages
  | keyof typeof privacyMessages
  | keyof typeof adminMessages
  | keyof typeof spacesMessages
  | keyof typeof mapMessages
  | keyof typeof alertsMessages
  | keyof typeof recommendationsMessages
  | keyof typeof bookingsMessages
  | keyof typeof statsMessages
  | keyof typeof insightsMessages
  | keyof typeof reportsMessages
  | keyof typeof tasksMessages
  | keyof typeof notificationsMessages
  | keyof typeof recommendationTextsMessages
  | keyof typeof auditMessages
  | keyof typeof opsMessages
  | keyof typeof costsMessages
  | keyof typeof fleetMessages
  | keyof typeof modelsMessages
  | keyof typeof aiAdminMessages
  | keyof typeof integrationMessages
  | keyof typeof commsMessages
  | keyof typeof homeMessages
  | keyof typeof unsubscribeMessages
  | keyof typeof eventsMessages
  | keyof typeof fleetF5Messages
  | keyof typeof analysisMessages
  | keyof typeof boardMessages
  | keyof typeof assetsMessages
  | keyof typeof alarmPerformanceMessages
  | keyof typeof searchMessages;
export type Params = Record<string, string | number>;

const extra: Record<string, string> = {};

/** Registra el catálogo de una ruta cargada bajo demanda; se llama al evaluar el módulo de la ruta. */
export function registerMessages(mensajes: Record<string, string>): void {
  Object.assign(extra, mensajes);
}

/**
 * Devuelve el texto del catálogo y sustituye `{nombre}` por su parámetro. `{nombre|singular|plural}` escribe además
 * la palabra que concuerda con la cantidad («1 día», «3 días»), sin que la vista tenga que elegir la clave.
 */
export function t(key: Key, params?: Params): string {
  const texto: string = (es as Record<string, string>)[key] ?? extra[key];
  if (!params) return texto;
  return texto.replace(/\{(\w+)(?:\|([^|{}]*)\|([^|{}]*))?\}/g, (_, nombre: string, uno?: string, varios?: string) => {
    const valor = String(params[nombre] ?? "");
    return typeof uno === "string" ? `${valor} ${valor === "1" ? uno : varios}` : valor;
  });
}
