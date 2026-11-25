// Función `t()` con clave tipada: único camino para que un texto llegue a la interfaz.
import { es, type MessageKey } from "./es";

export type { MessageKey };
export type Params = Record<string, string | number>;

/** Devuelve el texto del catálogo y sustituye `{nombre}` por su parámetro. */
export function t(key: MessageKey, params?: Params): string {
  const texto: string = es[key];
  if (!params) return texto;
  return texto.replace(/\{(\w+)\}/g, (_, nombre: string) => String(params[nombre] ?? ""));
}
