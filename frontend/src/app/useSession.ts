// Sesión de la persona: lee `getMe` (SPEC-005 §2.3) y reconcilia las preferencias del perfil (DLT-021).
// Una cuenta pendiente o una sesión sin segundo factor validado (D-09) no entra a la cáscara: el ingreso resuelve el paso.
import { createContext, useCallback, useContext, useEffect, useState } from "react";
import type { Me } from "../api/types";

export type SessionState =
  { status: "loading" } | { status: "anonymous"; ended?: boolean } | { status: "error" } | { status: "ready"; me: Me };

/** Paso del ingreso según el servidor: sin sesión, cuenta en espera, falta el código o sesión plena. */
export type SessionProbe =
  | { step: "none"; ended?: boolean }
  | { step: "pending" }
  | { step: "totp"; me: Me }
  | { step: "active"; me: Me }
  | { step: "error" };

const HINT = "spazia.session";
/** Espera de cada lectura de la sesión y esperas crecientes entre reintentos: el esqueleto dura ≤ ~10 s (A2). */
const SONDEO_MS = 3000;
export const ESPERAS_REINTENTO_MS = [1000, 2000] as const;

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
      signal: AbortSignal.timeout(SONDEO_MS),
    });
    if (respuesta.status === 401) {
      // Había marca de sesión y el servidor la rechazó: la sesión terminó (se avisa en el ingreso, A3).
      markSessionHint(false);
      return { step: "none", ended: true };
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
  return { status: "anonymous", ended: paso.step === "none" && paso.ended === true };
}

export function useSessionLoader() {
  const [estado, setEstado] = useState<SessionState>({ status: "loading" });
  const [intento, setIntento] = useState(0);
  useEffect(() => {
    let vigente = true;
    let temporizador: ReturnType<typeof setTimeout> | undefined;
    // Un fallo de red o un 5xx se reintenta con espera creciente antes de mostrar el error.
    const leer = (n: number) =>
      void fetchMe().then((nuevo) => {
        if (!vigente) return;
        const espera = ESPERAS_REINTENTO_MS[n];
        if (nuevo.status === "error" && espera !== undefined) temporizador = setTimeout(() => leer(n + 1), espera);
        else setEstado(nuevo);
      });
    leer(0);
    return () => {
      vigente = false;
      clearTimeout(temporizador);
    };
  }, [intento]);
  const reintentar = useCallback(() => {
    setEstado({ status: "loading" });
    setIntento((n) => n + 1);
  }, []);
  return { estado, reintentar };
}

export const MeContext = createContext<Me | null>(null);

/** Permite a la vista de perfil reflejar el nombre rectificado en toda la cáscara sin volver a cargar la sesión (FE-94). */
export const RenameContext = createContext<(nombre: string) => void>(() => undefined);

export function useMe(): Me {
  const me = useContext(MeContext);
  if (!me) throw new Error("useMe se usa dentro de la cáscara con sesión");
  return me;
}
