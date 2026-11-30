// Resumen de la bandeja bajo la lista: conteo por estado y categoría, llegadas por día y momento de los reportes (FE-20, FE-96).
// Base: las barras de `Resumen` y de las estadísticas del prototipo, recreadas sin su librería de gráficos.
import { useState } from "react";
import { BarList } from "../../charts/BarList";
import { t, type Key } from "../../i18n";
import { Box } from "../comms/parts";
import { formatDay } from "../tasks/format";
import type { Incident } from "./api";
import { CATEGORIES, CATEGORY_KEY, INCIDENT_STATUSES, STATUS } from "./model";
import { byDayPart, byWeekday, countBy, dailyCounts, scaleMax } from "./summary";

const DAYS = 14;

function Bars({ titleKey, rows }: { titleKey: Key; rows: { key: string; label: string; count: number }[] }) {
  const top = Math.max(...rows.map((r) => r.count));
  return (
    <div className="grid content-start gap-1.5">
      <h3 className="text-xs font-medium text-fg-2">{t(titleKey)}</h3>
      <BarList
        ariaLabel={t(titleKey)}
        items={rows.map((r) => ({
          key: r.key,
          label: r.label,
          value: r.count,
          display: String(r.count),
          highlight: top > 0 && r.count === top,
        }))}
      />
    </div>
  );
}

/** Rótulo honesto de lo que se está contando: todo, lo filtrado o solo lo cargado de una lista paginada. */
function scopeText(count: number, more: boolean, filtered: boolean) {
  if (more) return t("incident.summary.loaded", { count });
  if (filtered) return t(count === 1 ? "incident.summary.filteredOne" : "incident.summary.filtered", { count });
  return t(count === 1 ? "incident.summary.totalOne" : "incident.summary.total", { count });
}

export function IncidentSummary({ items, more, filtered }: { items: Incident[]; more: boolean; filtered: boolean }) {
  return (
    <Box
      title={t("incident.summary.title")}
      aside={<span className="num text-xs text-fg-2">{scopeText(items.length, more, filtered)}</span>}
    >
      <div className="grid gap-x-6 gap-y-3 md:grid-cols-2">
        <Bars
          titleKey="incident.summary.byStatus"
          rows={countBy(items, INCIDENT_STATUSES, (i) => i.status).map((r) => ({ ...r, label: t(STATUS[r.key].key) }))}
        />
        <Bars
          titleKey="incident.summary.byCategory"
          rows={countBy(items, CATEGORIES, (i) => i.category).map((r) => ({ ...r, label: t(CATEGORY_KEY[r.key]) }))}
        />
      </div>
    </Box>
  );
}

function dayLabel(day: string, count: number) {
  const params = { day: formatDay(day), count };
  return t(count === 1 ? "incident.daily.itemOne" : "incident.daily.item", params);
}

function Column({ day, count, max }: { day: string; count: number; max: number }) {
  const label = dayLabel(day, count);
  return (
    <li title={label} className="group flex min-w-0 flex-1 flex-col items-center gap-1">
      <span className="sr-only">{label}</span>
      <span
        aria-hidden="true"
        className="relative h-32 w-full max-w-10 transition-colors duration-(--dur-fast) group-hover:bg-hover"
      >
        <span
          className="absolute inset-0 origin-bottom rounded-t-chip bg-(--series-1) transition-transform duration-(--dur-fast) ease-spazia motion-reduce:transition-none"
          style={{ transform: `scaleY(${count / max})` }}
        />
        {count ? (
          <span
            className="num absolute inset-x-0 text-center text-xs text-fg"
            style={{ bottom: `${(count / max) * 100}%` }}
          >
            {count}
          </span>
        ) : null}
      </span>
      <span aria-hidden="true" className="num text-xs text-fg-2">
        {day.slice(8)}
      </span>
    </li>
  );
}

/** Marcas del eje, de arriba abajo; la última es la línea base. */
function Axis({ max }: { max: number }) {
  return (
    <div aria-hidden="true" className="relative h-32 w-5 shrink-0">
      {[max, max / 2, 0].map((mark) => (
        <span
          key={mark}
          className="num absolute right-0 translate-y-1/2 text-xs leading-none text-fg-2"
          style={{ bottom: `${(mark / max) * 100}%` }}
        >
          {mark}
        </span>
      ))}
    </div>
  );
}

export function DailyReports({ items, more }: { items: Incident[]; more: boolean }) {
  const [now] = useState(() => Date.now());
  const days = dailyCounts(items, now, DAYS);
  const max = scaleMax(days.map((d) => d.count));
  const total = days.reduce((sum, d) => sum + d.count, 0);
  const period = t("incident.daily.period", { from: formatDay(days[0]!.day), to: formatDay(days[DAYS - 1]!.day) });
  return (
    <Box title={t("incident.daily.title")} aside={<span className="num text-xs text-fg-2">{period}</span>}>
      <div className="flex gap-2 pt-4">
        <Axis max={max} />
        <div className="relative min-w-0 flex-1">
          <div aria-hidden="true" className="pointer-events-none absolute inset-x-0 top-0 h-32">
            <span className="absolute inset-x-0 top-0 border-t border-border" />
            <span className="absolute inset-x-0 top-1/2 border-t border-border" />
            <span className="absolute inset-x-0 bottom-0 border-t border-border-strong" />
          </div>
          <ol aria-label={t("incident.daily.title")} className="relative flex gap-1">
            {days.map((d) => (
              <Column key={d.day} day={d.day} count={d.count} max={max} />
            ))}
          </ol>
        </div>
      </div>
      <p className="num text-xs text-fg-2">
        {total === 0
          ? t("incident.daily.none")
          : t(total === 1 ? "incident.daily.totalOne" : "incident.daily.total", { count: total })}
        {more ? ` ${t("incident.daily.partial")}` : null}
      </p>
    </Box>
  );
}

/** Día de la semana y tramo en que llegan los reportes, para saber cuándo conviene revisar el espacio. */
export function ReportTimes({ items }: { items: Incident[] }) {
  return (
    <Box title={t("incident.when.title")}>
      <div className="grid gap-x-6 gap-y-3 md:grid-cols-2">
        <Bars
          titleKey="incident.when.byWeekday"
          rows={byWeekday(items).map((r) => ({ ...r, label: t(`incident.weekday.${r.key}`) }))}
        />
        <Bars
          titleKey="incident.when.byPart"
          rows={byDayPart(items).map((r) => ({ ...r, label: t(`incident.part.${r.key}`) }))}
        />
      </div>
    </Box>
  );
}
