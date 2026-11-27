// Patrones de una condición (FE-76): perfil por hora con banda P10–P90, mapa de calor día × hora, día de la semana y
// semana; resolución automática o pedida (el servidor la eleva si superaría 500 puntos, RNF-05) y aviso de datos
// insuficientes con los días que hay y los que hacen falta (NE-07). Base: PerfilHorario y MapaCalor del MVP.
import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { listVariables } from "../../api/endpoints";
import { catalogClass } from "../../api/queries";
import { BandChart } from "../../charts/BandChart";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { Heatmap } from "../../charts/Heatmap";
import { t, type Key } from "../../i18n";
import { formatNumber, variableName } from "../../routes/panel/lib/format";
import { Module } from "../../routes/panel/Module";
import type { Granularity, Pattern, PatternCell, PatternKind, Range } from "./api";
import { usePattern } from "./hooks";
import { granularityKey, heatMatrix, hourLabel, intensity } from "./model";
import { Callout, Empty, FIELD, LoadError, RowsSkeleton, Segmented } from "./parts";

const KINDS: { value: PatternKind; key: Key }[] = [
  { value: "hourly_profile", key: "stats.pat.kind.hourly" },
  { value: "day_hour", key: "stats.pat.kind.dayHour" },
  { value: "weekday", key: "stats.pat.kind.weekday" },
  { value: "week", key: "stats.pat.kind.week" },
];
const WD = (n: number) => t(`stats.wd.${n}` as Key);
const WEEKDAY = (n: number) => t(`stats.weekday.${n}` as Key);
const SEMANA = new Intl.DateTimeFormat("es-PE", { day: "numeric", month: "short", timeZone: "UTC" });

const nombre = (codigo: string) => (codigo === "occupancy" ? t("stats.var.occupancy") : variableName(codigo));

/** Etiqueta de la categoría de una celda según el tipo de patrón. */
function etiqueta(kind: PatternKind, c: PatternCell): string {
  if (kind === "weekday") return c.weekday ? WD(c.weekday) : "";
  if (kind === "week") return c.week_start ? SEMANA.format(Date.parse(`${c.week_start.slice(0, 10)}T12:00:00Z`)) : "";
  return c.hour === undefined ? "" : hourLabel(c.hour);
}
const orden = (kind: PatternKind) => (a: PatternCell, b: PatternCell) =>
  kind === "weekday"
    ? (a.weekday ?? 0) - (b.weekday ?? 0)
    : kind === "week"
      ? (a.week_start ?? "").localeCompare(b.week_start ?? "")
      : (a.hour ?? 0) - (b.hour ?? 0);

export function PatternsTab({ spaceId, range, limited }: { spaceId: string; range: Range; limited: boolean }) {
  const vars = useQuery({
    queryKey: ["stats", "variables", spaceId],
    queryFn: ({ signal }) => listVariables(spaceId, { signal }),
    ...catalogClass,
  });
  const opciones = [
    ...(vars.data ?? []).filter((v) => v.enabled).map((v) => ({ code: v.code, unit: v.unit ?? null })),
    { code: "occupancy", unit: null },
  ].filter((v, i, a) => a.findIndex((x) => x.code === v.code) === i);
  const [variable, setVariable] = useState("");
  const [kind, setKind] = useState<PatternKind>("hourly_profile");
  const [gran, setGran] = useState<Granularity | "auto">("auto");
  const actual = opciones.find((o) => o.code === variable) ?? opciones[0];
  const q = usePattern(
    spaceId,
    actual?.code ?? "",
    limited ? "hourly_profile" : kind,
    gran === "auto" ? null : gran,
    range,
  );

  if (vars.status === "pending") return <RowsSkeleton rows={6} />;
  if (vars.status === "error") return <LoadError onRetry={() => void vars.refetch()} />;
  if (!actual) return <Empty title={t("stats.pat.noVariables")} />;

  return (
    <div className="flex flex-col gap-(--gap)">
      <div className="flex flex-wrap items-end gap-x-4 gap-y-2">
        <label className="flex flex-col gap-1 text-xs font-medium text-fg-2">
          {t("stats.pat.variable")}
          <select value={actual.code} onChange={(e) => setVariable(e.target.value)} className={FIELD}>
            {opciones.map((o) => (
              <option key={o.code} value={o.code}>
                {nombre(o.code)}
              </option>
            ))}
          </select>
        </label>
        {limited ? null : (
          <>
            <div className="flex flex-col gap-1">
              <span className="text-xs font-medium text-fg-2">{t("stats.pat.kind")}</span>
              <Segmented
                label={t("stats.pat.kind")}
                value={kind}
                onChange={setKind}
                options={KINDS.map((k) => ({ value: k.value, label: t(k.key) }))}
              />
            </div>
            <label className="flex flex-col gap-1 text-xs font-medium text-fg-2">
              {t("stats.pat.granularity")}
              <select value={gran} onChange={(e) => setGran(e.target.value as Granularity | "auto")} className={FIELD}>
                <option value="auto">{t("stats.pat.auto")}</option>
                <option value="minute">{t("stats.gran.minute")}</option>
                <option value="hour">{t("stats.gran.hour")}</option>
                <option value="day">{t("stats.gran.day")}</option>
              </select>
            </label>
          </>
        )}
      </div>
      <PatternBody q={q} name={nombre(actual.code)} unit={actual.unit} />
    </div>
  );
}

function PatternBody({ q, name, unit }: { q: ReturnType<typeof usePattern>; name: string; unit: string | null }) {
  if (q.status === "pending") return <RowsSkeleton rows={7} />;
  if (q.status === "error") return <LoadError onRetry={() => void q.refetch()} />;
  const p: Pattern = q.data;
  const g = granularityKey(p.granularity);
  const fmt = (v: number) => `${formatNumber(v, 1)}${unit ? ` ${unit}` : ""}`;
  const celdas = [...p.cells].sort(orden(p.kind));
  const conDato = celdas.some((c) => c.p50 !== null);
  const titulo = t(KINDS.find((k) => k.value === p.kind)?.key ?? "stats.pat.kind.hourly");

  return (
    <Module
      title={`${name} · ${titulo}`}
      actions={
        <span className="num text-xs text-fg-2">
          {t("stats.pat.days", { n: p.days_with_data })}
          {g ? ` · ${t("stats.pat.effective", { g: t(g) })}` : ""}
        </span>
      }
    >
      {!p.sufficient ? (
        <Callout kind="warn">{t("stats.pat.insufficient", { have: p.days_with_data, need: p.min_days })}</Callout>
      ) : null}
      {!conDato ? (
        <Empty />
      ) : p.kind === "day_hour" ? (
        <DayHour cells={celdas} name={name} fmt={fmt} />
      ) : (
        <>
          <BandChart
            ariaLabel={t("stats.pat.bandAria", { name })}
            formatValue={fmt}
            points={celdas.map((c) => ({ label: etiqueta(p.kind, c), p10: c.p10, p50: c.p50, p90: c.p90 }))}
          />
          <p className="flex flex-wrap gap-3 text-xs text-fg-2" aria-hidden="true">
            <span className="flex items-center gap-1">
              <span className="h-0.5 w-4 bg-(--series-1)" />
              {t("stats.pat.median")}
            </span>
            <span className="flex items-center gap-1">
              <span className="h-2.5 w-4 rounded-[2px] bg-(--series-1) opacity-20" />
              {t("stats.pat.band")}
            </span>
          </p>
        </>
      )}
      {conDato ? (
        <ChartDataTable
          caption={t("stats.pat.bandAria", { name })}
          rows={celdas.map((c) => ({
            cat:
              p.kind === "day_hour"
                ? `${c.weekday ? WD(c.weekday) : ""} ${hourLabel(c.hour ?? 0)}`
                : etiqueta(p.kind, c),
            p10: c.p10,
            p50: c.p50,
            p90: c.p90,
            n: c.n,
          }))}
          columns={[
            {
              key: "cat",
              label: t(
                p.kind === "week"
                  ? "stats.pat.colWeek"
                  : p.kind === "weekday"
                    ? "stats.pat.colWeekday"
                    : "stats.pat.colHour",
              ),
            },
            { key: "p10", label: t("stats.pat.p10"), format: (v) => (v === null ? t("stats.noData") : fmt(Number(v))) },
            {
              key: "p50",
              label: t("stats.pat.median"),
              format: (v) => (v === null ? t("stats.noData") : fmt(Number(v))),
            },
            { key: "p90", label: t("stats.pat.p90"), format: (v) => (v === null ? t("stats.noData") : fmt(Number(v))) },
            { key: "n", label: t("stats.pat.samples"), format: (v) => formatNumber(Number(v), 0) },
          ]}
        />
      ) : null}
    </Module>
  );
}

function DayHour({ cells, name, fmt }: { cells: PatternCell[]; name: string; fmt: (v: number) => string }) {
  const m = heatMatrix(cells);
  return (
    <>
      <Heatmap
        hours={m.hours}
        rows={m.rows}
        rowLabels={[1, 2, 3, 4, 5, 6, 7].map(WD)}
        rowTitles={[1, 2, 3, 4, 5, 6, 7].map(WEEKDAY)}
        intensity={(v) => intensity(v, m.min, m.max)}
        peak={m.peak ? { row: m.peak.weekday - 1, hour: m.peak.hour } : null}
        ariaLabel={t("stats.pat.heatAria", { name })}
        describe={(r, h, v) =>
          t("stats.pat.cell", {
            day: WEEKDAY(r + 1),
            hour: hourLabel(h),
            value: v === null ? t("stats.noData") : fmt(v),
          })
        }
        legend={{ low: t("stats.pat.scaleLow"), high: t("stats.pat.scaleHigh"), noData: t("stats.noData") }}
      />
      {m.peak ? (
        <p className="text-sm text-fg">
          {t("stats.pat.peak", {
            day: WEEKDAY(m.peak.weekday),
            hour: hourLabel(m.peak.hour),
            value: fmt(m.peak.value),
          })}
        </p>
      ) : null}
    </>
  );
}
