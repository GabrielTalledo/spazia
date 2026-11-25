// Gancho del estado de conexión del navegador para la cabecera.
import { useSyncExternalStore } from "react";

function suscribir(aviso: () => void) {
  window.addEventListener("online", aviso);
  window.addEventListener("offline", aviso);
  return () => {
    window.removeEventListener("online", aviso);
    window.removeEventListener("offline", aviso);
  };
}

export function useOnline(): boolean {
  return useSyncExternalStore(suscribir, () => navigator.onLine);
}
