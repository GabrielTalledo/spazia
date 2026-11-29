// Filtros del inventario: espacio, tipo, búsqueda y recuento por estado que filtra al tocarlo (FE-26).
import { Search } from "lucide-react";
import type { SpaceSummary } from "../../api/endpoints";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Field, FIELD, TONE_DOT } from "../bookings/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { Asset } from "./api";
import { countByStatus, KIND_KEY, KINDS, STATUS, STATUSES, type AssetFilters } from "./model";

interface Props {
  spaces: readonly SpaceSummary[];
  slug: string;
  assets: readonly Asset[];
  filters: AssetFilters;
  onSpace: (slug: string) => void;
  onFilters: (changes: Partial<AssetFilters>) => void;
}

function StatusTiles({ assets, filters, onFilters }: Pick<Props, "assets" | "filters" | "onFilters">) {
  const count = countByStatus(assets);
  return (
    <div role="group" aria-label={t("assets.status")} className="grid grid-cols-3 gap-2">
      {STATUSES.map((s) => {
        const on = filters.status === s;
        return (
          <button
            key={s}
            type="button"
            aria-pressed={on}
            onClick={() => onFilters({ status: on ? undefined : s })}
            className={cn(
              "grid cursor-pointer content-start gap-1 rounded-card border p-2.5 text-left outline-none",
              "transition-transform duration-(--dur-fast) ease-spazia focus-visible:ring-2 focus-visible:ring-(--ring) active:scale-[0.98] motion-reduce:transition-none",
              on ? "border-accent bg-accent-soft" : "border-border bg-surface hover:bg-hover",
            )}
          >
            <span className="num text-title leading-none text-fg">{count[s]}</span>
            <span className="flex items-start gap-1 text-xs text-fg-2">
              <span
                aria-hidden="true"
                className={cn("mt-1 size-1.5 shrink-0 rounded-full", TONE_DOT[STATUS[s].tone])}
              />
              {t(STATUS[s].key)}
            </span>
          </button>
        );
      })}
    </div>
  );
}

export function AssetFilterBar({ spaces, slug, assets, filters, onSpace, onFilters }: Props) {
  return (
    <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1fr)_minmax(20rem,28rem)] lg:items-end">
      <div className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_minmax(0,1.4fr)]">
        <Field id="assets-space" label={t("assets.space")}>
          <NativeSelect id="assets-space" value={slug} onChange={(e) => onSpace(e.target.value)}>
            {spaces.map((s) => (
              <option key={s.space_id} value={s.slug}>
                {s.name}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <Field id="assets-kind" label={t("assets.kind")}>
          <NativeSelect
            id="assets-kind"
            value={filters.kind ?? ""}
            onChange={(e) => onFilters({ kind: KINDS.find((k) => k === e.target.value) })}
          >
            <option value="">{t("assets.all")}</option>
            {KINDS.map((k) => (
              <option key={k} value={k}>
                {t(KIND_KEY[k])}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <Field id="assets-search" label={t("assets.search")}>
          <span className="relative grid">
            <Search
              size={16}
              aria-hidden="true"
              className="pointer-events-none absolute top-1/2 left-2.5 -translate-y-1/2 text-fg-3"
            />
            <input
              id="assets-search"
              type="search"
              className={cn(FIELD, "w-full pl-8")}
              autoComplete="off"
              value={filters.text}
              onChange={(e) => onFilters({ text: e.target.value })}
            />
          </span>
        </Field>
      </div>
      <StatusTiles assets={assets} filters={filters} onFilters={onFilters} />
    </div>
  );
}
