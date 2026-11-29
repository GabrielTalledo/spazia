// Validación y vista previa de los perfiles de modo (FE-59): límites del contrato `NodeModeProfileWrite` y filas «de X a Y».
// Importado de `nodos/lib/shadow.ts` del MVP (validar, comparar y describir cambios) sobre los campos de los perfiles.
import { t, type Key } from "../../i18n";
import type { NodeModeProfile, NodeModeProfileWrite } from "./fleetApi";

export const LIMITS = {
  reading_interval_s: { min: 10, max: 3600 },
  heartbeat_interval_s: { min: 30, max: 600 },
  capture_interval_s: { min: 10, max: 3600 },
} as const;
export type NumericField = keyof typeof LIMITS;
export type ProfileDraft = Pick<NodeModeProfileWrite, NumericField | "display_template">;
export type ProfileErrors = Partial<Record<NumericField, string>>;

const FIELD_LABEL: Record<NumericField | "display_template", Key> = {
  reading_interval_s: "fleetOps.profiles.reading",
  heartbeat_interval_s: "fleetOps.profiles.heartbeat",
  capture_interval_s: "fleetOps.profiles.capture",
  display_template: "fleetOps.profiles.display",
};

export const toDraft = (p: NodeModeProfile): ProfileDraft => ({
  reading_interval_s: p.reading_interval_s,
  heartbeat_interval_s: p.heartbeat_interval_s,
  capture_interval_s: p.capture_interval_s,
  display_template: p.display_template,
});

export function validateProfile(draft: ProfileDraft): ProfileErrors {
  const errores: ProfileErrors = {};
  for (const campo of Object.keys(LIMITS) as NumericField[]) {
    const valor = draft[campo];
    // Solo la foto admite «en pausa» (vacío).
    if (valor === null && campo === "capture_interval_s") continue;
    const { min, max } = LIMITS[campo];
    if (typeof valor !== "number" || !Number.isInteger(valor) || valor < min || valor > max)
      errores[campo] = t("fleetOps.profiles.range", { min, max });
  }
  return errores;
}

export function describeValue(campo: NumericField | "display_template", draft: ProfileDraft): string {
  if (campo === "display_template") return t(`fleetOps.profiles.display.${draft.display_template}`);
  const valor = draft[campo];
  return valor === null ? t("fleetOps.profiles.paused") : t("fleetOps.profiles.seconds", { n: valor });
}

export interface ChangeRow {
  field: string;
  from: string;
  to: string;
}

export function describeChanges(before: ProfileDraft, after: ProfileDraft): ChangeRow[] {
  return (Object.keys(FIELD_LABEL) as (NumericField | "display_template")[])
    .filter((c) => before[c] !== after[c])
    .map((c) => ({ field: t(FIELD_LABEL[c]), from: describeValue(c, before), to: describeValue(c, after) }));
}
