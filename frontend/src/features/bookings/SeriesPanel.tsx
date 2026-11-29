// «Mis reservas semanales» (FE-07): la regla en palabras, la próxima fecha, cada fecha con su estado y cancelar lo que
// falta, diciendo qué fechas se conservan y por qué.
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { useSpaces } from "../../app/useSpaces";
import { t, type Key } from "../../i18n";
import { Module } from "../../routes/panel/Module";
import { usePrefs } from "../../theme/usePrefs";
import { span } from "./BookSide";
import { describeError, formatDay, formatTime, zonedInstant, zoneDate, type Message, type Tone } from "./model";
import { ConfirmInline, Notice, Tag } from "./parts";
import {
  conflictKey,
  nextOccurrence,
  useCancelSeries,
  useMySeries,
  weekdayName,
  type Occurrence,
  type Series,
  type SeriesCancelResult,
} from "./series";

const OCC: Record<Occurrence["status"], { key: Key; tone: Tone }> = {
  pending: { key: "bookings.series.occ.pending", tone: "nodata" },
  created: { key: "bookings.series.occ.created", tone: "ok" },
  conflict: { key: "bookings.series.occ.conflict", tone: "warn" },
  cancelled: { key: "bookings.series.occ.cancelled", tone: "nodata" },
};
const STATUS: Record<Series["status"], { key: Key; tone: Tone }> = {
  active: { key: "bookings.series.status.active", tone: "ok" },
  cancelled: { key: "bookings.series.status.cancelled", tone: "nodata" },
  finished: { key: "bookings.series.status.finished", tone: "nodata" },
};

function SeriesRow({ s, tz, now }: { s: Series; tz: string; now: number }) {
  const hour12 = usePrefs().hourFormat === "12h";
  const { espacios } = useSpaces();
  const cancelar = useCancelSeries();
  const [fechas, setFechas] = useState(false);
  const [confirmando, setConfirmando] = useState(false);
  const [resultado, setResultado] = useState<SeriesCancelResult | null>(null);
  const [error, setError] = useState<Message | null>(null);

  const espacio = espacios.find((e) => e.space_id === s.space_id)?.name;
  const dia = (iso: string) => formatDay(zoneDate(Date.parse(iso), tz), "short");
  const proxima = nextOccurrence(s, now);
  const regla = t("bookings.series.rule", {
    every:
      s.interval_weeks === 1
        ? t("bookings.series.every.one")
        : t("bookings.series.every.other", { n: s.interval_weeks }),
    days: s.by_weekday.map((d) => weekdayName(d, "long")).join(", "),
    time: formatTime(zonedInstant(s.first_date, s.start_time.slice(0, 5), tz), tz, hour12),
    span: span(s.duration_minutes),
  });

  return (
    <li className="flex flex-col gap-1.5 py-2 text-sm">
      <div className="flex flex-wrap items-start gap-x-3 gap-y-1">
        <div className="min-w-0 flex-1 basis-60">
          <p className="text-fg">{regla}</p>
          <p className="num text-xs text-fg-2">
            {t("bookings.series.period", {
              from: formatDay(s.first_date, "short"),
              to: formatDay(s.until_date, "short"),
            })}
            {espacio ? ` · ${espacio}` : ""}
            {proxima ? ` · ${t("bookings.series.next", { day: dia(proxima.starts_at) })}` : ""}
          </p>
        </div>
        <Tag tone={STATUS[s.status].tone}>{t(STATUS[s.status].key)}</Tag>
        <Button variant="ghost" aria-expanded={fechas} onClick={() => setFechas((v) => !v)}>
          {t(fechas ? "bookings.series.hideDates" : "bookings.series.showDates")}
        </Button>
        {s.status === "active" ? (
          <Button variant="ghost" aria-expanded={confirmando} onClick={() => setConfirmando(true)}>
            {t("bookings.series.cancel")}
          </Button>
        ) : null}
      </div>

      {fechas ? (
        <ul className="grid gap-1 datum-flash sm:grid-cols-2 xl:grid-cols-3">
          {s.occurrences.map((o) => (
            <li key={o.starts_at} className="flex items-center justify-between gap-2 rounded-inner bg-sunken px-2 py-1">
              <span className="num text-fg">{dia(o.starts_at)}</span>
              <span className="flex flex-wrap items-center justify-end gap-1">
                {o.status === "conflict" ? (
                  <span className="text-xs text-fg-2">{t(conflictKey(o.conflict_code))}</span>
                ) : null}
                <Tag tone={OCC[o.status].tone}>{t(OCC[o.status].key)}</Tag>
              </span>
            </li>
          ))}
        </ul>
      ) : null}

      {confirmando ? (
        <ConfirmInline
          id={`se-${s.series_id}`}
          title={t("bookings.series.cancelTitle")}
          body={t("bookings.series.cancelBody")}
          confirm={t("bookings.series.cancel")}
          keep={t("bookings.cancel.keep")}
          busy={cancelar.isPending}
          onKeep={() => setConfirmando(false)}
          onConfirm={() =>
            cancelar.mutate(s, {
              onSuccess: setResultado,
              onError: (e) => setError(describeError(e)),
              onSettled: () => setConfirmando(false),
            })
          }
        />
      ) : null}

      {error ? <Notice kind="error" message={error} /> : null}
      {resultado ? (
        <div className="flex flex-col gap-1">
          <Notice
            kind="ok"
            message={
              resultado.cancelled.length === 1
                ? { key: "bookings.series.cancelled.one" }
                : { key: "bookings.series.cancelled.other", params: { n: resultado.cancelled.length } }
            }
          />
          {resultado.kept.length > 0 ? (
            <div className="text-xs text-fg-2">
              <p>{t("bookings.series.kept")}</p>
              <ul className="num">
                {resultado.kept.map((k) => (
                  <li key={k.occurrence.starts_at}>
                    {t("bookings.series.line", {
                      when: dia(k.occurrence.starts_at),
                      reason: t(
                        k.reason === "past" ? "bookings.series.kept.past" : "bookings.series.kept.cancelDeadlinePassed",
                      ),
                    })}
                  </li>
                ))}
              </ul>
            </div>
          ) : null}
        </div>
      ) : null}
    </li>
  );
}

/** Solo aparece si la persona tiene series (o si no se pudieron cargar). */
export function SeriesPanel({ tz, now }: { tz: string; now: number }) {
  const series = useMySeries();
  if (series.status === "pending") return null;
  if (series.status === "success" && series.data.length === 0) return null;
  const orden = [...(series.data ?? [])].sort(
    (a, b) => Number(b.status === "active") - Number(a.status === "active") || b.first_date.localeCompare(a.first_date),
  );
  return (
    <Module title={t("bookings.series.listTitle")}>
      {series.status === "error" ? (
        <Notice
          kind="error"
          message={{ key: "bookings.series.loadError" }}
          action={
            <Button variant="ghost" onClick={() => void series.refetch()}>
              {t("state.retry")}
            </Button>
          }
        />
      ) : (
        <ul className="flex flex-col divide-y divide-border">
          {orden.map((s) => (
            <SeriesRow key={s.series_id} s={s} tz={tz} now={now} />
          ))}
        </ul>
      )}
    </Module>
  );
}
