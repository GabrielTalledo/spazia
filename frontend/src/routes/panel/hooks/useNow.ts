// Reloj del panel: avanza cada 30 s para que las edades («hace 2 min») sigan corriendo sin pedir datos nuevos.
import { useEffect, useState } from "react";
import { alignDown } from "../../../api/window";

export function useNow(cadaMs = 30_000): number {
  const [ahora, setAhora] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setAhora(Date.now()), cadaMs);
    return () => clearInterval(id);
  }, [cadaMs]);
  return ahora;
}

/** Instante alineado a la rejilla de 5 min (X-19): estable entre ticks, así la clave de caché no cambia. */
export const useGridNow = () => alignDown(useNow());
