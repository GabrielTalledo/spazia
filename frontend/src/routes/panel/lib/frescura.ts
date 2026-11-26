// Frescura de una condición (FE-39, INV-03): vence si el servidor la marca `stale`, no trae valor o su edad ya no es vigente.
// Importado del panel del prototipo y adaptado a las variables del catálogo (no cuatro fijas) y a los tipos generados.
import type { VariableState } from "../../../api/endpoints";

export interface VarFreshness {
  /** Nulo si el dato venció o no existe: nunca se muestra un valor vencido como actual (INV-03). */
  value: number | null;
  /** Edad del último dato en segundos al instante `nowMs`; nulo si nunca hubo lectura. */
  ageS: number | null;
  stale: boolean;
}

/** `fetchedAt` es el instante en que se recibió el estado: la edad del servidor sigue corriendo desde ahí. */
export function freshness(estado: VariableState | undefined, nowMs: number, fetchedAt: number): VarFreshness {
  if (!estado) return { value: null, ageS: null, stale: true };
  const base = estado.age_s ?? Math.max(0, (fetchedAt - Date.parse(estado.ts)) / 1000);
  const ageS = Number.isFinite(base) ? Math.max(0, base + (nowMs - fetchedAt) / 1000) : null;
  const stale = Boolean(estado.stale) || estado.value === null || ageS === null;
  return { value: stale ? null : estado.value, ageS, stale };
}
