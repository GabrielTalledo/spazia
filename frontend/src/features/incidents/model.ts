// Reglas puras de las incidencias: categorías, estados y transiciones permitidas (FE-20, SPEC-029 §2.1).
import type { Key } from "../../i18n";
import type { Category, IncidentStatus } from "./api";

export const CATEGORIES: readonly Category[] = ["infrastructure", "equipment", "cleanliness", "safety", "other"];
export const CATEGORY_KEY: Record<Category, Key> = {
  infrastructure: "incident.category.infrastructure",
  equipment: "incident.category.equipment",
  cleanliness: "incident.category.cleanliness",
  safety: "incident.category.safety",
  other: "incident.category.other",
};
export const INCIDENT_STATUSES: readonly IncidentStatus[] = ["open", "in_progress", "resolved", "dismissed"];
export const STATUS: Record<IncidentStatus, { key: Key; tone: "warn" | "accent" | "ok" | "nodata" }> = {
  open: { key: "incident.status.open", tone: "warn" },
  in_progress: { key: "incident.status.inProgress", tone: "accent" },
  resolved: { key: "incident.status.resolved", tone: "ok" },
  dismissed: { key: "incident.status.dismissed", tone: "nodata" },
};

const NEXT: Record<IncidentStatus, readonly IncidentStatus[]> = {
  open: ["in_progress", "resolved", "dismissed"],
  in_progress: ["resolved", "dismissed"],
  resolved: [],
  dismissed: [],
};
export const nextStatuses = (s: IncidentStatus) => NEXT[s];

export const DESCRIPTION = { min: 10, max: 1000 } as const;
export const validDescription = (text: string) => {
  const n = text.trim().length;
  return n >= DESCRIPTION.min && n <= DESCRIPTION.max;
};
