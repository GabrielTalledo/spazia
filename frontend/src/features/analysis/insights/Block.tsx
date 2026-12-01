// Marco común de un bloque: destino del salto, título y umbral usado con su origen.
import type { LucideIcon } from "lucide-react";
import type { ReactNode } from "react";
import { Module } from "../../notifications/parts";
import { has, thresholdOf } from "./data";
import { thresholdText } from "./format";
import { THRESHOLD_VARIABLE } from "./scales";
import type { SectionId, SpaceAnalysis, ThresholdKey } from "./types";

interface Props {
  id: SectionId;
  title: string;
  hint?: string;
  icon: LucideIcon;
  action?: ReactNode;
  /** Análisis y criterios que el bloque usa; solo se muestran los de variables presentes. */
  a?: SpaceAnalysis;
  uses?: ThresholdKey[];
  children: ReactNode;
}

export function Block({ id, a, uses, children, ...module }: Props) {
  const used = (uses ?? []).flatMap((key) => {
    const threshold = a && has(a, THRESHOLD_VARIABLE[key]) ? thresholdOf(a, key) : undefined;
    return threshold ? [thresholdText(threshold)] : [];
  });
  return (
    <div id={`analysis-${id}`} tabIndex={-1} className="grid min-w-0 scroll-mt-24 rounded-card *:min-w-0">
      <Module {...module}>
        {used.length ? <p className="text-xs text-fg-3">{used.join(" · ")}</p> : null}
        {children}
      </Module>
    </div>
  );
}

export const Note = ({ children }: { children: ReactNode }) => <p className="text-sm text-fg-2">{children}</p>;

/** Desplaza hasta un bloque y le pasa el foco. */
export function goTo(section: SectionId) {
  const target = document.getElementById(`analysis-${section}`);
  target?.scrollIntoView({ block: "start" });
  target?.focus({ preventScroll: true });
}
