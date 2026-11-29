// Salud agregada de la flota (FE-60, R13): conteos exactos del servidor, total y por espacio, sin nodos dados de baja.
// Los conteos que piden atención se marcan con tono e icono (el color nunca va solo).
import { Activity, TriangleAlert } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Progress } from "../../components/ui/Progress";
import { Skeleton } from "../../components/ui/Skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../notifications/parts";
import type { FleetHealth } from "./fleetApi";
import { useNow } from "./hooks";
import { formatAge } from "./model";
import { useFleetHealth } from "./useFleetHealth";

type Count = keyof Omit<FleetHealth["by_space"][number], "space_id" | "space_name">;
const CONTEOS: { id: Count; key: Key; attention?: boolean }[] = [
  { id: "total", key: "fleetOps.health.total" },
  { id: "online", key: "fleetOps.health.online" },
  { id: "offline", key: "fleetOps.health.offline", attention: true },
  { id: "with_alarm", key: "fleetOps.health.withAlarm", attention: true },
  { id: "outdated_agent", key: "fleetOps.health.outdated", attention: true },
  { id: "cert_expiring", key: "fleetOps.health.expiring", attention: true },
  { id: "quarantined", key: "fleetOps.health.quarantined", attention: true },
  { id: "maintenance", key: "fleetOps.health.maintenance" },
];

function Tile({ label, value, attention }: { label: string; value: number; attention: boolean }) {
  return (
    <li className="flex items-center justify-between gap-2 rounded-card border border-border bg-surface px-(--pad-card) py-1.5">
      <span className="flex min-w-0 items-center gap-1 text-sm text-fg-2">
        {attention ? <TriangleAlert size={14} aria-hidden="true" className="shrink-0 text-warn-fg" /> : null}
        <span>{label}</span>
      </span>
      <span key={value} className={cn("num datum-flash text-lg font-semibold", attention ? "text-warn-fg" : "text-fg")}>
        {value}
      </span>
    </li>
  );
}

function BySpace({ rows }: { rows: FleetHealth["by_space"] }) {
  return (
    <Table
      containerProps={{ role: "region", "aria-label": t("fleetOps.health.bySpace"), tabIndex: 0 }}
      aria-label={t("fleetOps.health.bySpace")}
    >
      <TableHeader>
        <TableRow>
          <TableHead>{t("fleetOps.health.space")}</TableHead>
          <TableHead className="min-w-32">{t("fleetOps.health.link")}</TableHead>
          {CONTEOS.slice(2).map((c) => (
            <TableHead key={c.id} className="text-right">
              {t(c.key)}
            </TableHead>
          ))}
        </TableRow>
      </TableHeader>
      <TableBody>
        {rows.map((r) => {
          const texto = t("fleetOps.health.linkValue", { online: r.online, total: r.total });
          return (
            <TableRow key={r.space_id}>
              <TableCell className="font-medium">{r.space_name}</TableCell>
              <TableCell>
                <span className="flex items-center gap-2">
                  <Progress
                    value={r.online}
                    max={Math.max(1, r.total)}
                    tone={r.online === r.total ? "ok" : "warn"}
                    aria-label={texto}
                    className="w-16"
                  />
                  <span className="text-xs text-fg-2">{texto}</span>
                </span>
              </TableCell>
              {CONTEOS.slice(2).map((c) => (
                <TableCell
                  key={c.id}
                  className={cn("text-right", c.attention && r[c.id] > 0 ? "font-semibold text-warn-fg" : "text-fg-2")}
                >
                  {r[c.id]}
                </TableCell>
              ))}
            </TableRow>
          );
        })}
      </TableBody>
    </Table>
  );
}

export function FleetHealthPanel() {
  const salud = useFleetHealth();
  const ahora = useNow();
  if (salud.status === "pending")
    return (
      <div role="status" aria-label={t("state.loading")} className="grid gap-(--gap)">
        <div className="grid grid-cols-2 gap-(--gap) sm:grid-cols-4">
          {CONTEOS.map((c) => (
            <Skeleton key={c.id} className="h-9" />
          ))}
        </div>
        <Skeleton className="h-40" />
      </div>
    );
  if (salud.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("fleetOps.health.errorTitle")}
        hint={t("fleetOps.health.errorHint")}
        action={<Button onClick={() => void salud.refetch()}>{t("state.retry")}</Button>}
      />
    );
  const h = salud.data;
  if (h.total === 0)
    return <EmptyState icon={Activity} title={t("fleetOps.health.emptyTitle")} hint={t("fleetOps.health.emptyHint")} />;
  return (
    <div className="grid gap-(--gap)">
      <ul aria-label={t("fleetOps.health.counts")} className="grid grid-cols-2 gap-(--gap) sm:grid-cols-4">
        {CONTEOS.map((c) => (
          <Tile key={c.id} label={t(c.key)} value={h[c.id]} attention={Boolean(c.attention) && h[c.id] > 0} />
        ))}
      </ul>
      <Module
        title={t("fleetOps.health.bySpace")}
        hint={`${
          h.latest_agent_version
            ? t("fleetOps.health.latest", { version: h.latest_agent_version })
            : t("fleetOps.health.noVersion")
        } · ${t("fleetOps.health.computed", { age: formatAge(h.computed_at, ahora) })}`}
        icon={Activity}
      >
        <BySpace rows={h.by_space} />
      </Module>
    </div>
  );
}
