// Filtros del tablero: espacio, prioridad, origen y «solo las mías», todos en la dirección (FE-15, FE-18).
import { SPACE_PARAM } from "../../app/useSpaces";
import type { SpaceSummary } from "../../api/endpoints";
import { Checkbox } from "../../components/ui/Checkbox";
import { t, type Key } from "../../i18n";
import { NativeSelect } from "../spaces/NativeSelect";
import type { BoardFilters } from "./api";
import { ORIGIN_KEY, ORIGINS, PRIORITIES, PRIORITY } from "./model";

export type SetParams = (changes: Record<string, string | null>) => void;

export function BoardFilterBar({
  spaces,
  slug,
  filters,
  count,
  set,
}: {
  spaces: readonly SpaceSummary[];
  slug: string;
  filters: BoardFilters;
  count: number | null;
  set: SetParams;
}) {
  const select = (param: string, label: Key, any: Key, value: string, options: [string, string][]) => (
    <label className="flex items-center gap-1.5 text-sm text-fg-2">
      {t(label)}
      <NativeSelect value={value} onChange={(e) => set({ [param]: e.target.value || null, task: null })}>
        <option value="">{t(any)}</option>
        {options.map(([v, text]) => (
          <option key={v} value={v}>
            {text}
          </option>
        ))}
      </NativeSelect>
    </label>
  );
  return (
    <div role="group" aria-label={t("board.filter.label")} className="flex flex-wrap items-center gap-(--gap)">
      {spaces.length > 1
        ? select(
            SPACE_PARAM,
            "board.filter.space",
            "board.filter.allSpaces",
            slug,
            spaces.map((e) => [e.slug, e.name]),
          )
        : null}
      {select(
        "priority",
        "board.filter.priority",
        "board.filter.any",
        filters.priority ?? "",
        PRIORITIES.map((p) => [p, t(PRIORITY[p].key)]),
      )}
      {select(
        "origin",
        "board.filter.origin",
        "board.filter.anyOrigin",
        filters.origin ?? "",
        ORIGINS.map((o) => [o, t(ORIGIN_KEY[o])]),
      )}
      <label className="flex min-h-6 items-center gap-2 text-sm text-fg">
        <Checkbox checked={filters.mine} onCheckedChange={(v) => set({ mine: v === true ? "1" : null, task: null })} />
        {t("board.filter.mine")}
      </label>
      <p className="num ml-auto text-xs text-fg-2" aria-live="polite">
        {count === null ? "" : count === 1 ? t("board.count.one") : t("board.count.other", { n: count })}
      </p>
    </div>
  );
}
