// Hallazgos, conclusiones y recomendaciones de un reporte (FE-115): cada punto muestra en qué datos se apoya.
import { t } from "../../i18n";
import type { ReportInsightSet } from "./api";
import { insightBlocks } from "./summaryModel";
import { localizeTimes } from "../../lib/datetime";

export function Insights({ set }: { set: ReportInsightSet | undefined }) {
  if (!set) return null;
  return (
    <div className="grid gap-3">
      {insightBlocks(set).map((block) => (
        <section key={block.title} className="grid gap-1.5">
          <h3 className="text-sm font-medium text-fg">{t(block.title)}</h3>
          <ul className="grid gap-2">
            {block.points.map((p, i) => (
              <li key={i} className="rounded-control border border-border p-2">
                <p className="text-sm text-fg">{localizeTimes(p.text)}</p>
                {p.basis.length > 0 ? (
                  <p className="text-xs text-fg-3">
                    {t("reports.summary.insights.basis", { basis: p.basis.join("; ") })}
                  </p>
                ) : null}
              </li>
            ))}
          </ul>
        </section>
      ))}
      {set.omitted_count > 0 ? (
        <p className="text-xs text-fg-3">{t("reports.summary.insights.omitted", { n: set.omitted_count })}</p>
      ) : null}
    </div>
  );
}
