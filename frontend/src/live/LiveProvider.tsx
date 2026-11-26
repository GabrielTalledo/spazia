// Proveedor del flujo en vivo: abre un único flujo por sesión y expone su modo (en vivo, sondeo, sin conexión) a la interfaz.
import { useQueryClient } from "@tanstack/react-query";
import { createContext, useContext, useEffect, useState, useSyncExternalStore, type ReactNode } from "react";
import { LiveClient, type LiveMode } from "./stream";

const LiveContext = createContext<LiveClient | null>(null);

export function LiveProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [cliente] = useState(() => new LiveClient({ queryClient }));
  useEffect(() => {
    cliente.start();
    return () => cliente.stop();
  }, [cliente]);
  return <LiveContext.Provider value={cliente}>{children}</LiveContext.Provider>;
}

export function useLiveMode(): LiveMode {
  const cliente = useContext(LiveContext);
  if (!cliente) throw new Error("useLiveMode se usa dentro de LiveProvider");
  return useSyncExternalStore(cliente.subscribe, cliente.getMode);
}

/** D-08: con el flujo caído las series se revalidan al enfocar la ventana; con el flujo activo no. */
export const refetchSeriesOnFocus = (modo: LiveMode) => modo === "polling";
