// Relaciones entre pares de variables: fuerza en palabras, horas pareadas y aviso de que no implican causa.
import { GitCompare } from "lucide-react";
import { t } from "../../../i18n";
import { Block, Note } from "./Block";
import { relations, strength, type Relation } from "./data";
import * as f from "./format";
import type { SpaceAnalysis } from "./types";

function verdict({ n, r }: Relation) {
  if (r === null) return t(n < 30 ? "insights.relations.few" : "insights.relations.flat");
  const word = strength(r);
  if (word === "none") return t("insights.relations.zero");
  return t("insights.relations.value", {
    strength: t(`insights.strength.${word}`),
    direction: t(r > 0 ? "insights.direction.same" : "insights.direction.opposite"),
  });
}

export function Relations({ a }: { a: SpaceAnalysis }) {
  const list = relations(a);
  return (
    <Block id="relations" icon={GitCompare} title={t("insights.relations.title")} hint={t("insights.relations.hint")}>
      {list.length ? (
        <ul className="grid gap-1 md:grid-cols-2">
          {list.map((r) => (
            <li key={`${r.x}-${r.y}`} className="rounded-control bg-sunken px-2 py-1.5">
              <p className="text-sm font-medium text-fg">
                {t("insights.relations.pair", { x: f.variable(r.x), y: f.variable(r.y) })}
              </p>
              <p className="text-sm text-fg-2">{verdict(r)}</p>
              <p className="num text-xs text-fg-3">{t("insights.relations.n", { n: r.n })}</p>
            </li>
          ))}
        </ul>
      ) : (
        <Note>{t("insights.relations.none")}</Note>
      )}
      <p className="text-xs text-fg-3">{t("insights.relations.warning")}</p>
    </Block>
  );
}
