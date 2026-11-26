// Validación del formulario con reglas tomadas del esquema node-config/2 (una sola fuente, SPEC-009 R6).
// La CSP del sitio no admite generación de código en ejecución, así que no se compila el esquema: se interpretan sus palabras clave.
import schema from "../../../../contracts/schemas/node-config.v2.schema.json";
import { t, type Key } from "../../i18n";
import type { ConfigDoc } from "./api";

export type FieldType = "int" | "bool" | "text";
export interface FieldDef {
  path: string;
  type: FieldType;
  min?: number;
  max?: number;
  pattern?: RegExp;
  minLength?: number;
  maxLength?: number;
  label: Key;
  /** Valor por defecto del esquema: se muestra si el documento no trae el campo. */
  fallback?: unknown;
}

/** Campos editables fijados por SPEC-009 §2; el resto del documento se conserva intacto al guardar. */
const EDITABLES = [
  "sampling.read_every_s",
  "publishing.every_s",
  "publishing.idle_every_s",
  "publishing.on_change",
  "publishing.heartbeat_every_s",
  "schedule.active",
  "schedule.tz",
  "alarms.local_display",
  "alarms.local_sound",
  "display.page_every_s",
] as const;

type Prop = {
  type?: string;
  default?: unknown;
  minimum?: number;
  maximum?: number;
  pattern?: string;
  minLength?: number;
  maxLength?: number;
};

function propOf(path: string): Prop {
  const [grupo, campo] = path.split(".");
  const raiz = schema.properties as unknown as Record<string, { properties: Record<string, Prop> }>;
  return raiz[grupo].properties[campo];
}

export const FIELDS: FieldDef[] = EDITABLES.map((path) => {
  const p = propOf(path);
  return {
    path,
    type: p.type === "integer" ? "int" : p.type === "boolean" ? "bool" : "text",
    min: p.minimum,
    max: p.maximum,
    pattern: p.pattern ? new RegExp(p.pattern) : undefined,
    minLength: p.minLength,
    maxLength: p.maxLength,
    label: `devices.field.${path}` as Key,
    fallback: p.default,
  };
});

export const getPath = (doc: ConfigDoc | null | undefined, path: string): unknown => {
  let actual: unknown = doc;
  for (const clave of path.split(".")) {
    if (actual === null || typeof actual !== "object") return undefined;
    actual = (actual as Record<string, unknown>)[clave];
  }
  return actual;
};

/** Copia del documento con el valor cambiado; no toca los campos desconocidos (R7). */
export function setPath(doc: ConfigDoc, path: string, valor: unknown): ConfigDoc {
  const [grupo, campo] = path.split(".");
  const previo = (doc[grupo] ?? {}) as Record<string, unknown>;
  return { ...doc, [grupo]: { ...previo, [campo]: valor } };
}

/** Devuelve el mensaje de error en español o null si el valor cumple el esquema. */
export function validateField(def: FieldDef, valor: unknown): string | null {
  if (def.type === "bool") return typeof valor === "boolean" ? null : t("devices.valid.generic");
  if (def.type === "int") {
    if (typeof valor !== "number" || !Number.isInteger(valor)) return t("devices.valid.integer");
    if ((def.min !== undefined && valor < def.min) || (def.max !== undefined && valor > def.max))
      return t("devices.valid.range", { min: def.min ?? "", max: def.max ?? "" });
    return null;
  }
  if (typeof valor !== "string") return t("devices.valid.generic");
  if (def.pattern && !def.pattern.test(valor)) return t("devices.valid.pattern");
  if ((def.minLength && valor.length < def.minLength) || (def.maxLength && valor.length > def.maxLength))
    return t("devices.valid.length", { min: def.minLength ?? 0, max: def.maxLength ?? "" });
  return null;
}
