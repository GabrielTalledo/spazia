// Comparación de modelos (FE-71, RF-33; solo administrador): campañas de un espacio con conteo manual, tolerancia y
// resultado por versión. Se carga aparte de la vista de Modelos para no pesar en su primer pintado.
import { useQuery } from "@tanstack/react-query";
import { Scale } from "lucide-react";
import { useState } from "react";
import { ApiError } from "../../api/http";
import { useSpaces } from "../../app/useSpaces";
import { Checkbox } from "../../components/ui/Checkbox";
import { registerMessages, t } from "../../i18n";
import { analysisMessages } from "../../i18n/es/analysis";
import { ModuleNote } from "../../routes/panel/Module";
import { getComparison } from "../analysis/api";
import { Failed } from "../analysis/parts";
import { listCampaigns, type Campaign } from "../detection/api";
import { Module } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { RowsSkeleton } from "../stats/parts";
import { ComparisonResult } from "./ComparisonResult";

registerMessages(analysisMessages);

const toleranceLabel = (n: number) => {
  if (n === 0) return t("analysis.compare.toleranceZero");
  return n === 1 ? t("analysis.compare.toleranceOne") : t("analysis.compare.toleranceN", { n });
};

function Result({ campaigns, tolerance }: { campaigns: string[]; tolerance: number }) {
  const query = useQuery({
    queryKey: ["models", "comparison", campaigns, tolerance],
    queryFn: ({ signal }) => getComparison(campaigns, tolerance, { signal }),
    enabled: campaigns.length > 0,
    retry: false,
  });
  if (campaigns.length === 0)
    return <ModuleNote title={t("analysis.compare.pick")} hint={t("analysis.compare.pickHint")} />;
  if (query.data) return <ComparisonResult data={query.data} />;
  if (query.error instanceof ApiError && query.error.status === 422)
    return <ModuleNote title={t("analysis.compare.noSamples")} hint={t("analysis.compare.noSamplesHint")} />;
  if (query.isError) return <Failed onRetry={() => void query.refetch()} />;
  return <RowsSkeleton rows={3} />;
}

function Picker({ campaigns }: { campaigns: Campaign[] }) {
  const [chosen, setChosen] = useState<string[]>(() => campaigns.slice(0, 20).map((c) => c.campaign_id));
  const [tolerance, setTolerance] = useState(1);
  const toggle = (id: string, on: boolean) =>
    setChosen((list) => (on ? [...list, id].slice(0, 20) : list.filter((x) => x !== id)));
  return (
    <>
      <div className="flex flex-wrap items-end justify-between gap-2">
        <fieldset className="flex min-w-0 flex-wrap gap-x-4 gap-y-1">
          <legend className="mb-1 text-xs font-medium text-fg-2">{t("analysis.compare.campaigns")}</legend>
          {campaigns.map((c) => (
            <label key={c.campaign_id} className="flex min-h-6 cursor-pointer items-center gap-2 text-sm text-fg">
              <Checkbox
                checked={chosen.includes(c.campaign_id)}
                onCheckedChange={(on) => toggle(c.campaign_id, on === true)}
              />
              {t("analysis.compare.sessions", { name: c.name, n: c.sessions_with_manual })}
            </label>
          ))}
        </fieldset>
        <label className="flex items-center gap-2 text-sm text-fg-2">
          {t("analysis.compare.tolerance")}
          <NativeSelect className="w-44" value={tolerance} onChange={(e) => setTolerance(Number(e.target.value))}>
            {[0, 1, 2, 3, 4, 5].map((n) => (
              <option key={n} value={n}>
                {toleranceLabel(n)}
              </option>
            ))}
          </NativeSelect>
        </label>
      </div>
      <Result campaigns={chosen} tolerance={tolerance} />
    </>
  );
}

function Campaigns({ spaceId }: { spaceId: string }) {
  const query = useQuery({
    queryKey: ["models", "campaigns", spaceId],
    queryFn: ({ signal }) => listCampaigns(spaceId, { signal }),
  });
  if (query.isError) return <Failed onRetry={() => void query.refetch()} />;
  if (!query.data) return <RowsSkeleton rows={3} />;
  const usable = query.data.items.filter((c) => c.sessions_with_manual > 0);
  if (usable.length === 0)
    return <ModuleNote title={t("analysis.compare.noCampaigns")} hint={t("analysis.compare.noCampaignsHint")} />;
  return <Picker campaigns={usable} />;
}

export default function Comparison() {
  const { espacios } = useSpaces();
  const [chosen, setChosen] = useState("");
  const space = espacios.find((e) => e.space_id === chosen) ?? espacios[0];
  if (!space) return null;
  return (
    <Module
      icon={Scale}
      title={t("analysis.compare.title")}
      hint={t("analysis.compare.hint")}
      action={
        <NativeSelect
          aria-label={t("analysis.compare.space")}
          className="w-36 sm:w-48"
          value={space.space_id}
          onChange={(e) => setChosen(e.target.value)}
        >
          {espacios.map((e) => (
            <option key={e.space_id} value={e.space_id}>
              {e.name}
            </option>
          ))}
        </NativeSelect>
      }
    >
      <Campaigns key={space.space_id} spaceId={space.space_id} />
    </Module>
  );
}
