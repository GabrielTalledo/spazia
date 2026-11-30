// Reglas de presentación y validación de los activos (FE-26, SPEC-030 R1-R4): rótulos, tonos, filtro y errores.
import { ApiError, ProblemError } from "../../api/http";
import type { Key } from "../../i18n";
import type { Tone } from "../bookings/model";
import type { Asset, AssetKind, AssetStatus } from "./api";

export const KIND_KEY: Record<AssetKind, Key> = {
  furniture: "assets.kind.furniture",
  lighting: "assets.kind.lighting",
  sports_equipment: "assets.kind.sports",
  water: "assets.kind.water",
  vegetation: "assets.kind.vegetation",
  signage: "assets.kind.signage",
  node: "assets.kind.node",
  other: "assets.kind.other",
};
export const KINDS = Object.keys(KIND_KEY) as AssetKind[];

export const STATUS: Record<AssetStatus, { key: Key; tone: Tone }> = {
  active: { key: "assets.status.active", tone: "ok" },
  out_of_service: { key: "assets.status.outOfService", tone: "warn" },
  retired: { key: "assets.status.retired", tone: "nodata" },
};
export const STATUSES = Object.keys(STATUS) as AssetStatus[];

export interface AssetFilters {
  status?: AssetStatus;
  kind?: AssetKind;
  text: string;
}

const plain = (s: string) =>
  s
    .normalize("NFD")
    .replace(/\p{Diacritic}/gu, "")
    .toLowerCase();

/** Filtro en el navegador, sin distinguir tildes ni mayúsculas, sobre el nombre y la serie; ordena por nombre. */
export function filterAssets(list: readonly Asset[], f: AssetFilters): Asset[] {
  const text = plain(f.text.trim());
  return list
    .filter(
      (a) =>
        (!f.status || a.status === f.status) &&
        (!f.kind || a.kind === f.kind) &&
        (!text || plain(`${a.name} ${a.serial ?? ""}`).includes(text)),
    )
    .sort((a, b) => a.name.localeCompare(b.name, "es"));
}

export function countByStatus(list: readonly Asset[]): Record<AssetStatus, number> {
  const count = { active: 0, out_of_service: 0, retired: 0 };
  for (const a of list) count[a.status] += 1;
  return count;
}

/** Los modificados más recientemente primero; sin fecha de cambio no cuentan. */
export const recentlyChanged = (list: readonly Asset[], limit: number) =>
  list
    .filter((a) => a.updated_at)
    .sort((a, b) => (b.updated_at as string).localeCompare(a.updated_at as string))
    .slice(0, limit);

/** Activos en uso por ubicación anotada, de la más poblada a la menos; lo que no la tiene se cuenta en los datos. */
export function byLocation(list: readonly Asset[], limit: number) {
  const counts = new Map<string, number>();
  for (const a of list) {
    const place = a.status === "retired" ? "" : (a.location_note?.trim() ?? "");
    if (place) counts.set(place, (counts.get(place) ?? 0) + 1);
  }
  return [...counts]
    .map(([place, count]) => ({ place, count }))
    .sort((a, b) => b.count - a.count || a.place.localeCompare(b.place, "es"))
    .slice(0, limit);
}

/** Cuántos activos en uso (no retirados) no tienen cada dato opcional. */
export function missingData(list: readonly Asset[]) {
  const used = list.filter((a) => a.status !== "retired");
  return {
    total: used.length,
    location: used.filter((a) => !a.location_note).length,
    installed: used.filter((a) => !a.installed_on).length,
    serial: used.filter((a) => !a.serial).length,
  };
}

export interface AssetDraft {
  name: string;
  kind: AssetKind;
  serial: string;
  installed: string;
  location: string;
}

export const draftOf = (a?: Asset): AssetDraft => ({
  name: a?.name ?? "",
  kind: a?.kind ?? "furniture",
  serial: a?.serial ?? "",
  installed: a?.installed_on ?? "",
  location: a?.location_note ?? "",
});

export const nameInvalid = (d: AssetDraft) => !d.name.trim() || d.name.trim().length > 120;

/** Cuerpo de escritura: lo vacío viaja como ausente. */
export const bodyOf = (d: AssetDraft) => ({
  name: d.name.trim(),
  kind: d.kind,
  serial: d.serial.trim() || null,
  installed_on: d.installed || null,
  location_note: d.location.trim() || null,
});

/** Mensaje humano de un rechazo; el texto del servidor nunca se muestra. */
export function problemKey(e: unknown): Key {
  if (e instanceof ProblemError && e.problem.code === "asset_name_taken") return "assets.err.taken";
  const status = e instanceof ApiError ? e.status : 0;
  if (status === 422 || status === 400) return "assets.err.invalid";
  if (status === 403 || status === 404) return "assets.err.forbidden";
  if (status === 429) return "assets.err.busy";
  return "assets.err.server";
}

const DAY = new Intl.DateTimeFormat("es-PE", { day: "numeric", month: "short", year: "numeric", timeZone: "UTC" });
const MOMENT = new Intl.DateTimeFormat("es-PE", { day: "numeric", month: "short", year: "numeric" });

/** Fecha de calendario (sin hora): se lee en UTC para que la zona del navegador no la retroceda un día. */
export const formatDay = (iso: string) => DAY.format(new Date(`${iso}T00:00:00Z`));
/** Fecha local de un instante. */
export const formatMoment = (iso: string) => MOMENT.format(new Date(iso));
