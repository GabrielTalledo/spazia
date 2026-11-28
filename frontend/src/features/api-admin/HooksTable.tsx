// Tabla densa de webhooks del espacio (FE-88): destino, eventos, estado, fallos seguidos y última entrega; la fila abre su ficha.
// Base: VersionsTable de modelos (misma tabla, selección con botón accesible y región desplazable en pantallas angostas).
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import type { Webhook } from "./api";
import { formatInt, formatWhen } from "./format";
import { EVENT_KEY, HOOK_KEY, HOOK_TONE, hostOf } from "./model";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";
const COLUMNS = ["target", "events", "status", "failures", "last"] as const;

export function HooksTable({
  hooks,
  selected,
  onSelect,
}: {
  hooks: Webhook[];
  selected: string | null;
  onSelect: (id: string) => void;
}) {
  return (
    <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t("apiadm.hooks.title")}>
      <table className="w-full border-collapse">
        <caption className="sr-only">{t("apiadm.hooks.title")}</caption>
        <thead className="border-b border-border bg-sunken">
          <tr>
            {COLUMNS.map((c) => (
              <th key={c} scope="col" className={TH}>
                {t(`apiadm.col.${c}`)}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-border">
          {hooks.map((w) => {
            const id = w.webhook_id ?? "";
            const activa = selected === id;
            const fallos = w.consecutive_failures ?? 0;
            const eventos = w.event_types.map((e) => t(EVENT_KEY[e]));
            return (
              <tr
                key={id}
                onClick={() => onSelect(id)}
                className={cn(
                  "h-9 cursor-pointer transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none",
                  activa && "bg-accent-soft",
                )}
              >
                <th scope="row" className={cn(TD, "text-left")}>
                  <button
                    type="button"
                    aria-pressed={activa}
                    aria-label={t("apiadm.hook.select", { host: hostOf(w.url) })}
                    className="inline-flex min-h-7 max-w-60 flex-col items-start rounded-control text-left underline-offset-2 hover:underline"
                  >
                    <span className="max-w-full truncate font-medium">{hostOf(w.url)}</span>
                    {w.description ? (
                      <span className="max-w-full truncate text-xs text-fg-3">{w.description}</span>
                    ) : null}
                  </button>
                </th>
                <td className={cn(TD, "text-fg-2")} title={eventos.join(" · ")}>
                  {eventos.length === 1 ? eventos[0] : t("apiadm.events.n", { n: eventos.length })}
                </td>
                <td className={TD}>
                  <Badge tone={HOOK_TONE[w.status]}>{t(HOOK_KEY[w.status])}</Badge>
                </td>
                <td className={cn(TD, "num", fallos > 0 ? "text-warn-fg" : "text-fg-2")}>{formatInt(fallos)}</td>
                <td className={cn(TD, "num text-fg-2")}>{formatWhen(w.last_delivery_at)}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
