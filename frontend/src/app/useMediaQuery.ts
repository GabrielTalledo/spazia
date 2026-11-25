// Gancho de consulta de medios para decidir el comportamiento de la barra lateral.
import { useCallback, useSyncExternalStore } from "react";

export function useMediaQuery(consulta: string): boolean {
  const suscribir = useCallback(
    (aviso: () => void) => {
      const lista = window.matchMedia(consulta);
      lista.addEventListener("change", aviso);
      return () => lista.removeEventListener("change", aviso);
    },
    [consulta],
  );
  return useSyncExternalStore(suscribir, () => window.matchMedia(consulta).matches);
}
