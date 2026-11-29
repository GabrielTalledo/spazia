// Reservas semanales (FE-07, RF-10): llamadas, ganchos y reglas puras. El servidor aplica a cada fecha la misma política y
// la misma restricción de exclusión que a una reserva normal (INV-04); aquí solo se anticipan los errores evidentes.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { currentClass } from "../../api/queries";
import type { components } from "../../api/schema";
import type { Key } from "../../i18n";
import { allPages, base, send } from "./api";
import { addDays, type Message } from "./model";

type Schemas = components["schemas"];
export type SeriesCreate = Schemas["ReservationSeriesCreate"];
export type Series = Schemas["ReservationSeries"];
export type SeriesResult = Schemas["ReservationSeriesResult"];
export type SeriesCancelResult = Schemas["ReservationSeriesCancelResult"];
export type Occurrence = Schemas["SeriesOccurrence"];

export const MAX_OCCURRENCES = 26;
export const MAX_SPAN_DAYS = 182;

export const SERIES_KEY = ["bookings", "series"] as const;

export function useMySeries() {
  return useQuery({
    queryKey: SERIES_KEY,
    queryFn: ({ signal }) => allPages<Series>("/api/v1/me/reservation-series", {}, { signal }),
    ...currentClass,
    staleTime: 0,
  });
}

function useRefreshBookings() {
  const qc = useQueryClient();
  return () => qc.invalidateQueries({ queryKey: ["bookings"] });
}

export function useCreateSeries(spaceId: string) {
  const refrescar = useRefreshBookings();
  return useMutation({
    mutationFn: (body: SeriesCreate) => send<SeriesResult>("POST", `${base(spaceId)}/reservation-series`, body),
    onSettled: refrescar,
  });
}

export function useCancelSeries() {
  const refrescar = useRefreshBookings();
  return useMutation({
    mutationFn: (s: Series) =>
      send<SeriesCancelResult>(
        "POST",
        `${base(s.space_id)}/reservation-series/${encodeURIComponent(s.series_id)}/cancel`,
      ),
    onSettled: refrescar,
  });
}

/** Día ISO (1 = lunes) de una fecha civil. */
export const isoWeekday = (date: string) => ((new Date(`${date}T12:00:00Z`).getUTCDay() + 6) % 7) + 1;

/** Fechas que produce la regla: semanas de lunes a domingo, contadas desde la de la primera fecha. */
export function occurrenceDates(weekdays: number[], interval: number, first: string, until: string): string[] {
  const out: string[] = [];
  if (!weekdays.length || interval < 1 || until < first) return out;
  const lunes = addDays(first, 1 - isoWeekday(first));
  for (let semana = 0; ; semana += interval) {
    const inicio = addDays(lunes, semana * 7);
    if (inicio > until) return out;
    for (const d of [...weekdays].sort((a, b) => a - b)) {
      const fecha = addDays(inicio, d - 1);
      if (fecha >= first && fecha <= until) out.push(fecha);
    }
    if (out.length > MAX_OCCURRENCES * 7) return out;
  }
}

export function validateSeries(weekdays: number[], interval: number, first: string, until: string): Message | null {
  if (!weekdays.length) return { key: "bookings.series.noDays" };
  if (!until || until < first || until > addDays(first, MAX_SPAN_DAYS)) return { key: "bookings.series.untilRange" };
  const n = occurrenceDates(weekdays, interval, first, until).length;
  if (n === 0) return { key: "bookings.series.noDates" };
  if (n > MAX_OCCURRENCES) return { key: "bookings.series.tooMany", params: { n: MAX_OCCURRENCES } };
  return null;
}

const REASON_KEY: Record<string, Key> = {
  slot_taken: "bookings.series.reason.slotTaken",
  outside_hours: "bookings.series.reason.outsideHours",
  policy_max_active: "bookings.series.reason.policyMaxActive",
  policy_max_daily: "bookings.series.reason.policyMaxDaily",
  policy_advance: "bookings.series.reason.policyAdvance",
  policy_duration: "bookings.series.reason.policyDuration",
  waitlist_offer_pending: "bookings.series.reason.waitlistOfferPending",
};

/** Motivo legible de un conflicto; un código desconocido cae en un texto general, nunca se muestra el código. */
export const conflictKey = (code: string | null): Key => REASON_KEY[code ?? ""] ?? "bookings.series.reason.other";

/** Nombre corto del día ISO en español (lun, mar…); el 1 de enero de 2024 fue lunes. */
export const weekdayName = (iso: number, style: "short" | "long" = "short") =>
  new Intl.DateTimeFormat("es-PE", { weekday: style, timeZone: "UTC" }).format(Date.UTC(2024, 0, iso, 12));

/** Primera fecha de la serie que aún no pasó y sigue en pie. */
export function nextOccurrence(s: Series, now: number): Occurrence | null {
  return (
    s.occurrences
      .filter((o) => (o.status === "created" || o.status === "pending") && Date.parse(o.ends_at) > now)
      .sort((a, b) => a.starts_at.localeCompare(b.starts_at))[0] ?? null
  );
}
