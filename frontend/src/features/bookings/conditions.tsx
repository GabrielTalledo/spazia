// Condiciones por variable al reservar (CAMBIO-021, FE-01): valores de «Ahora», selector de qué ver en cada franja
// y horarios sugeridos del día. El color nunca va solo: cada nivel lleva su palabra.
import { t, type Key } from "../../i18n";
import { Skeleton } from "../../components/ui/Skeleton";
import { cn } from "../../lib/cn";
import { Module } from "../../routes/panel/Module";
import { formatNumber } from "../../routes/panel/lib/format";
import type { ConditionCode, CurrentCondition, HumidityCategory, SeverityLevel, Slot, VariableCondition } from "./api";
import { LEVEL_TONE, type Suggestion, type SuggestionKind } from "./model";
import { Tag } from "./parts";

const NAME: Record<ConditionCode, Key> = {
  uv_index: "bookings.var.uv",
  temperature: "bookings.var.temperature",
  relative_humidity: "bookings.var.humidity",
};
const VALUE: Record<ConditionCode, Key> = {
  uv_index: "bookings.var.uv.value",
  temperature: "bookings.var.temperature.value",
  relative_humidity: "bookings.var.humidity.value",
};
const LEVEL_WORD: Record<SeverityLevel, Key> = {
  low: "bookings.var.level.low",
  moderate: "bookings.var.level.moderate",
  high: "bookings.var.level.high",
  very_high: "bookings.var.level.veryHigh",
  extreme: "bookings.var.level.extreme",
};
const HUMIDITY: Record<HumidityCategory, Key> = {
  dry: "bookings.var.humidity.dry",
  comfortable: "bookings.var.humidity.comfortable",
  humid: "bookings.var.humidity.humid",
};

const valueText = (code: ConditionCode, value: number) =>
  t(VALUE[code], { v: formatNumber(value, code === "relative_humidity" ? 0 : 1) });

/** Palabra del nivel: la humedad dice su categoría; el UV, el riesgo; la temperatura, el calor. */
function levelText(code: ConditionCode, level: SeverityLevel | null, category: HumidityCategory | null) {
  if (code === "relative_humidity") return category ? t(HUMIDITY[category]) : null;
  if (!level) return null;
  const key = code === "uv_index" ? "bookings.var.uv.level" : "bookings.var.temperature.level";
  return t(key, { level: t(LEVEL_WORD[level]) });
}

/** Valor esperado de una variable en una franja; sin historial suficiente lo dice. */
export function VariableTag({ code, condition }: { code: ConditionCode; condition: VariableCondition | undefined }) {
  const clase = "self-start whitespace-normal";
  if (!condition || condition.value === null)
    return (
      <Tag tone="nodata" className={clase}>
        {t("bookings.var.missing", { name: t(NAME[code]) })}
      </Tag>
    );
  const valor = valueText(code, condition.value);
  const nivel = levelText(code, condition.level, condition.category);
  return (
    <Tag tone={condition.level ? LEVEL_TONE[condition.level] : "nodata"} className={clase}>
      {code === "relative_humidity" ? t("bookings.var.humidity.short", { v: valor }) : valor}
      {nivel ? ` · ${nivel}` : null}
    </Tag>
  );
}

/** Valor vigente de cada variable con la hora de su medición; vencido nunca muestra una cifra. */
export function NowBlock({ current, hora }: { current: CurrentCondition[]; hora: (iso: string) => string }) {
  return (
    <Module title={t("bookings.now.title")}>
      <dl className="grid grid-cols-2 gap-2 sm:grid-cols-3">
        {current.map((c) => {
          const nivel = levelText(c.variable, c.level, c.category);
          return (
            <div key={c.variable} className="flex min-w-0 flex-col gap-0.5 rounded-inner bg-sunken p-2">
              <dt className="text-xs text-fg-2">{t(NAME[c.variable])}</dt>
              {c.value === null ? (
                <dd className="text-sm text-fg-2">{t("bookings.now.stale")}</dd>
              ) : (
                <>
                  <dd className="num text-title text-fg">{valueText(c.variable, c.value)}</dd>
                  {nivel ? (
                    <dd>
                      <Tag tone={c.level ? LEVEL_TONE[c.level] : "nodata"} className="whitespace-normal">
                        {nivel}
                      </Tag>
                    </dd>
                  ) : null}
                  {c.ts ? (
                    <dd className="text-xs text-fg-3">{t("bookings.now.measured", { time: hora(c.ts) })}</dd>
                  ) : null}
                </>
              )}
            </div>
          );
        })}
      </dl>
    </Module>
  );
}

/** «Conjunto» por omisión; o una o varias variables. Sin ninguna marcada vuelve al conjunto. */
export function VariableFilter({
  codes,
  selected,
  onChange,
}: {
  codes: ConditionCode[];
  selected: ConditionCode[];
  onChange: (codes: ConditionCode[]) => void;
}) {
  const boton = (activo: boolean) =>
    cn(
      "min-h-(--control-h) rounded-control border px-2.5 text-sm transition-colors duration-(--dur-fast)",
      activo ? "border-accent bg-accent text-on-accent" : "border-border-strong bg-surface text-fg hover:bg-hover",
    );
  return (
    <div role="group" aria-label={t("bookings.filter.label")} className="flex flex-wrap gap-1.5">
      <button
        type="button"
        aria-pressed={selected.length === 0}
        onClick={() => onChange([])}
        className={boton(selected.length === 0)}
      >
        {t("bookings.filter.all")}
      </button>
      {codes.map((code) => {
        const activo = selected.includes(code);
        return (
          <button
            key={code}
            type="button"
            aria-pressed={activo}
            onClick={() => onChange(codes.filter((c) => (c === code ? !activo : selected.includes(c))))}
            className={boton(activo)}
          >
            {t(NAME[code])}
          </button>
        );
      })}
    </div>
  );
}

const KIND: Record<SuggestionKind, { key: Key; code: ConditionCode | null }> = {
  uv: { key: "bookings.best.uv", code: "uv_index" },
  temperature: { key: "bookings.best.temperature", code: "temperature" },
  combined: { key: "bookings.best.combined", code: null },
};
const COMBINED_WORD: Record<SeverityLevel, Key> = {
  low: "bookings.level.low",
  moderate: "bookings.level.moderate",
  high: "bookings.level.high",
  very_high: "bookings.level.veryHigh",
  extreme: "bookings.level.extreme",
};

/** Tarjetas de horarios sugeridos del día elegido; tocar una selecciona la franja. */
export function SuggestedSlots({
  slots,
  suggestions,
  selected,
  hora,
  onPick,
}: {
  slots: Slot[];
  suggestions: Suggestion[];
  selected: number | null;
  hora: (iso: string) => string;
  onPick: (i: number) => void;
}) {
  const base = "flex min-h-20 w-full flex-col items-start gap-0.5 rounded-inner border p-2 text-left";
  return (
    <Module title={t("bookings.best.title")}>
      {suggestions.length === 0 ? (
        <p className="text-sm text-fg-2">{t("bookings.best.none")}</p>
      ) : (
        <ul className="grid gap-2 sm:grid-cols-3">
          {suggestions.map((s) => {
            const { key, code } = KIND[s.kind];
            if (s.index === null)
              return (
                <li key={s.kind} className={cn(base, "border-dashed border-border bg-sunken")}>
                  <span className="text-xs text-fg-2">{t(key)}</span>
                  <span className="text-sm text-fg-2">{t("bookings.best.missing")}</span>
                </li>
              );
            const desde = slots[s.index];
            const hasta = slots[s.index + s.count - 1];
            const condicion =
              code && s.value !== null
                ? [valueText(code, s.value), levelText(code, s.level, null)].filter(Boolean).join(" · ")
                : s.level
                  ? `${t("bookings.condition.title")}: ${t(COMBINED_WORD[s.level])}`
                  : null;
            return (
              <li key={s.kind} className="flex">
                <button
                  type="button"
                  aria-pressed={selected === s.index}
                  onClick={() => onPick(s.index as number)}
                  className={cn(
                    base,
                    "transition-colors duration-(--dur-fast)",
                    selected === s.index
                      ? "border-accent bg-accent-soft"
                      : "border-border-strong bg-surface hover:bg-hover",
                  )}
                >
                  <span className="text-xs text-fg-2">{t(key)}</span>
                  <span className="num text-sm font-semibold text-fg">
                    {t("bookings.summary.range", { from: hora(desde.starts_at), to: hora(hasta.ends_at) })}
                  </span>
                  {condicion ? (
                    <Tag tone={s.level ? LEVEL_TONE[s.level] : "nodata"} className="whitespace-normal">
                      {condicion}
                    </Tag>
                  ) : null}
                </button>
              </li>
            );
          })}
        </ul>
      )}
      <p className="text-xs text-fg-3">{t("bookings.best.note")}</p>
    </Module>
  );
}

/** Hueco de «Ahora» y de las sugerencias mientras carga la disponibilidad. */
export function ConditionsSkeleton() {
  return (
    <div aria-hidden="true" className="flex flex-col gap-(--gap)">
      <Skeleton className="h-32 rounded-card" />
      <Skeleton className="h-40 rounded-card" />
    </div>
  );
}
