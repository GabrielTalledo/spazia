// Formatos de la vista «API y webhooks»: fechas y horas en hora de Lima y cifras con separador local (FE-96).
import { t } from "../../i18n";
import { formatClock, formatDateTime, LIMA } from "../../lib/datetime";

const ENTERO = new Intl.NumberFormat("es-PE");

export const formatWhen = (iso: string | null | undefined) =>
  iso ? formatDateTime(iso, { tz: LIMA }) : t("apiadm.never");
export const formatHour = (d: Date) => formatClock(d, { tz: LIMA });
export const formatInt = (n: number) => ENTERO.format(n);
export const countSpaces = (n: number) =>
  n === 1 ? t("apiadm.spaces.one") : t("apiadm.spaces.other", { n: formatInt(n) });
