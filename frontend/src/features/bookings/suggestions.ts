// Sugerencias de reprogramación (FE-13): solo lectura; pedirlas nunca cambia la reserva.
import { useQuery } from "@tanstack/react-query";
import { getJson } from "../../api/http";
import type { components } from "../../api/schema";
import { base, type SeverityLevel } from "./api";

export type Suggestions = components["schemas"]["RescheduleSuggestions"];

const LEVELS: SeverityLevel[] = ["low", "moderate", "high", "very_high", "extreme"];

/** La severidad pronosticada llega como 0 a 4; se muestra con las mismas palabras que la condición esperada. */
export const severityLevel = (n: number): SeverityLevel => LEVELS[Math.max(0, Math.min(4, Math.round(n)))];

export function useSuggestions(spaceId: string, reservationId: string) {
  return useQuery({
    queryKey: ["bookings", spaceId, "suggestions", reservationId],
    queryFn: ({ signal }) =>
      getJson<Suggestions>(
        `${base(spaceId)}/reservations/${encodeURIComponent(reservationId)}/reschedule-suggestions`,
        { signal },
      ),
    staleTime: 0,
    retry: false,
  });
}
