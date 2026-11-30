// Comparación entre la configuración deseada y la reportada, campo a campo (importada de ConfigCompare del MVP y mejorada):
// los campos salen del esquema versionado y el encabezado indica «Al día» o «Pendiente de aplicar» (R9).
import { CheckCircle2, Hourglass } from "lucide-react";
import { cn } from "../../lib/cn";
import { t } from "../../i18n";
import type { ConfigDoc } from "./api";
import { FIELDS, getPath } from "./validation";
import { zoneLabel } from "./zones";
import { localizeTimes } from "../../lib/datetime";

/** Un campo ausente muestra su valor por defecto del esquema (IUI-F1-11), igual que el formulario. */
export function formatValue(valor: unknown, porDefecto?: unknown, path?: string): string {
  if (path === "schedule.tz" && typeof valor === "string") return zoneLabel(valor, true);
  if (valor === undefined || valor === null) {
    if (porDefecto === undefined) return t("devices.config.noData");
    return t("devices.config.byDefault", { v: formatValue(porDefecto) });
  }
  if (typeof valor === "boolean") return t(valor ? "devices.config.on" : "devices.config.off");
  // El horario activo se guarda como `HH:MM-HH:MM`; al leerlo sigue la hora elegida.
  return localizeTimes(String(valor));
}

interface Props {
  desired: ConfigDoc;
  reported: ConfigDoc | null;
  inSync: boolean;
}

export function ConfigCompare({ desired, reported, inSync }: Props) {
  return (
    <section className="flex flex-col gap-2" aria-labelledby="cfg-compare">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 id="cfg-compare" className="text-base font-semibold text-fg">
            {t("devices.config.compareTitle")}
          </h3>
          <p className="text-xs text-fg-2">{t("devices.config.compareHint")}</p>
        </div>
        <span
          data-testid="config-sync"
          data-in-sync={inSync ? "true" : "false"}
          role="status"
          className={cn(
            "inline-flex items-center gap-1 rounded-chip px-2 py-0.5 text-sm font-medium",
            inSync ? "bg-ok-bg text-ok-fg" : "bg-warn-bg text-warn-fg",
          )}
        >
          {inSync ? <CheckCircle2 size={14} aria-hidden="true" /> : <Hourglass size={14} aria-hidden="true" />}
          {t(inSync ? "devices.config.syncedBadge" : "devices.config.pendingBadge")}
        </span>
      </div>
      <div className="overflow-x-auto rounded-card border border-border">
        <table className="w-full border-collapse text-sm">
          <caption className="sr-only">{t("devices.config.compareCaption")}</caption>
          <thead className="bg-sunken text-left text-xs text-fg-2">
            <tr className="h-(--row-h)">
              <th scope="col" className="px-2 font-medium">
                {t("devices.config.param")}
              </th>
              <th scope="col" className="px-2 font-medium">
                {t("devices.config.desired")}
              </th>
              <th scope="col" className="px-2 font-medium">
                {t("devices.config.reported")}
              </th>
            </tr>
          </thead>
          <tbody>
            {FIELDS.map((campo) => {
              const d = formatValue(getPath(desired, campo.path), campo.fallback, campo.path);
              const r = reported
                ? formatValue(getPath(reported, campo.path), campo.fallback, campo.path)
                : t("devices.config.noData");
              const efectivo = (doc: ConfigDoc | null) => formatValue(getPath(doc, campo.path) ?? campo.fallback);
              const distinto = efectivo(desired) !== (reported ? efectivo(reported) : null);
              return (
                <tr key={campo.path} className={cn("border-t border-border", distinto && "bg-warn-bg")}>
                  <th scope="row" className="px-2 py-1 text-left font-normal text-fg">
                    {t(campo.label)}
                  </th>
                  <td className="num px-2 py-1 text-fg">{d}</td>
                  <td className="num px-2 py-1 text-fg">
                    {r}
                    {distinto ? (
                      <span className="ml-2 text-xs font-medium text-warn-fg">{t("devices.config.different")}</span>
                    ) : null}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </section>
  );
}
