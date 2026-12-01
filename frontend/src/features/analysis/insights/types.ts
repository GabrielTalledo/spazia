// Tipos del análisis de un espacio, tomados del contrato (CAMBIO-022).
import type { components } from "../../../api/schema";

type Schemas = components["schemas"];
export type SpaceAnalysis = Schemas["SpaceAnalysis"];
export type Threshold = Schemas["AnalysisThreshold"];
export type ThresholdKey = Threshold["key"];
export type ThresholdChange = Schemas["AnalysisThresholdChange"];
export type ThresholdSource = Schemas["AnalysisThresholdSource"];
export type Day = SpaceAnalysis["days"][number];
export type Episode = SpaceAnalysis["episodes"][number];
export type EpisodeKind = Episode["kind"];
export type Point = SpaceAnalysis["series"][number]["points"][number];

/** Condiciones con umbral propio; las combinadas solo existen como episodios. */
export type Condition = "uv" | "temperature" | "heat_index" | "humidity";

export const CONDITION_VARIABLE: Record<Condition, string> = {
  uv: "uv_index",
  temperature: "temperature",
  heat_index: "heat_index",
  humidity: "relative_humidity",
};
export const CONDITIONS = Object.keys(CONDITION_VARIABLE) as Condition[];

/** Secciones de la vista, en su orden de lectura. */
export const SECTIONS = [
  "summary",
  "findings",
  "episodes",
  "days",
  "calendar",
  "exposure",
  "profile",
  "variability",
  "occupancy",
  "relations",
  "decide",
  "anomalies",
  "forecast",
  "uvi",
] as const;
export type SectionId = (typeof SECTIONS)[number];
