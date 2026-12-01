// Prueba de la regla del editor con los últimos 7 días de datos guardados (CAMBIO-019, ISA-18.2): cuántas alarmas habría
// abierto, cuándo y cuánto habrían durado. No guarda la regla ni avisa a nadie; el resultado caduca al cambiar la regla.
import { History } from "lucide-react";
import { useId } from "react";
import { ProblemError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { formatDateTime, formatDayMonth } from "../../lib/datetime";
import { Notice } from "../bookings/parts";
import type { AlertRule, AlertRuleSimulation } from "./api";
import { useSimulateRule } from "./hooks";
import { formatValue, type VariableInfo } from "./model";
import { text } from "./parts";
import { firedMessage, recentEpisodes, segments, spanMessage } from "./simulation";

export function RuleSimulation({
  spaceId,
  body,
  info,
  ready,
}: {
  spaceId: string;
  body: AlertRule;
  info: VariableInfo | undefined;
  /** Valida el formulario antes de probar; marca los campos con error. */
  ready: () => boolean;
}) {
  const id = useId();
  const probar = useSimulateRule(spaceId);
  const vigente = Boolean(probar.variables) && JSON.stringify(probar.variables) === JSON.stringify(body);
  const limitado = probar.error instanceof ProblemError && probar.error.problem.status === 429;
  return (
    <section aria-labelledby={id} className="flex flex-col gap-2 border-t border-border pt-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex min-w-0 flex-col">
          <h3 id={id} className="text-sm font-semibold text-fg">
            {t("alerts.rules.sim.title")}
          </h3>
          <p className="text-xs text-fg-2">{t("alerts.rules.sim.hint")}</p>
        </div>
        <Button
          type="button"
          variant="outline"
          disabled={probar.isPending}
          onClick={() => {
            if (ready()) probar.mutate(body);
          }}
        >
          <History size={16} aria-hidden="true" />
          {t(probar.isPending ? "alerts.rules.sim.running" : "alerts.rules.sim.run")}
        </Button>
      </div>
      {probar.isPending ? <Skeleton className="h-16" /> : null}
      {vigente && probar.isError ? (
        <Notice kind="error" message={{ key: limitado ? "alerts.rules.sim.limited" : "alerts.rules.sim.error" }} />
      ) : null}
      <div role="status">{vigente && probar.data ? <Result data={probar.data} info={info} /> : null}</div>
    </section>
  );
}

function Result({ data, info }: { data: AlertRuleSimulation; info: VariableInfo | undefined }) {
  if (data.unavailable_reason) {
    const key = data.unavailable_reason === "no_data" ? "alerts.rules.sim.noData" : "alerts.rules.sim.unsupported";
    return <p className="rounded-control bg-sunken p-2 text-sm text-fg">{t(key)}</p>;
  }
  const lista = recentEpisodes(data);
  const resto = data.fired_count - lista.length;
  return (
    <div className="flex flex-col gap-2 rounded-control bg-sunken p-2 text-sm text-fg">
      {data.fired_count === 0 ? (
        <p>{t("alerts.rules.sim.none")}</p>
      ) : (
        <p>
          <strong className="num font-semibold">{text(firedMessage(data.fired_count))}</strong>{" "}
          {t("alerts.rules.sim.total", { span: text(spanMessage(data.total_seconds)) })}
        </p>
      )}
      <div aria-hidden="true" className="flex flex-col gap-0.5">
        <div className="relative h-4 overflow-hidden rounded-chip border border-border-strong bg-surface">
          {segments(data).map((s) => (
            <span
              key={s.id}
              className="absolute inset-y-0 min-w-0.5 bg-warn"
              style={{ left: `${s.left}%`, width: `${s.width}%` }}
            />
          ))}
        </div>
        <div className="num flex justify-between text-xs text-fg-2">
          <span>{formatDayMonth(data.from)}</span>
          <span>{formatDayMonth(data.to)}</span>
        </div>
      </div>
      {lista.length > 0 ? (
        <ul className="flex flex-col divide-y divide-border" aria-label={t("alerts.rules.sim.list")}>
          {lista.map((e) => {
            const pico = formatValue(e.peak_value, info);
            return (
              <li key={e.opened_at} className="num flex flex-wrap justify-between gap-x-3 py-1">
                <span>{formatDateTime(e.opened_at)}</span>
                <span className="text-fg-2">
                  {t(e.closed_at ? "alerts.rules.sim.lasted" : "alerts.rules.sim.stillOpen", {
                    span: text(spanMessage(e.duration_seconds)),
                  })}
                  {pico ? ` · ${t("alerts.rules.sim.peak", { value: pico })}` : null}
                </span>
              </li>
            );
          })}
        </ul>
      ) : null}
      {resto > 0 ? <p className="text-xs text-fg-2">{t("alerts.rules.sim.more", { n: resto })}</p> : null}
    </div>
  );
}
