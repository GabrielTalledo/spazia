// Resumen del periodo que nombra el calendario: cuántas actividades hay de cada tipo de la leyenda y las reservas y los
// cierres que aún vienen (los eventos ya figuran en «Próximos eventos»). Solo usa los datos que la rejilla ya consultó.
// Base: QuotaCard del MVP (tarjeta compacta de cifras junto al calendario) y la leyenda del propio calendario.
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../../routes/panel/Module";
import { formatDay, zoneDate } from "../bookings/model";
import { summarize, type CalendarView, type CalItem } from "./calendar";
import { itemTitle, KIND_META, KINDS } from "./kinds";
import { rangeLabel } from "./schedule";

interface Props {
  view: CalendarView;
  items: CalItem[];
  period: { from: string; to: string };
  status: "pending" | "error" | "success";
  tz: string;
  hour12: boolean;
  now: number;
  onOpenDay: (date: string) => void;
  compact: boolean;
  className?: string;
}

const LIMIT = 3;
// En ventanas anchas pero bajas, con una lista de eventos larga, cada fila va en una línea para dejarle sitio.
const UNA_LINEA = "xl:[@media(max-height:56rem)]:flex xl:[@media(max-height:56rem)]:flex-wrap";

export function PeriodSummary(p: Props) {
  // El error ya lo explica el calendario, con su reintento.
  if (p.status === "error") return null;
  const { counts, coming } = summarize(p.items, p.period, p.now);
  const resto = coming.length - LIMIT;

  return (
    <Module title={t(`events.summary.title.${p.view}`)} className={p.className}>
      {p.status === "pending" ? (
        <Skeleton className="h-32" />
      ) : (
        <>
          <ul aria-label={t("events.summary.counts")} className="grid grid-cols-2 gap-1">
            {KINDS.map((k) => (
              <li key={k} className="flex min-w-0 items-center gap-1.5 rounded-inner bg-sunken px-2 py-1">
                <span aria-hidden="true" className={cn("size-2 shrink-0 rounded-full", KIND_META[k].dot)} />
                <span key={counts[k]} className="num datum-flash text-lg font-semibold text-fg">
                  {counts[k]}
                </span>{" "}
                <span className="min-w-0 text-xs leading-tight text-fg-2">
                  {t(`events.summary.${k}.${counts[k] === 1 ? "one" : "other"}`)}
                </span>
              </li>
            ))}
          </ul>
          <h3 className="text-xs font-medium text-fg-2">{t("events.summary.coming")}</h3>
          {coming.length === 0 ? (
            <p className="text-sm text-fg-2">{t("events.summary.comingNone")}</p>
          ) : (
            <ul className="flex flex-col divide-y divide-border">
              {coming.slice(0, LIMIT).map((i) => {
                // Un cierre que ya empezó se abre en el día de hoy, no en el de su inicio.
                const dia = zoneDate(Math.max(i.fromMs, p.now), p.tz);
                const Icono = KIND_META[i.kind].icon;
                return (
                  <li key={i.key}>
                    <button
                      type="button"
                      onClick={() => p.onOpenDay(dia)}
                      className="flex w-full items-start gap-2 rounded-inner px-1 py-1 text-left transition-transform duration-(--dur-fast) ease-spazia hover:bg-hover motion-safe:active:scale-[0.99]"
                    >
                      <Icono size={14} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-2" />
                      <span
                        className={cn("min-w-0 flex-1 items-baseline justify-between gap-x-2", p.compact && UNA_LINEA)}
                      >
                        <span className="block truncate text-sm text-fg">{itemTitle(i)}</span>
                        <span className="num block text-xs text-fg-2">
                          {`${formatDay(dia, "short")} · ${rangeLabel(i.fromMs, i.toMs, p.tz, p.hour12)}`}
                        </span>
                      </span>
                    </button>
                  </li>
                );
              })}
            </ul>
          )}
          {resto > 0 ? (
            <p className="text-xs text-fg-2">
              {t(resto === 1 ? "events.summary.more.one" : "events.summary.more.other", { n: resto })}
            </p>
          ) : null}
        </>
      )}
    </Module>
  );
}
