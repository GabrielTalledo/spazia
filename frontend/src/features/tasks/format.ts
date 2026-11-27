// Fechas de las tareas y los reportes: siempre en hora de Lima, que es la que rige la programación (SD-09).
const FECHA = new Intl.DateTimeFormat("es-PE", { dateStyle: "short", timeStyle: "short", timeZone: "America/Lima" });
const DIA = new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeZone: "UTC" });

export const formatLima = (iso: string) => FECHA.format(new Date(iso));
/** Día `AAAA-MM-DD` sin corrimiento de zona. */
export const formatDay = (day: string) => DIA.format(new Date(`${day}T00:00:00Z`));
