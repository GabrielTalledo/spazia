// Resumen del periodo: una cifra por tarjeta, con fecha, hora, cambio frente al periodo anterior y salto al detalle.
import { Gauge } from "lucide-react";
import { t, type Key } from "../../../i18n";
import { Block, goTo, Note } from "./Block";
import * as f from "./format";
import { summary, type Card } from "./summary";
import type { SpaceAnalysis } from "./types";

function change(card: Card, compare: boolean) {
  if (!compare) return null;
  if (card.delta === null) return t("insights.summary.noPrevious");
  const size = Math.abs(card.delta);
  const text = card.kind === "minutes" ? f.duration(size) : f.amount(size, card.variable);
  if (Math.round(size * 10) === 0) return t("insights.summary.same");
  return t(card.delta > 0 ? "insights.summary.up" : "insights.summary.down", { value: text });
}

function value(card: Card) {
  if (card.value === null) return t("insights.noData");
  return card.kind === "minutes" ? f.duration(card.value) : f.amount(card.value, card.variable);
}

export function SummaryCards({
  a,
  previous,
  compare,
}: {
  a: SpaceAnalysis;
  previous?: SpaceAnalysis;
  compare: boolean;
}) {
  const cards = summary(a, compare ? previous : undefined);
  return (
    <Block id="summary" icon={Gauge} title={t("insights.summary.title")} a={a} uses={["uv", "heat_index", "humidity"]}>
      {cards.length ? (
        <ul className="grid grid-cols-[repeat(auto-fill,minmax(10.5rem,1fr))] gap-2">
          {cards.map((card) => (
            <li key={card.id} className="min-w-0">
              <button
                type="button"
                onClick={() => goTo(card.section)}
                className="motion-fade flex h-full w-full flex-col items-start gap-0.5 rounded-control border border-border bg-sunken p-2 text-left hover:bg-hover"
              >
                <span className="text-xs text-fg-2">{t(`insights.summary.${card.id}` as Key)}</span>
                <span className="num text-xl font-semibold text-fg">{value(card)}</span>
                <span className="num text-xs text-fg-2">
                  {card.date && card.at
                    ? t("insights.summary.at", { date: f.day(card.date), time: f.clock(card.at, a.timezone) })
                    : t("insights.summary.days", { n: card.days })}
                </span>
                <span className="num text-xs text-fg-3">{change(card, compare)}</span>
                <span className="sr-only">{t("insights.summary.see")}</span>
              </button>
            </li>
          ))}
        </ul>
      ) : (
        <Note>{t("insights.noneSelected")}</Note>
      )}
      {a.variables.some((v) => v.code === "temperature") ? (
        <p className="text-xs text-fg-3">{t("insights.summary.partial")}</p>
      ) : null}
    </Block>
  );
}
