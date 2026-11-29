// Salud agregada de la flota (FE-60): una sola consulta compartida por «Flota», «Dispositivos» y «Nodos y flota».
import { useQuery } from "@tanstack/react-query";
import { getFleetHealth } from "./fleetApi";
import { POLL_MS } from "./hooks";

export function useFleetHealth() {
  return useQuery({
    queryKey: ["devices", "fleet-health"],
    queryFn: ({ signal }) => getFleetHealth({ signal }),
    refetchInterval: POLL_MS,
  });
}
