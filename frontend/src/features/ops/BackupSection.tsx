// Respaldo (FE-92, FE-97, DLT-008, CP-30): estado de las copias diaria, semanal y externa, ventana de recuperación a un momento
// dado y ensayos de restauración con su recuperación y pérdida frente a los límites (RTO ≤ 30 min, RPO ≤ 5 min).
import { Archive, DatabaseBackup, History, Plus } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../notifications/parts";
import type { BackupArtifact, BackupDrill, BackupStatus } from "./api";
import { DrillForm } from "./DrillForm";
import { useDrills } from "./hooks";
import {
  artifactState,
  budgetUse,
  bytes,
  dateTime,
  duration,
  OUTCOME,
  RPO_MAX_SECONDS,
  RTO_MAX_SECONDS,
  SOURCE,
} from "./model";

function Artifact({ caption, a, none }: { caption: Key; a: BackupArtifact; none?: Key }) {
  const e = artifactState(a);
  const falta = a.status === "missing" && none;
  const detalle = [
    a.retained !== null && a.retained !== undefined ? t("ops.backup.kept", { n: a.retained }) : null,
    bytes(a.size_bytes) ? t("ops.backup.size", { size: bytes(a.size_bytes) ?? "" }) : null,
  ].filter(Boolean);
  return (
    <li className="flex items-center gap-2 py-1.5">
      <div className="min-w-0 flex-1">
        <p className="text-sm font-medium text-fg">{t(caption)}</p>
        <p className="truncate text-xs text-fg-3">
          {a.last_at ? t("ops.backup.last", { time: dateTime(a.last_at) ?? "" }) : t("ops.backup.never")}
          {detalle.length ? ` · ${detalle.join(" · ")}` : ""}
        </p>
      </div>
      <Badge tone={e.tone}>{t(falta ? none : e.key)}</Badge>
    </li>
  );
}

/** Barra del margen consumido: la marca vertical es el límite; pasar de ella es incumplir. */
function Margin({ caption, seconds, max }: { caption: Key; seconds: number | null; max: number }) {
  const uso = budgetUse(seconds, max);
  const fuera = uso !== null && uso > 1;
  return (
    <div className="min-w-0">
      <div className="flex justify-between gap-2 text-xs">
        <span className="text-fg-2">{t(caption)}</span>
        <span className={cn("num font-medium", fuera ? "text-critical-fg" : "text-fg")}>
          {duration(seconds) ?? t("ops.metric.none")}
        </span>
      </div>
      <div aria-hidden="true" className="relative mt-1 h-1.5 overflow-hidden rounded-full bg-sunken">
        <div
          className={cn(
            "h-full w-full origin-left rounded-full transition-transform duration-(--dur-base) ease-spazia motion-reduce:transition-none",
            fuera ? "bg-critical" : "bg-ok",
          )}
          style={{ transform: `scaleX(${(uso ?? 0) / 1.5})` }}
        />
        <span className="absolute inset-y-0 w-px bg-fg-2" style={{ left: `${(1 / 1.5) * 100}%` }} />
      </div>
    </div>
  );
}

function Drill({ d, onClose }: { d: BackupDrill; onClose: (d: BackupDrill) => void }) {
  const o = OUTCOME[d.outcome];
  return (
    <li className="grid gap-1.5 py-2">
      <div className="flex items-center gap-2">
        <span className="min-w-0 flex-1 truncate text-sm font-medium text-fg">
          {d.target_label} <span className="font-normal text-fg-3">{`· ${t(SOURCE[d.source_kind])}`}</span>
        </span>
        <span className="shrink-0 text-xs text-fg-3">{dateTime(d.started_at)}</span>
        <Badge tone={o.tone}>{t(o.key)}</Badge>
      </div>
      {d.outcome === "running" ? (
        <Button variant="outline" className="self-start" onClick={() => onClose(d)}>
          {t("ops.drills.close")}
        </Button>
      ) : (
        <div className="grid gap-2 sm:grid-cols-2">
          <Margin caption="ops.drills.recovery" seconds={d.rto_seconds} max={RTO_MAX_SECONDS} />
          <Margin caption="ops.drills.loss" seconds={d.rpo_seconds} max={RPO_MAX_SECONDS} />
        </div>
      )}
    </li>
  );
}

export function BackupSection({ data, failed }: { data: BackupStatus | undefined; failed?: boolean }) {
  const drills = useDrills();
  const [form, setForm] = useState<{ current?: BackupDrill } | null>(null);
  const cerrar = () => setForm(null);
  const dias = data?.pitr_window_days ?? null;
  const pitr = data?.pitr_latest_restorable
    ? t("ops.backup.pitrLatest", { time: dateTime(data.pitr_latest_restorable) ?? "" })
    : dias !== null
      ? t("ops.backup.pitrDays", { n: dias })
      : t("ops.backup.pitrNone");
  return (
    <div className="grid min-w-0 content-start gap-(--gap)">
      <Module title={t("ops.backup.title")} hint={t("ops.backup.hint")} icon={DatabaseBackup}>
        {!data ? (
          failed ? (
            <p role="alert" className="text-sm text-critical-fg">
              {t("ops.backup.error")}
            </p>
          ) : (
            <Skeleton className="h-28" />
          )
        ) : (
          <>
            <ul className="divide-y divide-border">
              <Artifact caption="ops.backup.daily" a={data.daily} />
              <Artifact caption="ops.backup.weekly" a={data.weekly} />
              <Artifact caption="ops.backup.offsite" a={data.offsite} none="ops.backup.offsiteMissing" />
            </ul>
            <p className="flex items-center gap-2 rounded-control bg-sunken px-2 py-1.5 text-xs text-fg-2">
              <History size={14} aria-hidden="true" className="shrink-0 text-accent" />
              <span className="font-medium text-fg">{t("ops.backup.pitr")}</span>
              <span className="num ml-auto">{pitr}</span>
            </p>
          </>
        )}
      </Module>
      <Module
        title={t("ops.drills.title")}
        hint={t("ops.drills.hint")}
        icon={Archive}
        action={
          form ? undefined : (
            <Button variant="outline" onClick={() => setForm({})}>
              <Plus size={14} aria-hidden="true" />
              {t("ops.drills.new")}
            </Button>
          )
        }
      >
        {form ? (
          <DrillForm key={form.current?.backup_drill_id ?? "nuevo"} current={form.current} onDone={cerrar} />
        ) : null}
        {drills.status === "pending" ? (
          <Skeleton className="h-20" />
        ) : drills.status === "error" ? (
          <p role="alert" className="text-sm text-critical-fg">
            {t("ops.drills.error")}
          </p>
        ) : drills.data.items.length === 0 ? (
          form ? null : (
            <EmptyState icon={Archive} title={t("ops.drills.none")} hint={t("ops.drills.noneHint")} />
          )
        ) : (
          <ul aria-label={t("ops.drills.list")} className="divide-y divide-border">
            {drills.data.items.map((d) => (
              <Drill key={d.backup_drill_id} d={d} onClose={(x) => setForm({ current: x })} />
            ))}
          </ul>
        )}
      </Module>
    </div>
  );
}
