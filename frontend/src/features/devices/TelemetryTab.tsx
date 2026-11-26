// Pestaña «Telemetría» (FE-101, CP-18; SPEC-009 R10): siete métricas del nodo en 24 h, 7 d o 30 d, una consulta por métrica.
import { useQueries } from "@tanstack/react-query";
import { cn } from "../../lib/cn";
import { alignedWindow } from "../../api/window";
import { seriesClass } from "../../api/queries";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type Key } from "../../i18n";
import { getMetricSeries, type Metric } from "./api";
import { useNow } from "./hooks";
import { TelemetryChart } from "./TelemetryChart";

export const METRICS: Metric[] = [
  "cpu_pct",
  "mem_pct",
  "disk_pct",
  "soc_temp_c",
  "queue_depth",
  "inference_p95_ms",
  "valid_capture_ratio",
];
export type Range = "24h" | "7d" | "30d";
export const RANGES: Record<Range, number> = { "24h": 86_400_000, "7d": 7 * 86_400_000, "30d": 30 * 86_400_000 };
const RANGE_LABEL: Record<Range, Key> = {
  "24h": "devices.tel.range24h",
  "7d": "devices.tel.range7d",
  "30d": "devices.tel.range30d",
};

interface Props {
  nodeId: string;
  range: Range;
  onRange: (r: Range) => void;
}

export function TelemetryTab({ nodeId, range, onRange }: Props) {
  // La ventana cae en la rejilla de 5 min: la misma clave de caché durante ese lapso (X-19).
  const ventana = alignedWindow(useNow(60_000), RANGES[range]);
  const consultas = useQueries({
    queries: METRICS.map((metric) => ({
      queryKey: ["devices", "series", nodeId, metric, range, ventana.from],
      queryFn: ({ signal }: { signal: AbortSignal }) =>
        getMetricSeries(nodeId, metric, ventana.from, ventana.to, { signal }),
      ...seriesClass,
    })),
  });
  return (
    <div className="flex flex-col gap-3">
      <div
        role="group"
        aria-label={t("devices.tel.range")}
        className="inline-flex self-start rounded-control border border-border-strong"
      >
        {(Object.keys(RANGES) as Range[]).map((r) => (
          <button
            key={r}
            type="button"
            aria-pressed={range === r}
            onClick={() => onRange(r)}
            className={cn(
              "h-(--control-h) min-w-12 px-3 text-base transition-colors duration-(--dur-fast) first:rounded-l-control last:rounded-r-control",
              range === r ? "bg-accent font-medium text-on-accent" : "text-fg-2 hover:bg-hover hover:text-fg",
            )}
          >
            {t(RANGE_LABEL[r])}
          </button>
        ))}
      </div>
      <div className="grid grid-cols-1 gap-(--gap) 2xl:grid-cols-2">
        {METRICS.map((metric, i) => {
          const q = consultas[i];
          if (q.isPending) return <Skeleton key={metric} className="h-48" />;
          if (!q.data)
            return (
              <p key={metric} className="rounded-card border border-border bg-surface p-2 text-sm text-fg-2">
                {t("devices.tel.error")}
              </p>
            );
          return <TelemetryChart key={metric} metric={metric} serie={q.data} />;
        })}
      </div>
    </div>
  );
}
