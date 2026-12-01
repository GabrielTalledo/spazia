// Hallazgos: frases de reglas fijas con salto a su módulo; cuatro a la vista y el resto bajo demanda (FE-77).
// Importado de `analisis/components/Hallazgos` del MVP (DLT-029) y adaptado a tokens y catálogo.
import {
  Activity,
  ArrowRight,
  CalendarClock,
  CalendarDays,
  ChartSpline,
  Compass,
  Flame,
  Gauge,
  GitCompare,
  Lightbulb,
  Sun,
  TriangleAlert,
  Trophy,
  Users,
  type LucideIcon,
} from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { Module } from "../notifications/parts";
import { Callout, RowsSkeleton } from "../stats/parts";
import { goTo } from "./insights/Block";
import type { SectionId } from "./insights/types";

const ICON: Record<SectionId, LucideIcon> = {
  summary: Gauge,
  findings: Lightbulb,
  episodes: Flame,
  days: Trophy,
  calendar: CalendarDays,
  exposure: Sun,
  profile: ChartSpline,
  variability: Activity,
  occupancy: Users,
  relations: GitCompare,
  decide: Compass,
  anomalies: TriangleAlert,
  forecast: CalendarClock,
  uvi: Sun,
};
const SHOWN = 4;

interface Item {
  id: string;
  section: SectionId;
  text: string;
}

function List({ items }: { items: Item[] }) {
  return (
    <ul className="grid gap-1">
      {items.map((f) => {
        const Icon = ICON[f.section];
        return (
          <li key={f.id} className="motion-fade flex items-center gap-2 rounded-control bg-sunken py-1 pr-1 pl-2">
            <Icon size={14} aria-hidden="true" className="shrink-0 text-accent" />
            <span className="min-w-0 flex-1 text-sm text-fg">{f.text}</span>
            <Button
              variant="ghost"
              size="icon"
              aria-label={`${t("analysis.findings.go")}: ${f.text}`}
              onClick={() => goTo(f.section)}
            >
              <ArrowRight size={14} aria-hidden="true" />
            </Button>
          </li>
        );
      })}
    </ul>
  );
}

interface Props {
  items: Item[];
  loading: boolean;
  /** Pocos días con datos suficientes: se avisa y no se afirman tendencias. */
  few?: boolean;
}

export function Findings({ items, loading, few }: Props) {
  const [all, setAll] = useState(false);
  const body = () => {
    if (loading && items.length === 0) return <RowsSkeleton rows={4} />;
    if (items.length === 0) return <p className="text-sm text-fg-2">{t("analysis.findings.none")}</p>;
    return <List items={all ? items : items.slice(0, SHOWN)} />;
  };
  return (
    <Module icon={Lightbulb} title={t("analysis.findings.title")} hint={t("analysis.findings.hint")}>
      {few ? <Callout kind="warn">{t("insights.findings.few")}</Callout> : null}
      {body()}
      {items.length > SHOWN ? (
        <Button variant="ghost" className="self-start" aria-expanded={all} onClick={() => setAll((v) => !v)}>
          {all ? t("analysis.findings.less") : t("analysis.findings.more", { n: items.length })}
        </Button>
      ) : null}
    </Module>
  );
}
