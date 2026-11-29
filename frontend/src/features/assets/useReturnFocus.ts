// Foco de vuelta al control que abrió una hoja sin disparador propio; si ya no existe, va al título de la vista.
import { useRef, useState } from "react";

export function useReturnFocus() {
  const [opener] = useState(() => document.activeElement as HTMLElement | null);
  return (event: Event) => {
    event.preventDefault();
    setTimeout(() => (opener?.isConnected ? opener : document.querySelector<HTMLElement>("h1"))?.focus());
  };
}

/** Para diálogos controlados sin disparador: guarda el control que lo abre y le devuelve el foco al cerrar. */
export function useOpener() {
  const box = useRef<HTMLElement | null>(null);
  return {
    remember: () => {
      box.current = document.activeElement as HTMLElement | null;
    },
    restore: (event: Event) => {
      event.preventDefault();
      const el = box.current;
      setTimeout(() => (el?.isConnected ? el : document.querySelector<HTMLElement>("h1"))?.focus());
    },
  };
}
