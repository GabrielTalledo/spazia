// Etiquetas de zona horaria en hora de Lima y nombres legibles de zonas de América (IUI-F1-14).
import { registerMessages, t } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";

registerMessages(devicesMessages);
// Zonas horarias legibles (IUI-F1-14): «Hora de Lima (UTC−5)» en lugar del identificador de la base de zonas.
const MENOS = "−";

/** Desfase de la zona respecto de UTC, p. ej. «UTC−5» o «UTC+5:30»; null si el navegador no conoce la zona. */
export function utcOffset(tz: string, fecha: Date = new Date()): string | null {
  try {
    const partes = new Intl.DateTimeFormat("en-US", { timeZone: tz, timeZoneName: "shortOffset" }).formatToParts(fecha);
    const v = partes.find((p) => p.type === "timeZoneName")?.value ?? "";
    const m = /^GMT(?:([+-])(\d{1,2})(?::(\d{2}))?)?$/.exec(v);
    if (!m) return null;
    if (!m[1]) return "UTC";
    return `UTC${m[1] === "-" ? MENOS : "+"}${Number(m[2])}${m[3] ? `:${m[3]}` : ""}`;
  } catch {
    return null;
  }
}

const ciudad = (tz: string) => (tz.split("/").pop() ?? tz).replaceAll("_", " ");

/** «Lima (UTC−5)», sin prefijo; «Hora de Lima (UTC−5)» con `largo`. */
export function zoneLabel(tz: string, largo = false): string {
  const off = utcOffset(tz);
  const city = ciudad(tz);
  if (largo) return off ? t("about.timezoneValue", { city, off }) : t("about.timezoneBare", { city });
  return off ? `${city} (${off})` : city;
}
