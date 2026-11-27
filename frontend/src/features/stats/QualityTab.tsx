// Calidad de los datos por nodo (FE-47, AP-05, LG-08): ventanas de 6 h, 24 h y 7 días con completitud frente a la meta del
// 95 %, antigüedad mediana y p95, huecos y demora p95 por tramo (nodo, ingreso, guardado); los huecos más largos se abren
// por nodo. Ausente es «sin dato» (INV-03). Sin equivalente directo en el MVP: base, la tabla de Comparacion y el selector
// segmentado del historial del panel.
import { ChevronRight } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatAge } from "../../routes/panel/lib/format";
import { Module } from "../../routes/panel/Module";
import type { NodeQuality, QualityWindow } from "./api";
import { useQuality } from "./hooks";
import { formatDuration, formatWhen, longestGaps, percent } from "./model";
import { Empty, LoadError, RowsSkeleton, Segmented, TD, TH } from "./parts";

const META = 0.95;
const WINDOWS: QualityWindow[] = ["6h", "24h", "7d"];
const edad = (s: number | null) => (s === null ? "—" : formatAge(s));
const ms = (v: number | null) => (v === null ? "—" : t("stats.q.ms", { n: Math.round(v) }));

export function QualityTab({ spaceId }: { spaceId: string }) {
  const [ventana, setVentana] = useState<QualityWindow>("24h");
  const [abierto, setAbierto] = useState<string | null>(null);
  const q = useQuality(spaceId, ventana);

  let cuerpo;
  if (q.status === "pending") cuerpo = <RowsSkeleton rows={4} />;
  else if (q.status === "error") cuerpo = <LoadError onRetry={() => void q.refetch()} />;
  else if (q.data.length === 0) cuerpo = <Empty title={t("stats.q.empty")} hint={t("stats.empty.hint")} />;
  else
    cuerpo = (
      <div
        className="-mx-2 overflow-x-auto rounded-inner focus-visible:outline-2 focus-visible:outline-accent"
        tabIndex={0}
        role="region"
        aria-label={t("stats.q.table")}
      >
        <table className="w-full min-w-[44rem] text-sm">
          <caption className="sr-only">{t("stats.q.table")}</caption>
          <thead>
            <tr className="border-b border-border">
              <th scope="col" className={TH}>
                {t("stats.q.colNode")}
              </th>
              <th scope="col" className={TH}>
                {t("stats.q.colCompleteness")}
              </th>
              <th scope="col" className={cn(TH, "text-right")}>
                {t("stats.q.colAge")}
              </th>
              <th scope="col" className={cn(TH, "text-right")}>
                {t("stats.q.colGaps")}
              </th>
              <th scope="col" className={cn(TH, "text-right")}>
                {t("stats.q.colLatency")}
              </th>
            </tr>
          </thead>
          <tbody>
            {q.data.map((n) => (
              <Fila
                key={n.node_id}
                n={n}
                abierto={abierto === n.node_id}
                onToggle={() => setAbierto(abierto === n.node_id ? null : n.node_id)}
              />
            ))}
          </tbody>
        </table>
      </div>
    );

  return (
    <Module
      title={t("stats.q.table")}
      actions={
        <Segmented
          label={t("stats.q.window")}
          value={ventana}
          onChange={setVentana}
          options={WINDOWS.map((w) => ({ value: w, label: t(`stats.q.${w}`) }))}
        />
      }
    >
      <p className="text-xs text-fg-2">{t("stats.q.target")}</p>
      {cuerpo}
    </Module>
  );
}

function Fila({ n, abierto, onToggle }: { n: NodeQuality; abierto: boolean; onToggle: () => void }) {
  const bajo = n.completeness < META;
  const lat = n.hop_latency_p95_ms;
  return (
    <>
      <tr className="border-b border-border hover:bg-hover">
        <th scope="row" className={cn(TD, "text-left font-normal")}>
          <button
            type="button"
            aria-expanded={abierto}
            aria-controls={`gaps-${n.node_id}`}
            onClick={onToggle}
            className="flex items-center gap-1.5 rounded-inner text-left font-medium text-fg"
          >
            <ChevronRight
              size={14}
              aria-hidden="true"
              className={cn("shrink-0 text-fg-3 transition-transform duration-(--dur-fast)", abierto && "rotate-90")}
            />
            {n.node_name}
          </button>
        </th>
        <td className={TD}>
          <div className="flex items-center gap-2">
            <span aria-hidden="true" className="relative h-2 w-20 overflow-hidden rounded-chip bg-sunken">
              <span
                className={cn("block h-full w-full origin-left", bajo ? "bg-warn" : "bg-ok")}
                style={{ transform: `scaleX(${Math.min(1, Math.max(0, n.completeness))})` }}
              />
              <span className="absolute inset-y-0 w-px bg-fg" style={{ left: `${META * 100}%` }} />
            </span>
            <span className="num">{percent(n.completeness)}</span>
            <Badge tone={bajo ? "warn" : "ok"}>{t(bajo ? "stats.q.belowTarget" : "stats.q.ok")}</Badge>
          </div>
        </td>
        <td className={cn(TD, "num text-right whitespace-nowrap")}>
          {t("stats.pair", { a: edad(n.age_p50_s), b: edad(n.age_p95_s) })}
        </td>
        <td className={cn(TD, "num text-right")}>{n.gap_count}</td>
        <td className={cn(TD, "num text-right whitespace-nowrap")}>
          {t("stats.triple", { a: ms(lat.edge), b: ms(lat.ingest), c: ms(lat.store) })}
        </td>
      </tr>
      {abierto ? (
        <tr id={`gaps-${n.node_id}`} className="border-b border-border bg-sunken">
          <td colSpan={5} className="px-3 py-2">
            <p className="mb-1 text-xs font-medium text-fg-2">{t("stats.q.gapsTitle", { node: n.node_name })}</p>
            {n.gaps.length === 0 ? (
              <p className="text-sm text-fg-2">{t("stats.q.noGaps")}</p>
            ) : (
              <ul className="num flex flex-col gap-0.5 text-sm text-fg">
                {longestGaps(n.gaps).map((g) => (
                  <li key={g.from}>
                    {t("stats.q.gapLine", {
                      from: formatWhen(g.from),
                      to: formatWhen(g.to),
                      dur: formatDuration(g.from, g.to),
                    })}
                  </li>
                ))}
              </ul>
            )}
          </td>
        </tr>
      ) : null}
    </>
  );
}
