// Calidad del conteo por día (FE-70, SPEC-024 R13–R14): reparto de calidad de las muestras, confianza media y deriva
// sospechada. Un valor nulo se muestra como «sin dato», nunca como cero. Base: tablas y celdas de estadísticas del MVP.
import { useQuery } from "@tanstack/react-query";
import { Activity, TriangleAlert } from "lucide-react";
import { useMemo, useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { Module } from "../notifications/parts";
import { getCountQuality } from "./api";
import { num, pct, qualitySummary, QUALITY_FLAGS } from "./model";
import { tx } from "./text";

const DIAS = [7, 14, 30] as const;
const COLOR = [
  "bg-ok-fg",
  "bg-warn-fg",
  "bg-nodata-fg",
  "bg-fg-3",
  "bg-accent",
  "bg-critical-fg",
  "bg-border-strong",
] as const;
const dia = (iso: string) =>
  new Date(`${iso}T12:00:00`).toLocaleDateString("es-PE", { day: "2-digit", month: "short" });
const isoDia = (d: Date) => d.toISOString().slice(0, 10);

export function QualityPanel({ spaceId, nodeId }: { spaceId: string; nodeId: string }) {
  const [dias, setDias] = useState<(typeof DIAS)[number]>(7);
  const { desde, hasta } = useMemo(() => {
    const fin = new Date();
    return { desde: isoDia(new Date(fin.getTime() - (dias - 1) * 86_400_000)), hasta: isoDia(fin) };
  }, [dias]);
  const consulta = useQuery({
    queryKey: ["detection", "quality", spaceId, nodeId, desde, hasta],
    queryFn: ({ signal }) => getCountQuality(spaceId, desde, hasta, nodeId, { signal }),
  });
  const items = [...(consulta.data?.items ?? [])].sort((a, b) => b.day.localeCompare(a.day));
  const resumen = qualitySummary(items);

  return (
    <Module
      title={tx("detection.q.title")}
      hint={tx("detection.q.hint")}
      icon={Activity}
      action={
        <div role="group" aria-label={tx("detection.q.range")} className="flex gap-1">
          {DIAS.map((n) => (
            <Button
              key={n}
              variant={n === dias ? "default" : "outline"}
              aria-pressed={n === dias}
              onClick={() => setDias(n)}
            >
              {tx("detection.q.days", { n })}
            </Button>
          ))}
        </div>
      }
    >
      {consulta.isPending ? (
        <Skeleton className="h-40" />
      ) : consulta.isError ? (
        <div role="alert" className="flex items-center gap-2 text-sm text-critical-fg">
          {tx("detection.loadError")}
          <Button variant="outline" onClick={() => void consulta.refetch()}>
            {tx("detection.retry")}
          </Button>
        </div>
      ) : items.length === 0 ? (
        <EmptyState icon={Activity} title={tx("detection.q.empty")} />
      ) : (
        <div className="flex flex-col gap-3">
          {resumen.driftDays > 0 ? (
            <div
              role="status"
              className="flex items-start gap-2 rounded-control border border-warn-fg/40 bg-warn-bg p-2"
            >
              <TriangleAlert size={14} aria-hidden="true" className="mt-0.5 shrink-0 text-warn-fg" />
              <p className="text-sm text-fg">
                <strong>{tx("detection.q.drift")}</strong> {tx("detection.q.driftHint")}
              </p>
            </div>
          ) : null}
          <dl className="grid grid-cols-3 gap-(--gap)">
            {[
              ["detection.q.okAvg", pct(resumen.ok) === null ? null : `${pct(resumen.ok)} %`],
              ["detection.q.confAvg", num(resumen.confidence, 2)],
              ["detection.q.driftDays", String(resumen.driftDays)],
            ].map(([clave, valor]) => (
              <div key={clave} className="rounded-control border border-border bg-sunken px-2 py-1.5">
                <dt className="text-xs text-fg-2">{tx(clave as "detection.q.okAvg")}</dt>
                <dd className="num text-base font-semibold text-fg">{valor ?? tx("detection.noData")}</dd>
              </div>
            ))}
          </dl>
          <ul aria-label={tx("detection.q.legend")} className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-fg-2">
            {QUALITY_FLAGS.map(([, clave], i) => (
              <li key={clave} className="flex items-center gap-1">
                <span aria-hidden="true" className={`size-2 rounded-full ${COLOR[i]}`} />
                {tx(clave)}
              </li>
            ))}
          </ul>
          <div className="overflow-x-auto" role="region" tabIndex={0} aria-label={tx("detection.q.title")}>
            <table className="w-full text-left text-sm">
              <thead className="text-xs text-fg-2">
                <tr>
                  <th className="py-1 pr-2 font-medium">{tx("detection.q.colDay")}</th>
                  <th className="py-1 pr-2 font-medium">{tx("detection.q.legend")}</th>
                  <th className="py-1 pr-2 font-medium">{tx("detection.q.colSamples")}</th>
                  <th className="py-1 font-medium">{tx("detection.q.colConf")}</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {items.map((d) => (
                  <tr key={`${d.node_id}-${d.day}`} className="h-9">
                    <td className="num py-1 pr-2">
                      {dia(d.day)}
                      {d.drift_suspected ? (
                        <Badge tone="warn" className="ml-2">
                          {tx("detection.q.drift")}
                        </Badge>
                      ) : null}
                    </td>
                    <td className="min-w-40 py-1 pr-2">
                      <div
                        role="img"
                        aria-label={QUALITY_FLAGS.map(([k, c]) =>
                          tx("detection.flag.cell", { label: tx(c), v: pct(d.ratios[k]) ?? "0" }),
                        ).join(", ")}
                        className="flex h-2.5 w-full overflow-hidden rounded-full bg-sunken"
                      >
                        {QUALITY_FLAGS.map(([k], i) => (
                          <span key={k} className={COLOR[i]} style={{ width: `${d.ratios[k] * 100}%` }} />
                        ))}
                      </div>
                    </td>
                    <td className="num py-1 pr-2">
                      {tx("detection.q.samples", { s: d.samples, e: d.expected_samples })}
                    </td>
                    <td className="num py-1">{num(d.mean_confidence, 2) ?? tx("detection.noData")}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </Module>
  );
}
