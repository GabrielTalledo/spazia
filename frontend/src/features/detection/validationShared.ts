// Utilidades compartidas por el panel y los formularios de validación (FE-69).
import { formatDateTime } from "../../lib/datetime";
export const INPUT =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg num";
export const fecha = (iso: string) => formatDateTime(iso);
