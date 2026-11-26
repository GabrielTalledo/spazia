// Opciones del selector de zona horaria (IUI-F1-14): zonas de América con nombre legible.
import { zoneLabel } from "./zones";

let cache: { value: string; label: string }[] | null = null;

/** Zonas de América y el valor actual (si es otro); ordenadas por nombre legible. */
export function zoneOptions(actual: string): { value: string; label: string }[] {
  if (!cache) {
    let todas: string[] = [];
    try {
      todas =
        (Intl as unknown as { supportedValuesOf?: (k: string) => string[] }).supportedValuesOf?.("timeZone") ?? [];
    } catch {
      todas = [];
    }
    const americas = todas.filter((z) => z.startsWith("America/"));
    cache = (americas.length ? americas : ["America/Lima"])
      .map((value) => ({ value, label: zoneLabel(value) }))
      .sort((a, b) => a.label.localeCompare(b.label, "es"));
  }
  return cache.some((o) => o.value === actual) || !actual
    ? cache
    : [{ value: actual, label: zoneLabel(actual) }, ...cache];
}
