// Formatos del panel: edad relativa, cifras con coma decimal y nombres de variable desde el catálogo de textos (FE-96).
import { t, type MessageKey } from "../../../i18n";
import { formatClock as clock, formatDateTime as dateTime } from "../../../lib/datetime";

export function formatAge(segundos: number): string {
  const s = Math.max(0, Math.round(segundos));
  // Por debajo de 10 s, «hace un momento» y no «hace 0 s» (CAMBIO-018).
  if (s < 10) return t("age.now");
  if (s < 60) return t("age.seconds", { n: s });
  const min = Math.round(s / 60);
  if (min < 60) return t("age.minutes", { n: min });
  const h = Math.round(min / 60);
  if (h < 48) return t("age.hours", { n: h });
  return t("age.days", { n: Math.round(h / 24) });
}

const numero = (digitos: number) => new Intl.NumberFormat("es-PE", { maximumFractionDigits: digitos });
export const formatNumber = (valor: number, digitos = 1) => numero(digitos).format(valor);

/** Cifra con un número fijo de decimales (resúmenes que deben cuadrar con el eje). */
export const formatFixed = (valor: number, digitos = 1) =>
  new Intl.NumberFormat("es-PE", { minimumFractionDigits: digitos, maximumFractionDigits: digitos }).format(valor);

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

export const formatClock = (segundos: number) => clock(segundos * 1000);
export const formatDateTime = (segundos: number) => dateTime(segundos * 1000);
