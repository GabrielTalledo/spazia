// Pestaña «Eventos» (FE-58; SPEC-009 R12): eventos con cursor, hora local y filtro por tipo, y las órdenes del nodo debajo.
import { useInfiniteQuery } from "@tanstack/react-query";
import { CircleAlert, Info, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { cn } from "../../lib/cn";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type Key } from "../../i18n";
import { listEvents, type DeviceNode } from "./api";
import { formatTime } from "./model";
import { OrdersPanel } from "./OrdersPanel";

const KINDS = [
  "node_started",
  "service_restarted",
  "sensor_fault",
  "camera_fault",
  "queue_high",
  "storage_low",
  "temperature_high",
  "throttling",
  "time_unsynced",
  "deploy_failed",
  "threshold_crossed",
] as const;

type Gravedad = "info" | "warn" | "critical";
const CRITICOS = ["sensor_fault", "camera_fault", "deploy_failed"];
const AVISOS = ["queue_high", "storage_low", "temperature_high", "throttling", "time_unsynced", "threshold_crossed"];
/** Gravedad derivada del tipo (la API no la trae): regla hora · gravedad · texto (IUI-F1-12). */
export const severityOf = (kind: string, mensaje: "event" | "ack"): Gravedad =>
  mensaje === "ack" ? "info" : CRITICOS.includes(kind) ? "critical" : AVISOS.includes(kind) ? "warn" : "info";
const SEV = {
  info: { Icono: Info, clase: "text-fg-2", key: "devices.severity.info" },
  warn: { Icono: TriangleAlert, clase: "text-warn-fg", key: "devices.severity.warn" },
  critical: { Icono: CircleAlert, clase: "text-critical-fg", key: "devices.severity.critical" },
} as const;

/** Tipo de evento en español; un tipo desconocido nunca se muestra crudo (Constitución 10). */
export function kindLabel(kind: string, mensaje: "event" | "ack"): string {
  if (mensaje === "ack") return t("devices.events.ack");
  return (KINDS as readonly string[]).includes(kind) ? t(`devices.kind.${kind}` as Key) : t("devices.events.other");
}

export function EventsTab({ node, admin }: { node: DeviceNode; admin: boolean }) {
  const [kind, setKind] = useState("");
  const consulta = useInfiniteQuery({
    queryKey: ["devices", "events", node.node_id, kind],
    queryFn: ({ pageParam, signal }) => listEvents(node.node_id, kind || undefined, pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (p) => p.next_cursor ?? undefined,
    staleTime: 15_000,
  });
  const filas = consulta.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <div className="flex flex-col gap-4">
      <section className="flex flex-col gap-2" aria-label={t("devices.tab.events")}>
        <label className="flex items-center gap-2 text-sm text-fg-2">
          {t("devices.events.filter")}
          <select
            value={kind}
            onChange={(e) => setKind(e.target.value)}
            className="h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
          >
            <option value="">{t("devices.events.all")}</option>
            {KINDS.map((k) => (
              <option key={k} value={k}>
                {t(`devices.kind.${k}` as Key)}
              </option>
            ))}
          </select>
        </label>
        {consulta.isPending ? (
          <Skeleton className="h-32" />
        ) : consulta.isError ? (
          <p className="text-sm text-critical-fg">{t("devices.events.error")}</p>
        ) : filas.length === 0 ? (
          <p className="text-sm text-fg-2">{t("devices.events.empty")}</p>
        ) : (
          <div className="overflow-x-auto rounded-card border border-border bg-surface">
            <table className="w-full border-collapse text-sm">
              <caption className="sr-only">{t("devices.events.caption")}</caption>
              <thead className="bg-sunken text-left text-xs text-fg-2">
                <tr className="h-(--row-h)">
                  <th scope="col" className="px-2 font-medium">
                    {t("devices.events.colTime")}
                  </th>
                  <th scope="col" className="px-2 font-medium">
                    {t("devices.events.colSeverity")}
                  </th>
                  <th scope="col" className="px-2 font-medium">
                    {t("devices.events.colKind")}
                  </th>
                </tr>
              </thead>
              <tbody>
                {filas.map((e, i) => (
                  <tr key={`${e.received_at}-${i}`} className="h-(--row-h) border-t border-border">
                    <td className="num px-2 whitespace-nowrap text-fg-2">{formatTime(e.sent_at)}</td>
                    <td className="px-2 whitespace-nowrap">
                      {(() => {
                        const g = SEV[severityOf(e.kind, e.message_type)];
                        return (
                          <span className={cn("inline-flex items-center gap-1 font-medium", g.clase)}>
                            <g.Icono size={14} aria-hidden="true" />
                            {t(g.key)}
                          </span>
                        );
                      })()}
                    </td>
                    <td className="px-2 text-fg">{kindLabel(e.kind, e.message_type)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        {consulta.hasNextPage ? (
          <Button
            variant="outline"
            className="self-start"
            disabled={consulta.isFetchingNextPage}
            onClick={() => void consulta.fetchNextPage()}
          >
            {t("devices.events.more")}
          </Button>
        ) : null}
      </section>
      <OrdersPanel node={node} admin={admin} />
    </div>
  );
}
