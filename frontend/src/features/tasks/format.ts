// Fechas de tareas, reportes, incidencias y comunicaciones: hora de Lima, que es la que rige la programación (SD-09),
// con mes abreviado y el formato de hora que la persona eligió (FE-95).
import { prefsStore } from "../../theme/store";

const ZONE = "America/Lima";
const DIA = new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeZone: "UTC" });
const ANIO = new Intl.DateTimeFormat("en-CA", { year: "numeric", timeZone: ZONE });

const instante = (hour12: boolean, conAnio: boolean) =>
  new Intl.DateTimeFormat("es-PE", {
    timeZone: ZONE,
    day: "numeric",
    month: "short",
    ...(conAnio ? { year: "numeric" } : {}),
    hour: hour12 ? "numeric" : "2-digit",
    minute: "2-digit",
    hourCycle: hour12 ? "h12" : "h23",
  });

/** «30 nov., 16:33» o «30 nov., 4:33 p. m.»; el año solo aparece cuando no es el que corre. */
export function formatLima(iso: string, hour12 = prefsStore.getSnapshot().hourFormat === "12h", now = Date.now()) {
  const date = new Date(iso);
  return instante(hour12, ANIO.format(date) !== ANIO.format(now)).format(date);
}

/** Día `AAAA-MM-DD` sin corrimiento de zona. */
export const formatDay = (day: string) => DIA.format(new Date(`${day}T00:00:00Z`));
