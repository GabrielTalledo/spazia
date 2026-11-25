// Sesión de la persona: lee `getMe` (RF de identidad, SPEC-005 §2.3); sin sesión la cáscara redirige al ingreso.
import { createContext, useCallback, useContext, useEffect, useState } from "react";
import type { Me } from "../api/types";

export type SessionState =
  { status: "loading" } | { status: "anonymous" } | { status: "error" } | { status: "ready"; me: Me };

export async function fetchMe(): Promise<SessionState> {
  try {
    const respuesta = await fetch("/api/v1/me", {
      headers: { Accept: "application/json" },
      credentials: "same-origin",
    });
    if (respuesta.status === 401) return { status: "anonymous" };
    if (!respuesta.ok) return { status: "error" };
    return { status: "ready", me: (await respuesta.json()) as Me };
  } catch {
    return { status: "error" };
  }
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
