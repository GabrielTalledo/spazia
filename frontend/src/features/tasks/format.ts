// Fechas de tareas, reportes, incidencias y comunicaciones: hora de Lima, que es la que rige la programación (SD-09),
// con los formatos de hora y de fecha que la persona eligió (FE-95).
import { formatDate, formatDateTime, LIMA } from "../../lib/datetime";

/** Fecha y hora; el año solo aparece cuando no es el que corre. */
export const formatLima = (iso: string, hour12?: boolean, now = Date.now()) =>
  formatDateTime(iso, { tz: LIMA, hour12, now });

/** Día `AAAA-MM-DD` sin corrimiento de zona. */
export const formatDay = (day: string) => formatDate(day);
