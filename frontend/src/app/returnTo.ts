// Destino pendiente del ingreso (FE-107, FE-108): el contrato `startLogin` solo admite el camino en `return_to`, así que la
// dirección completa (con su consulta) se guarda en la pestaña mientras dura el viaje a Google y se repone al volver.
import { safeReturn } from "./routes";

const KEY = "spazia.returnTo";

export function rememberReturn(destino: string) {
  try {
    if (destino === "/") window.sessionStorage.removeItem(KEY);
    else window.sessionStorage.setItem(KEY, destino);
  } catch {
    // Sin almacenamiento, se vuelve al camino sin la consulta.
  }
}

/** Lo guardado, solo si sigue siendo una dirección interna válida. */
export function storedReturn(): string | null {
  try {
    const guardado = window.sessionStorage.getItem(KEY);
    return guardado ? safeReturn(guardado) : null;
  } catch {
    return null;
  }
}

export function forgetReturn() {
  try {
    window.sessionStorage.removeItem(KEY);
  } catch {
    // Nada que olvidar.
  }
}

/** Dirección a reponer cuando el servidor devuelve a la persona al camino pedido, pero sin su consulta. */
export function missingQuery(pathname: string, search: string): string | null {
  const guardado = search ? null : storedReturn();
  return guardado?.startsWith(`${pathname}?`) ? guardado : null;
}
