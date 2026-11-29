// Cifras del periodo: las estimaciones llevan el rótulo referencial y lo que no hay se dice «Sin dato» (FE-77, INV-03).
import { Activity, Sun, SunMedium, Users } from "lucide-react";
import { KpiCard } from "../../components/ui/KpiCard";
import { ReferentialTag } from "../../components/ui/ReferentialTag";
import { t } from "../../i18n";
import type { Forecast, UviComparison } from "./api";
import { hourLabel, peak, value } from "./model";

interface Props {
  days: number;
  total: number | null;
  loading: boolean;
  forecast?: Forecast;
  uvi?: UviComparison;
}

export function Summary({ days, total, loading, forecast, uvi }: Props) {
  const points = forecast?.available ? forecast.points : [];
  const people = peak(points, (p) => p.occupancy);
  const expected = peak(points, (p) => p.uv_index);
  const measured = peak(uvi?.hours ?? [], (h) => h.measured);
  return (
    <div className="grid gap-(--gap) sm:grid-cols-2 xl:grid-cols-4">
      <KpiCard
        title={t("analysis.kpi.episodes")}
        icon={Activity}
        value={total}
        loading={loading}
        age={<span className="text-xs text-fg-2">{t("analysis.kpi.episodes.footer", { n: days })}</span>}
      />
      {/* El rótulo va bajo la cifra: junto al título lo recortaba en cuatro columnas. */}
      <KpiCard
        title={t("analysis.kpi.peak")}
        icon={Users}
        value={people && people.value > 0 ? hourLabel(people.item.hour) : null}
        badge={<ReferentialTag />}
      />
      <KpiCard
        title={t("analysis.kpi.uvForecast")}
        icon={SunMedium}
        value={expected ? value(expected.value) : null}
        badge={<ReferentialTag />}
      />
      <KpiCard title={t("analysis.kpi.uvMeasured")} icon={Sun} value={measured ? value(measured.value) : null} />
    </div>
  );
}
