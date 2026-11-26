// Piezas comunes de las alertas: insignias de severidad y estado, y la fila de una línea (28–32 px) que comparten el panel y la vista.
import { BellOff, ChevronRight } from "lucide-react";
import type { ReactNode } from "react";
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatAge } from "../../routes/panel/lib/format";
import type { Alert, AlertSeverity, AlertState } from "./api";
import { SEVERITY, STATE, ageSeconds, isSilenced, type Message } from "./model";

export const text = (m: Message) => t(m.key, m.params);

export function SeverityBadge({ severity }: { severity: AlertSeverity }) {
  const s = SEVERITY[severity];
  return (
    <Badge tone={s.tone}>
      <span className="sr-only">{t("alerts.severityLabel")} </span>
      {t(s.key)}
    </Badge>
  );
}

export function StateBadge({ state }: { state: AlertState }) {
  const s = STATE[state];
  return (
    <Badge tone="outline" dot={false}>
      {t(s.key)}
    </Badge>
  );
}

/** Barra lateral de color por severidad; acompaña a la palabra, nunca la reemplaza. */
export const SEVERITY_EDGE = {
  high: "border-l-critical",
  medium: "border-l-warn",
  low: "border-l-nodata",
} as const satisfies Record<AlertSeverity, string>;

const HORA = new Intl.DateTimeFormat("es-PE", { hour: "2-digit", minute: "2-digit", hour12: false });
export const formatTime = (iso: string) => HORA.format(new Date(iso));

/** Fila de una línea: severidad, causa, estado y edad; el contenedor decide si es enlace o botón. */
export function AlertLine({
  alert,
  cause,
  now,
  selected,
  trailing,
}: {
  alert: Alert;
  cause: string;
  now: number;
  selected?: boolean;
  trailing?: ReactNode;
}) {
  const silenciada = isSilenced(alert, now);
  return (
    <span
      className={cn(
        "flex min-h-7 w-full min-w-0 items-center gap-2 border-l-4 py-1 pr-1 pl-2 text-left",
        SEVERITY_EDGE[alert.severity],
        alert.state === "closed" && "text-fg-2",
        selected && "bg-accent-soft",
      )}
    >
      <SeverityBadge severity={alert.severity} />
      <span className="min-w-0 flex-1 truncate text-sm text-fg" title={cause}>
        {cause}
      </span>
      {silenciada ? (
        <span
          className="inline-flex shrink-0 text-fg-2"
          title={t("alerts.silenced", { time: formatTime(alert.silenced_until as string) })}
        >
          <BellOff size={14} aria-hidden="true" />
          <span className="sr-only">{t("alerts.silenced", { time: formatTime(alert.silenced_until as string) })}</span>
        </span>
      ) : null}
      <span className="max-sm:hidden">
        <StateBadge state={alert.state} />
      </span>
      <span className="num shrink-0 text-xs text-fg-2">{formatAge(ageSeconds(alert, now))}</span>
      {trailing ?? <ChevronRight size={14} aria-hidden="true" className="shrink-0 text-fg-3" />}
    </span>
  );
}
