// Función `t()` con clave tipada: único camino para que un texto llegue a la interfaz.
import type { devicesMessages } from "./devices";
import { es, type MessageKey } from "./es";

export type { MessageKey };
/** Clave de cualquier catálogo: el común y los de las rutas cargadas bajo demanda (presupuesto del paquete inicial). */
export type Key = MessageKey | keyof typeof devicesMessages;
export type Params = Record<string, string | number>;

const extra: Record<string, string> = {};

/** Registra el catálogo de una ruta cargada bajo demanda; se llama al evaluar el módulo de la ruta. */
export function registerMessages(mensajes: Record<string, string>): void {
  Object.assign(extra, mensajes);
}

/** Devuelve el texto del catálogo y sustituye `{nombre}` por su parámetro. */
export function t(key: Key, params?: Params): string {
  const texto: string = (es as Record<string, string>)[key] ?? extra[key];
  if (!params) return texto;
  return texto.replace(/\{(\w+)\}/g, (_, nombre: string) => String(params[nombre] ?? ""));
}
