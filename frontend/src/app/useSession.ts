// Sesión de la persona: lee `getMe` (SPEC-005 §2.3) y reconcilia las preferencias del perfil (DLT-021).
// Una cuenta pendiente o una sesión sin segundo factor validado (D-09) no entra a la cáscara: el ingreso resuelve el paso.
import { createContext, useCallback, useContext, useEffect, useState } from "react";
import type { Me } from "../api/types";

export type SessionState =
  { status: "loading" } | { status: "anonymous" } | { status: "error" } | { status: "ready"; me: Me };

/** Paso del ingreso según el servidor: sin sesión, cuenta en espera, falta el código o sesión plena. */
export type SessionProbe =
  { step: "none" } | { step: "pending" } | { step: "totp"; me: Me } | { step: "active"; me: Me } | { step: "error" };

const HINT = "spazia.session";

/** Marca que este navegador inició o tiene sesión: la cookie es HttpOnly y no se puede leer desde la página. */
export function markSessionHint(activa: boolean) {
  try {
    if (activa) window.localStorage.setItem(HINT, "1");
    else window.localStorage.removeItem(HINT);
  } catch {
    // Sin almacenamiento disponible, la sonda se hace siempre.
  }
}

function hasSessionHint(): boolean {
  try {
    return window.localStorage.getItem(HINT) !== null;
  } catch {
    return true;
  }
}

export async function probeSession(): Promise<SessionProbe> {
  // Sin marca no hay sesión que consultar: evita un 401 esperado (ruido en consola) y un viaje de red en el ingreso.
  if (!hasSessionHint()) return { step: "none" };
  try {
    const respuesta = await fetch("/api/v1/me", {
      headers: { Accept: "application/json" },
      credentials: "same-origin",
    });
    if (respuesta.status === 401) {
      markSessionHint(false);
      return { step: "none" };
    }
    if (!respuesta.ok) return { step: "error" };
    const me = (await respuesta.json()) as Me;
    if (me.account_status === "pending") return { step: "pending" };
    // Se descarga aparte: la reconciliación no suma al paquete inicial (presupuesto, SPEC-004 §2.12).
    const { pullPreferences } = await import("../features/identity/preferencesSync");
    const preferencias = await pullPreferences();
    if (preferencias === "forbidden") return { step: "totp", me };
    return { step: "active", me };
  } catch {
    return { step: "error" };
  }
}

export async function fetchMe(): Promise<SessionState> {
  const paso = await probeSession();
  if (paso.step === "active") return { status: "ready", me: paso.me };
  if (paso.step === "error") return { status: "error" };
  return { status: "anonymous" };
}

export function useSessionLoader() {
  const [estado, setEstado] = useState<SessionState>({ status: "loading" });
  const [intento, setIntento] = useState(0);
  useEffect(() => {
    let vigente = true;
    void fetchMe().then((nuevo) => vigente && setEstado(nuevo));
    return () => {
      vigente = false;
    };
  }, [intento]);
  const reintentar = useCallback(() => {
    setEstado({ status: "loading" });
    setIntento((n) => n + 1);
  }, []);
  return { estado, reintentar };
}

export const MeContext = createContext<Me | null>(null);

export function useMe(): Me {
  const me = useContext(MeContext);
  if (!me) throw new Error("useMe se usa dentro de la cáscara con sesión");
  return me;
}
