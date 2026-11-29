// «Repetir cada semana» (FE-07): días, frecuencia y fecha final de la serie, y su resultado fecha por fecha. La franja
// elegida fija la hora y la duración; el servidor decide cada fecha y los conflictos se muestran, no se ocultan.
import { CalendarCheck, CalendarClock } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { ConflictBanner } from "./ConflictBanner";
import { addDays, describeError, formatDay, wallTime, zoneDate, type Message } from "./model";
import { FIELD, Field, Notice } from "./parts";
import {
  isoWeekday,
  MAX_SPAN_DAYS,
  occurrenceDates,
  useCreateSeries,
  validateSeries,
  weekdayName,
  type SeriesResult,
} from "./series";

interface Props {
  spaceId: string;
  day: string;
  tz: string;
  startsAt: string;
  minutes: number;
  party: number;
  partyInvalid: boolean;
  onResult: (r: SeriesResult) => void;
  onClear: () => void;
}

const DIAS = [1, 2, 3, 4, 5, 6, 7];

export function SeriesForm(p: Props) {
  const [dias, setDias] = useState<number[]>(() => [isoWeekday(p.day)]);
  const [cada, setCada] = useState(1);
  const [hasta, setHasta] = useState(() => addDays(p.day, 28));
  const [error, setError] = useState<Message | null>(null);
  const crear = useCreateSeries(p.spaceId);

  const problema = validateSeries(dias, cada, p.day, hasta);
  const total = problema ? 0 : occurrenceDates(dias, cada, p.day, hasta).length;

  const alternar = (d: number) => {
    setError(null);
    setDias((l) => (l.includes(d) ? l.filter((x) => x !== d) : [...l, d].sort((a, b) => a - b)));
  };
  const enviar = () =>
    crear.mutate(
      {
        by_weekday: dias,
        interval_weeks: cada,
        start_time: wallTime(p.startsAt, p.tz),
        duration_minutes: p.minutes,
        first_date: p.day,
        until_date: hasta,
        party_size: p.party,
      },
      { onSuccess: p.onResult, onError: (e) => setError(describeError(e)) },
    );

  return (
    <div className="flex flex-col gap-3 datum-flash">
      <fieldset className="flex flex-col gap-1">
        <legend className="mb-1 text-sm font-medium text-fg">{t("bookings.series.weekdays")}</legend>
        <div className="flex flex-wrap gap-1">
          {DIAS.map((d) => (
            <label
              key={d}
              className="cursor-pointer rounded-control border border-border-strong bg-surface px-2 py-1 text-sm text-fg capitalize transition-colors duration-(--dur-fast) has-checked:border-accent has-checked:bg-accent has-checked:text-on-accent has-focus-visible:outline-2 has-focus-visible:outline-focus hover:bg-hover"
            >
              <input type="checkbox" className="sr-only" checked={dias.includes(d)} onChange={() => alternar(d)} />
              {weekdayName(d)}
            </label>
          ))}
        </div>
      </fieldset>
      <div className="flex flex-wrap gap-3">
        <Field id="se-every" label={t("bookings.series.interval")}>
          <select id="se-every" value={cada} onChange={(e) => setCada(Number(e.target.value))} className={FIELD}>
            {[1, 2, 3, 4].map((n) => (
              <option key={n} value={n}>
                {n === 1 ? t("bookings.series.every.one") : t("bookings.series.every.other", { n })}
              </option>
            ))}
          </select>
        </Field>
        <Field id="se-until" label={t("bookings.series.until")}>
          <input
            id="se-until"
            type="date"
            min={p.day}
            max={addDays(p.day, MAX_SPAN_DAYS)}
            value={hasta}
            onChange={(e) => setHasta(e.target.value)}
            aria-invalid={problema?.key === "bookings.series.untilRange" || undefined}
            className={cn(FIELD, "num")}
          />
        </Field>
      </div>
      <p className={cn("text-sm", problema ? "text-critical-fg" : "text-fg-2")} role="status">
        {problema
          ? t(problema.key, problema.params)
          : total === 1
            ? t("bookings.series.estimate.one")
            : t("bookings.series.estimate.other", { n: total })}
      </p>
      {error ? <Notice kind="error" message={error} /> : null}
      <div className="flex flex-wrap gap-2">
        <Button disabled={crear.isPending || problema !== null || p.partyInvalid} onClick={enviar}>
          <CalendarCheck size={14} aria-hidden="true" />
          {crear.isPending ? t("bookings.series.submitting") : t("bookings.series.submit")}
        </Button>
        <Button variant="ghost" onClick={p.onClear}>
          {t("bookings.summary.clear")}
        </Button>
      </div>
    </div>
  );
}

export function SeriesOutcome({
  result,
  tz,
  hour12,
  onDone,
  onMine,
}: {
  result: SeriesResult;
  tz: string;
  hour12: boolean;
  onDone: () => void;
  onMine: () => void;
}) {
  const hechas = result.created.length;
  const pendientes = result.pending.length;
  return (
    <div className="flex flex-col gap-2 datum-flash">
      <h3 className="text-sm font-semibold text-fg">{t("bookings.series.resultTitle")}</h3>
      <Notice
        kind="ok"
        message={
          hechas === 0
            ? { key: "bookings.series.createdNone" }
            : hechas === 1
              ? { key: "bookings.series.created.one" }
              : { key: "bookings.series.created.other", params: { n: hechas } }
        }
      />
      {hechas > 0 ? (
        <ul className="flex flex-wrap gap-1">
          {result.created.map((o) => (
            <li key={o.starts_at} className="num rounded-chip bg-sunken px-1.5 py-0.5 text-xs text-fg-2">
              {formatDay(zoneDate(Date.parse(o.starts_at), tz), "short")}
            </li>
          ))}
        </ul>
      ) : null}
      {pendientes > 0 ? (
        <div className="flex gap-2 rounded-control bg-sunken p-2 text-sm text-fg-2">
          <CalendarClock size={14} aria-hidden="true" className="mt-0.5 shrink-0" />
          <p>
            <span className="font-medium text-fg">
              {pendientes === 1
                ? t("bookings.series.pending.one")
                : t("bookings.series.pending.other", { n: pendientes })}
            </span>{" "}
            {t("bookings.series.pendingHint")}
          </p>
        </div>
      ) : null}
      <ConflictBanner items={result.conflicts} tz={tz} hour12={hour12} />
      <div className="flex flex-wrap gap-2">
        <Button onClick={onMine}>{t("bookings.done.mine")}</Button>
        <Button variant="outline" onClick={onDone}>
          {t("bookings.series.done")}
        </Button>
      </div>
    </div>
  );
}
