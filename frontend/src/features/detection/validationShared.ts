// Utilidades compartidas por el panel y los formularios de validación (FE-69).
export const INPUT =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg num";
export const fecha = (iso: string) =>
  new Date(iso).toLocaleString("es-PE", { day: "2-digit", month: "short", hour: "2-digit", minute: "2-digit" });
