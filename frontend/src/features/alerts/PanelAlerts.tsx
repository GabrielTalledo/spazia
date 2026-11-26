// Módulo «Alertas» del panel (FE-44, RNF-02): aviso único con la alerta activa más severa y, debajo, las demás activas en filas
// de una línea. Se actualiza con el evento `alert` del flujo, sin sondeo. Base: AlertBanner y AlertsCard del panel del MVP.
import { BellRing, CircleCheck } from "lucide-react";
import { Link } from "react-router";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { SPACE_PARAM, useActiveSpace } from "../../app/useSpaces";
import { registerMessages, t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useNow } from "../../routes/panel/hooks/useNow";
import { Module, ModuleNote } from "../../routes/panel/Module";
import { formatAge } from "../../routes/panel/lib/format";
import { useAlertList, useAlertRules, useAlertStream, useVariableInfo, ruleFor } from "./hooks";
import { alertsMessages } from "./messages";
import { ageSeconds, causeOf, formatValue, isActive, sortAlerts } from "./model";
import { AlertLine, SeverityBadge, StateBadge, text } from "./parts";

registerMessages(alertsMessages);

const MAS = 3;
const AVISO = {
  high: "border-l-critical bg-critical-bg",
  medium: "border-l-warn bg-warn-bg",
  low: "border-l-nodata bg-nodata-bg",
} as const;

export default function PanelAlerts() {
  const espacio = useActiveSpace();
  const id = espacio.space_id;
  const lista = useAlertList(id, "active");
  const reglas = useAlertRules(id);
  const variable = useVariableInfo(id);
  const ahora = useNow();
  useAlertStream();

  const destino = (alertId?: string) => ({
    pathname: "/ops/alerts",
    search: `?${SPACE_PARAM}=${encodeURIComponent(espacio.slug)}${alertId ? `&alert=${encodeURIComponent(alertId)}` : ""}`,
  });
  const verTodas = (
    <Button variant="ghost" asChild>
      <Link to={destino()}>{t("alerts.panel.viewAll")}</Link>
    </Button>
  );

  const activas = sortAlerts((lista.data ?? []).filter(isActive));
  const [primera, ...resto] = activas;

  return (
    <Module title={t("alerts.panel.title")} actions={verTodas}>
      {lista.status === "pending" ? (
        <Skeleton className="h-12" />
      ) : lista.status === "error" ? (
        <ModuleNote
          title={t("alerts.error.title")}
          hint={t("alerts.error.hint")}
          action={
            <Button variant="outline" onClick={() => void lista.refetch()}>
              {t("state.retry")}
            </Button>
          }
        />
      ) : !primera ? (
        <div className="flex items-center gap-2 py-1">
          <CircleCheck size={16} aria-hidden="true" className="shrink-0 text-ok" />
          <p className="text-sm text-fg">
            {t("alerts.panel.none")} <span className="text-fg-2">{t("alerts.panel.noneHint")}</span>
          </p>
        </div>
      ) : (
        <div className="flex flex-col gap-1.5">
          <Link
            key={primera.alert_id}
            to={destino(primera.alert_id)}
            aria-label={`${t("alerts.panel.mostSevere")}: ${text(causeOf(primera, ruleFor(reglas.data, primera), variable))}`}
            className={cn(
              "datum-flash flex flex-col gap-1 rounded-control border-l-4 px-2 py-1.5 transition-opacity duration-(--dur-fast) ease-spazia hover:opacity-90 focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none motion-reduce:transition-none",
              AVISO[primera.severity],
            )}
          >
            <span className="flex min-w-0 items-center gap-2">
              <BellRing size={14} aria-hidden="true" className="shrink-0 text-fg" />
              <span className="min-w-0 flex-1 truncate text-sm font-semibold text-fg">
                {text(causeOf(primera, ruleFor(reglas.data, primera), variable))}
              </span>
            </span>
            <span className="flex flex-wrap items-center gap-1.5 text-xs text-fg-2">
              <SeverityBadge severity={primera.severity} />
              <StateBadge state={primera.state} />
              <span className="num">{t("alerts.openedAgo", { age: formatAge(ageSeconds(primera, ahora)) })}</span>
              {formatValue(primera.trigger_value, variable(primera.variable)) ? (
                <span className="num">
                  {t("alerts.panel.value", {
                    value: formatValue(primera.trigger_value, variable(primera.variable)) ?? "",
                  })}
                </span>
              ) : null}
            </span>
          </Link>
          {resto.length > 0 ? (
            <ul aria-label={t("alerts.list.label")} className="flex flex-col">
              {resto.slice(0, MAS).map((a) => (
                <li key={a.alert_id}>
                  <Link
                    to={destino(a.alert_id)}
                    className="block rounded-control transition-colors duration-(--dur-fast) hover:bg-hover focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none motion-reduce:transition-none"
                  >
                    <AlertLine alert={a} cause={text(causeOf(a, ruleFor(reglas.data, a), variable))} now={ahora} />
                  </Link>
                </li>
              ))}
            </ul>
          ) : null}
          {resto.length > MAS ? (
            <p className="text-xs text-fg-2">
              {resto.length - MAS === 1
                ? t("alerts.panel.more.one")
                : t("alerts.panel.more.other", { n: resto.length - MAS })}
            </p>
          ) : null}
        </div>
      )}
    </Module>
  );
}
