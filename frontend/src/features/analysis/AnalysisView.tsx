// Vista «Análisis» (/ops/analysis, FE-77, FE-49, RF-33; operador y administrador): hallazgos, anomalías con su regla,
// día habitual, pronóstico referencial e IUV frente al oficial. Base: «analisis» del MVP (DLT-029).
import { Activity } from "lucide-react";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { analysisMessages } from "../../i18n/es/analysis";
import { NativeSelect } from "../spaces/NativeSelect";
import { Segmented } from "../stats/parts";
import { AnalysisContent } from "./AnalysisContent";

registerMessages(analysisMessages);

const PERIODS = ["7", "30", "90"] as const;

export default function AnalysisView() {
  const [params, setParams] = useSearchParams();
  const { espacios, status } = useSpaces();
  const space = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0] ?? null;
  const [period, setPeriod] = useState<(typeof PERIODS)[number]>("30");
  const choose = (slug: string) =>
    setParams((p) => new URLSearchParams({ ...Object.fromEntries(p), [SPACE_PARAM]: slug }), { replace: true });
  const body = () => {
    if (space) return <AnalysisContent key={space.space_id} spaceId={space.space_id} days={Number(period)} />;
    if (status === "pending") return <Skeleton className="h-96" />;
    return <EmptyState icon={Activity} title={t("analysis.noSpace.title")} hint={t("analysis.noSpace.hint")} />;
  };
  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1 basis-64">
          <h1 className="text-title font-semibold text-fg">{t("analysis.title")}</h1>
          <p className="text-sm text-fg-2">{t("analysis.subtitle")}</p>
        </div>
        <Segmented
          label={t("analysis.period")}
          value={period}
          onChange={setPeriod}
          options={PERIODS.map((p) => ({ value: p, label: t("analysis.period.days", { n: p }) }))}
        />
        {espacios.length > 1 ? (
          <label className="flex items-center gap-2 text-sm text-fg-2">
            {t("analysis.space")}
            <NativeSelect className="w-56" value={space?.slug ?? ""} onChange={(e) => choose(e.target.value)}>
              {espacios.map((e) => (
                <option key={e.space_id} value={e.slug}>
                  {e.name}
                </option>
              ))}
            </NativeSelect>
          </label>
        ) : null}
      </header>
      {body()}
    </section>
  );
}
