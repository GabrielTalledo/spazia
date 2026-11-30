// «Un día habitual»: mediana y banda P10–P90 por hora de la variable elegida, con los huecos como huecos (FE-76, FE-77).
// Adapta `analisis/components/PerfilHorario` del MVP reutilizando el patrón por hora de Estadísticas.
import { ChartNoAxesColumn } from "lucide-react";
import { useState } from "react";
import { BandChart } from "../../charts/BandChart";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { t } from "../../i18n";
import { ModuleNote } from "../../routes/panel/Module";
import { Module } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { Pattern, Range } from "../stats/api";
import { usePattern } from "../stats/hooks";
import { Callout, RowsSkeleton } from "../stats/parts";
import { hourLabel, instants, nameOf, value } from "./model";
import { Failed } from "./parts";

function Profile({ data, name }: { data: Pattern; name: string }) {
  const cells = [...data.cells].sort((a, b) => (a.hour ?? 0) - (b.hour ?? 0));
  if (!cells.some((c) => c.p50 !== null))
    return <ModuleNote title={t("analysis.profile.empty")} hint={t("analysis.profile.emptyHint")} />;
  const points = cells.map((c) => ({ label: hourLabel(c.hour ?? 0), p10: c.p10, p50: c.p50, p90: c.p90 }));
  const rows = points.map((p) => ({ label: p.label, p50: value(p.p50), p10: value(p.p10), p90: value(p.p90) }));
  const title = t("analysis.profile.chart", { variable: name });
  return (
    <div className="datum-flash grid gap-2">
      {data.sufficient ? null : (
        <Callout kind="warn">
          {t("analysis.profile.insufficient", { have: data.days_with_data, need: data.min_days })}
        </Callout>
      )}
      <BandChart points={points} ariaLabel={title} formatValue={(v) => value(v)} />
      <ChartDataTable
        caption={title}
        rows={rows}
        columns={[
          { key: "label", label: t("analysis.profile.hour") },
          { key: "p50", label: t("analysis.profile.median") },
          { key: "p10", label: t("analysis.profile.low") },
          { key: "p90", label: t("analysis.profile.high") },
        ]}
      />
    </div>
  );
}

export function ProfileModule({ spaceId, range, variables }: { spaceId: string; range: Range; variables: string[] }) {
  const options = [...new Set([...variables, "occupancy"])];
  const [chosen, setChosen] = useState("");
  const code = options.includes(chosen) ? chosen : options[0]!;
  const query = usePattern(spaceId, code, "hourly_profile", null, instants(range));
  const body = () => {
    if (query.data) return <Profile data={query.data} name={nameOf(code)} />;
    if (query.isError) return <Failed onRetry={() => void query.refetch()} />;
    return <RowsSkeleton rows={5} />;
  };
  return (
    <Module
      icon={ChartNoAxesColumn}
      title={t("analysis.profile.title")}
      hint={t("analysis.profile.hint")}
      action={
        <NativeSelect
          aria-label={t("analysis.profile.variable")}
          value={code}
          onChange={(e) => setChosen(e.target.value)}
        >
          {options.map((o) => (
            <option key={o} value={o}>
              {nameOf(o)}
            </option>
          ))}
        </NativeSelect>
      }
    >
      {body()}
    </Module>
  );
}
