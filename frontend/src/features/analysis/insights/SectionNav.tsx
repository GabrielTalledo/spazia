// Navegación entre los bloques del análisis; en móvil se desplaza en horizontal.
import { t, type Key } from "../../../i18n";
import { goTo } from "./Block";
import { SECTIONS, type SectionId } from "./types";

const TITLES: Record<SectionId, Key> = {
  summary: "insights.summary.title",
  findings: "analysis.findings.title",
  episodes: "insights.episodes.title",
  days: "insights.days.title",
  calendar: "insights.calendar.title",
  exposure: "insights.exposure.title",
  profile: "insights.profile.title",
  variability: "insights.variability.title",
  occupancy: "insights.occupancy.title",
  relations: "insights.relations.title",
  decide: "insights.decide.title",
  anomalies: "analysis.anomalies.title",
  forecast: "analysis.forecast.title",
  uvi: "analysis.uvi.title",
};

export function SectionNav() {
  return (
    <nav aria-label={t("insights.nav")} className="sticky top-0 z-10 min-w-0 bg-bg">
      <ul className="flex gap-1 overflow-x-auto py-1">
        {SECTIONS.map((id) => (
          <li key={id} className="shrink-0">
            <button
              type="button"
              className="min-h-8 rounded-control bg-sunken px-3 text-sm whitespace-nowrap text-fg-2 hover:text-fg"
              onClick={() => goTo(id)}
            >
              {t(TITLES[id])}
            </button>
          </li>
        ))}
      </ul>
    </nav>
  );
}
