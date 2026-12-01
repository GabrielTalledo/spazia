// Vista «Desempeño de alarmas» (/ops/alarm-performance, CAMBIO-019; ISA-18.2 §16 y EEMUA 191): operador y administrador
// eligen espacio y periodo, guardados en la URL, y ven las cifras calculadas sobre las alertas registradas.
import { BellRing, TriangleAlert } from "lucide-react";
import { useSearchParams } from "react-router";
import { ApiError } from "../../api/http";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { formatDate } from "../../lib/datetime";
import { useVariableInfo } from "../alerts/hooks";
import { alertsMessages } from "../alerts/messages";
import { ruleCause } from "../alerts/rules";
import type { AlertRuleBody } from "../alerts/api";
import { NativeSelect } from "../spaces/NativeSelect";
import { Segmented } from "../stats/parts";
import { useAlarmPerformance, type AlarmRuleRef } from "./api";
import { alarmPerformanceMessages } from "./messages";
import { periodOf, PERIODS } from "./model";
import { Anomalies, DailySeries, Figures, TopRules } from "./Panels";

// La condición de cada regla se escribe con las mismas frases que usa la vista de alertas.
registerMessages(alertsMessages);
registerMessages(alarmPerformanceMessages);

export default function AlarmPerformanceView() {
  const [params, setParams] = useSearchParams();
  const { espacios, status } = useSpaces();
  const space = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0] ?? null;
  const spaceId = space?.space_id ?? "";
  const period = periodOf(params.get("period"));
  const query = useAlarmPerformance(spaceId, period);
  const variable = useVariableInfo(spaceId);

  const describe = (rule: AlarmRuleRef) => {
    const info = variable(rule.variable);
    // La frase de la causa solo lee la fuente, la condición y los límites, que el informe trae con los mismos valores.
    const cause = ruleCause(rule as unknown as AlertRuleBody, info, "title");
    return cause ? t(cause.key, cause.params) : t("alerts.cause.unknown");
  };
  const set = (key: string, value: string) =>
    setParams((p) => new URLSearchParams({ ...Object.fromEntries(p), [key]: value }), { replace: true });

  const body = () => {
    if (status === "success" && !space)
      return <EmptyState icon={BellRing} title={t("alarmPerf.space.none")} hint={t("alarmPerf.space.noneHint")} />;
    if (status === "error" || query.status === "error") {
      const forbidden = query.error instanceof ApiError && query.error.status === 403;
      return (
        <EmptyState
          icon={TriangleAlert}
          title={t(forbidden ? "alarmPerf.forbidden" : "alarmPerf.error")}
          hint={t(forbidden ? "alarmPerf.forbiddenHint" : "state.errorHint")}
          action={forbidden ? undefined : <Button onClick={() => void query.refetch()}>{t("state.retry")}</Button>}
        />
      );
    }
    if (query.status === "pending")
      return (
        <div role="status" className="grid gap-(--gap) sm:grid-cols-2 lg:grid-cols-3">
          {[0, 1, 2, 3, 4].map((i) => (
            <Skeleton key={i} className="h-28" />
          ))}
          <span className="sr-only">{t("state.loading")}</span>
        </div>
      );
    const data = query.data;
    if (data.total === 0 && data.standing_count === 0)
      return <EmptyState icon={BellRing} title={t("alarmPerf.empty")} hint={t("alarmPerf.emptyHint")} />;
    return (
      <>
        <Figures data={data} />
        <DailySeries daily={data.daily} />
        <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
          <TopRules data={data} describe={describe} />
          <Anomalies data={data} describe={describe} />
        </div>
        <p className="text-xs text-fg-2">
          {t("alarmPerf.source", { from: formatDate(data.from), to: formatDate(data.to) })}
        </p>
      </>
    );
  };

  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <PageHeader
        title={t("alarmPerf.title")}
        description={t("alarmPerf.hint")}
        actions={
          <>
            {espacios.length > 1 ? (
              <label className="flex items-center gap-2 text-sm text-fg-2">
                {t("alarmPerf.space.label")}
                <NativeSelect
                  className="w-56"
                  value={space?.slug ?? ""}
                  onChange={(e) => set(SPACE_PARAM, e.target.value)}
                >
                  {espacios.map((e) => (
                    <option key={e.space_id} value={e.slug}>
                      {e.name}
                    </option>
                  ))}
                </NativeSelect>
              </label>
            ) : null}
            <Segmented
              label={t("alarmPerf.period.label")}
              value={String(period)}
              onChange={(v) => set("period", v)}
              options={PERIODS.map((p) => ({ value: String(p), label: t("alarmPerf.period.days", { n: p }) }))}
            />
          </>
        }
      />
      {body()}
    </section>
  );
}
