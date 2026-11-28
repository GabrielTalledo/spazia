// Formatos de la vista «API y webhooks»: fechas y horas en hora de Lima y cifras con separador local (FE-96).
import { t } from "../../i18n";

const FECHA = new Intl.DateTimeFormat("es-PE", { dateStyle: "short", timeStyle: "short", timeZone: "America/Lima" });
const HORA = new Intl.DateTimeFormat("es-PE", { hour: "2-digit", minute: "2-digit", timeZone: "America/Lima" });
const ENTERO = new Intl.NumberFormat("es-PE");

export const formatWhen = (iso: string | null | undefined) => (iso ? FECHA.format(new Date(iso)) : t("apiadm.never"));
export const formatHour = (d: Date) => HORA.format(d);
export const formatInt = (n: number) => ENTERO.format(n);
export const countSpaces = (n: number) =>
  n === 1 ? t("apiadm.spaces.one") : t("apiadm.spaces.other", { n: formatInt(n) });
