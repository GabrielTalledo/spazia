// Formatos del panel: edad relativa, cifras con coma decimal y nombres de variable desde el catálogo de textos (FE-96).
import { t, type MessageKey } from "../../../i18n";

export function formatAge(segundos: number): string {
  const s = Math.max(0, Math.round(segundos));
  if (s < 5) return t("age.now");
  if (s < 60) return t("age.seconds", { n: s });
  const min = Math.round(s / 60);
  if (min < 60) return t("age.minutes", { n: min });
  const h = Math.round(min / 60);
  if (h < 48) return t("age.hours", { n: h });
  return t("age.days", { n: Math.round(h / 24) });
}

const numero = (digitos: number) => new Intl.NumberFormat("es-PE", { maximumFractionDigits: digitos });
export const formatNumber = (valor: number, digitos = 1) => numero(digitos).format(valor);

const NOMBRES: Record<string, MessageKey> = {
  uv_index: "variable.uvIndex",
  temp_c: "variable.tempC",
  temperature: "variable.tempC",
  rh: "variable.rh",
  relative_humidity: "variable.rh",
  heat_index: "variable.heatIndex",
  wind_speed: "variable.windMs",
  pressure: "variable.pressureHpa",
  noise: "variable.noiseDb",
  wind_ms: "variable.windMs",
  pressure_hpa: "variable.pressureHpa",
  noise_db: "variable.noiseDb",
};

/** Nombre legible de una variable del catálogo; el código interno nunca llega a la pantalla. */
export const variableName = (codigo: string) => t(NOMBRES[codigo] ?? "variable.other");

/** UV y calor son categorías oficiales orientativas (SPEC-004 §2.10). */
export const isOrientative = (codigo: string) => codigo === "uv_index" || codigo === "heat_index";

const HORA = new Intl.DateTimeFormat("es-PE", { hour: "2-digit", minute: "2-digit", hour12: false });
const FECHA_HORA = new Intl.DateTimeFormat("es-PE", {
  day: "2-digit",
  month: "short",
  hour: "2-digit",
  minute: "2-digit",
  hour12: false,
});
export const formatClock = (segundos: number) => HORA.format(new Date(segundos * 1000));
export const formatDateTime = (segundos: number) => FECHA_HORA.format(new Date(segundos * 1000));
