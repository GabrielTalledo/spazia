// Formatos de la vista de modelos: fechas en hora de Lima, tamaños, proporciones y errores traducidos al catálogo (FE-96).
import { t, type Key } from "../../i18n";
import { problemStatus } from "../identity/http";

const FECHA = new Intl.DateTimeFormat("es-PE", { dateStyle: "short", timeStyle: "short", timeZone: "America/Lima" });
const DIA = new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeZone: "UTC" });
const PORCENTAJE = new Intl.NumberFormat("es-PE", { style: "percent", maximumFractionDigits: 1 });
const DECIMAL = new Intl.NumberFormat("es-PE", { maximumFractionDigits: 2 });

export const formatWhen = (iso: string | null | undefined) => (iso ? FECHA.format(new Date(iso)) : t("models.unknown"));
export const formatDay = (day: string) => DIA.format(new Date(`${day}T00:00:00Z`));
export const formatRatio = (v: number) => PORCENTAJE.format(v);
export const formatNumber = (v: number) => DECIMAL.format(v);

export function formatSize(bytes: number | undefined): string {
  if (bytes === undefined) return t("models.unknown");
  return bytes >= 1_000_000
    ? t("models.size.mb", { n: formatNumber(bytes / 1_000_000) })
    : t("models.size.kb", { n: formatNumber(bytes / 1000) });
}

export const countNodes = (n: number) =>
  n === 0 ? t("models.nodes.none") : n === 1 ? t("models.nodes.one") : t("models.nodes.other", { n });

/** Mensaje por estado de la respuesta; el texto del servidor nunca se muestra. */
export function errorText(e: unknown, conflict: Key = "models.err.save", unprocessable?: Key): string {
  const estado = problemStatus(e);
  if (estado === 403) return t("models.err.denied");
  if (estado === 404) return t("models.err.gone");
  if (estado === 409) return t(conflict);
  if (estado === 422 && unprocessable) return t(unprocessable);
  if (estado === 429) return t("models.err.busy");
  return t("models.err.save");
}
