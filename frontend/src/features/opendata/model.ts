// Reglas puras de los conjuntos de datos abiertos: dirección web, validación, cuerpos de escritura y periodo (FE-90).
import type { components } from "../../api/schema";
import type { Errors } from "../comms/model";

type Schemas = components["schemas"];
export type Dataset = Schemas["OpenDatasetAdmin"];
export type DatasetPatch = Schemas["OpenDatasetPatch"];
export type DatasetKind = Dataset["kind"];
export type Granularity = Dataset["granularity"];

export const MIN_K = 5;
export const MAX_SPACES = 20;
const MAX_DAYS = 366;
const SLUG = /^[a-z0-9-]{3,60}$/;

export const DATASET_TONE = { draft: "outline", published: "ok", withdrawn: "nodata" } as const;

/** Propuesta de dirección web a partir del nombre: sin tildes, en minúsculas y separada por guiones. */
export const slugify = (text: string) =>
  text
    .normalize("NFD")
    .replace(/\p{Diacritic}/gu, "")
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 60)
    .replace(/-+$/, "");

export interface DatasetDraft {
  title: string;
  description: string;
  slug: string;
  kind: DatasetKind;
  granularity: Granularity;
  spaces: string[];
  variables: string[];
  k: string;
  from: string;
  to: string;
}

export function datasetDraft(d: Dataset | null): DatasetDraft {
  return {
    title: d?.title ?? "",
    description: d?.description ?? "",
    slug: d?.slug ?? "",
    kind: d?.kind ?? "environment",
    granularity: d?.granularity ?? "hour",
    spaces: d ? [...d.space_ids] : [],
    variables: d?.variables ? [...d.variables] : [],
    k: String(d?.k_min ?? MIN_K),
    from: d?.from ?? "",
    to: d?.to ?? "",
  };
}

export function validateDataset(d: DatasetDraft): Errors {
  const e: Errors = {};
  const title = d.title.trim();
  if (!title || title.length > 120) e.title = "od.err.title";
  if (d.description.length > 1000) e.description = "od.err.description";
  if (!SLUG.test(d.slug)) e.slug = "od.err.address";
  if (!d.spaces.length || d.spaces.length > MAX_SPACES) e.spaces = "od.err.spaces";
  if (d.kind === "environment" && !d.variables.length) e.variables = "od.err.variables";
  if (!Number.isInteger(Number(d.k)) || Number(d.k) < MIN_K) e.k = "od.err.k";
  if (!d.from) e.from = "od.err.from";
  if (d.to && d.from && d.to < d.from) e.to = "od.err.to";
  return e;
}

/** Campos que se pueden cambiar después; contenido, detalle, dirección e inicio quedan fijos al crear. */
export function datasetPatch(d: DatasetDraft): DatasetPatch {
  return {
    title: d.title.trim(),
    description: d.description.trim(),
    space_ids: d.spaces,
    k_min: Number(d.k),
    to: d.to || null,
    ...(d.kind === "environment" ? { variables: d.variables } : {}),
  };
}

export function datasetCreate(d: DatasetDraft): Dataset {
  return {
    ...datasetPatch(d),
    title: d.title.trim(),
    space_ids: d.spaces,
    k_min: Number(d.k),
    slug: d.slug,
    kind: d.kind,
    granularity: d.granularity,
    license: "CC-BY-4.0",
    from: d.from,
  };
}

const day = (date: Date) => date.toISOString().slice(0, 10);

const DATE = new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeZone: "UTC" });
export const showDay = (value: string) => DATE.format(new Date(value));

export const FILTERS = ["current", "withdrawn", "all"] as const;
export type DatasetFilter = (typeof FILTERS)[number];

/** «Vigentes» son los borradores y publicados: lo que aún se puede cambiar o descargar. */
export const filterDatasets = (items: readonly Dataset[], filter: DatasetFilter) =>
  items.filter((d) => filter === "all" || (d.status === "withdrawn") === (filter === "withdrawn"));

export const coverageOf = (items: readonly Dataset[], spaceId: string) => {
  const mine = items.filter((d) => d.space_ids.includes(spaceId));
  return {
    published: mine.filter((d) => d.status === "published").length,
    drafts: mine.filter((d) => (d.status ?? "draft") === "draft").length,
  };
};

/** Cuántos conjuntos vigentes incluyen cada variable, de la más usada a la menos. */
export function variableUse(items: readonly Dataset[]) {
  const counts = new Map<string, number>();
  for (const d of filterDatasets(items, "current"))
    for (const code of d.variables ?? []) counts.set(code, (counts.get(code) ?? 0) + 1);
  return [...counts].map(([code, count]) => ({ code, count })).sort((a, b) => b.count - a.count);
}

/** Tramo de cada conjunto sobre un eje común, en fracciones de 0 a 1; sin fin, llega hasta hoy. */
export function periodSpans(items: readonly Dataset[], today: Date) {
  const now = day(today);
  const rows = items.map((d) => ({ dataset: d, start: Date.parse(d.from), end: Date.parse(d.to ?? now) }));
  const from = Math.min(...rows.map((r) => r.start));
  const to = Math.max(...rows.map((r) => Math.max(r.end, r.start)));
  const length = to - from || 1;
  return {
    from: day(new Date(from)),
    to: day(new Date(to)),
    rows: rows.map((r) => ({
      dataset: r.dataset,
      offset: (r.start - from) / length,
      width: Math.max(0.02, (r.end - r.start) / length),
    })),
  };
}

/** Periodo de una descarga: el del conjunto, recortado a los últimos 366 días que admite la API pública. */
export function downloadRange(dataset: Pick<Dataset, "from" | "to">, today: Date) {
  const to = dataset.to ?? day(today);
  const earliest = day(new Date(Date.parse(to) - (MAX_DAYS - 1) * 86_400_000));
  return { from: dataset.from > earliest ? dataset.from : earliest, to };
}

export const rowsUrl = (slug: string) => `/api/public/v1/open-data/datasets/${encodeURIComponent(slug)}/rows`;
