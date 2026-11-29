// Hallazgos: frases de reglas fijas con salto a su módulo; cuatro a la vista y el resto bajo demanda (FE-77).
// Importado de `analisis/components/Hallazgos` del MVP (DLT-029) y adaptado a tokens y catálogo.
import { ArrowRight, CalendarClock, Lightbulb, Sun, TriangleAlert, type LucideIcon } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { Module } from "../notifications/parts";
import { RowsSkeleton } from "../stats/parts";
import type { Finding, Section } from "./model";

const ICON: Record<Section, LucideIcon> = { anomalies: TriangleAlert, forecast: CalendarClock, uvi: Sun };
const SHOWN = 4;

function go(section: Section) {
  const target = document.getElementById(`analysis-${section}`);
  target?.scrollIntoView({ block: "start" });
  target?.focus({ preventScroll: true });
}

function List({ items }: { items: Finding[] }) {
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
              onClick={() => go(f.section)}
            >
              <ArrowRight size={14} aria-hidden="true" />
            </Button>
          </li>
        );
      })}
    </ul>
  );
}

export function Findings({ items, loading }: { items: Finding[]; loading: boolean }) {
  const [all, setAll] = useState(false);
  const body = () => {
    if (loading && items.length === 0) return <RowsSkeleton rows={4} />;
    if (items.length === 0) return <p className="text-sm text-fg-2">{t("analysis.findings.none")}</p>;
    return <List items={all ? items : items.slice(0, SHOWN)} />;
  };
  return (
    <Module icon={Lightbulb} title={t("analysis.findings.title")} hint={t("analysis.findings.hint")}>
      {body()}
      {items.length > SHOWN ? (
        <Button variant="ghost" className="self-start" aria-expanded={all} onClick={() => setAll((v) => !v)}>
          {all ? t("analysis.findings.less") : t("analysis.findings.more", { n: items.length })}
        </Button>
      ) : null}
    </Module>
  );
}
