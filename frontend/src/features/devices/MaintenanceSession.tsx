// Pestaña «Mantenimiento remoto» de la ficha del nodo (FE-62, ADR-0025, SPEC-030 R8-R12), solo administración: abrir una
// sesión de 30 min con motivo, cuenta regresiva, órdenes de la lista cerrada con su resultado, cierre e historial.
// Base: `ApplyBanner` (cuenta regresiva y entrada con opacity y transform) y `OrdersPanel` (registro de órdenes) del MVP.
import { CircleCheck, Clock3, History, Loader2, ShieldCheck, TimerOff, TriangleAlert, Wrench } from "lucide-react";
import { useState, type FormEvent } from "react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "../../components/ui/AlertDialog";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Field } from "../../components/ui/Field";
import { Progress } from "../../components/ui/Progress";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t, type Key } from "../../i18n";
import { assetsMessages } from "../../i18n/es/assets";
import { cn } from "../../lib/cn";
import type { DeviceNode } from "./api";
import { useNow } from "./hooks";
import { formatTime } from "./model";
import {
  isTerminal,
  useCloseSession,
  useOpenSession,
  useRunCommand,
  useSessionCommands,
  useSessions,
  type MaintenanceCommand,
  type MaintenanceSession as Session,
} from "./MaintenanceSessionApi";
import { SessionCommands } from "./MaintenanceSessionCommands";
import {
  STATE_TONE,
  commandKey,
  errorKey,
  failureKey,
  formatCountdown,
  isLive,
  secondsLeft,
} from "./MaintenanceSessionModel";
import { CommandResult } from "./MaintenanceSessionResult";
import { useOpener } from "../assets/useReturnFocus";

registerMessages(assetsMessages);

const MINUTES = 30;
const ENTER =
  "transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:-translate-y-1 starting:opacity-0 motion-reduce:transition-none";

function Alert({ tone, children }: { tone: "error" | "ok" | "warn"; children: string }) {
  const Icon = tone === "error" ? TriangleAlert : tone === "ok" ? CircleCheck : TimerOff;
  return (
    <p
      role={tone === "error" ? "alert" : "status"}
      className={cn(
        "flex items-start gap-2 rounded-control px-2 py-1.5 text-sm",
        ENTER,
        tone === "error"
          ? "bg-critical-bg text-critical-fg"
          : tone === "ok"
            ? "bg-ok-bg text-ok-fg"
            : "bg-warn-bg text-warn-fg",
      )}
    >
      <Icon size={14} aria-hidden="true" className="mt-0.5 shrink-0" />
      <span className="min-w-0 flex-1">{children}</span>
    </p>
  );
}

function OpenForm({ node, expired }: { node: DeviceNode; expired: boolean }) {
  const open = useOpenSession(node.node_id);
  const [reason, setReason] = useState("");
  const [invalid, setInvalid] = useState(false);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    const r = reason.trim();
    if (r.length < 10 || r.length > 200) return setInvalid(true);
    setInvalid(false);
    open.mutate(r, { onSuccess: () => setReason("") });
  };
  return (
    <form
      onSubmit={submit}
      noValidate
      className="flex flex-col gap-2 rounded-card border border-border bg-surface p-(--pad-card)"
    >
      {expired ? <Alert tone="warn">{`${t("maint.expired.title")}. ${t("maint.expired.hint")}`}</Alert> : null}
      <p className="flex items-start gap-2 text-sm text-fg-2">
        <ShieldCheck size={16} aria-hidden="true" className="mt-0.5 shrink-0 text-accent" />
        {t("maint.rules", { minutes: MINUTES, max: 30 })}
      </p>
      {!node.online ? <Alert tone="warn">{t("maint.offline")}</Alert> : null}
      <Field
        id="maint-reason"
        label={t("maint.reason")}
        hint={t("maint.reasonHint")}
        error={invalid ? t("maint.reasonError") : undefined}
      >
        <textarea
          id="maint-reason"
          rows={2}
          maxLength={200}
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          aria-invalid={invalid || undefined}
          aria-describedby={invalid ? "maint-reason-hint maint-reason-err" : "maint-reason-hint"}
          className="w-full rounded-control border border-border-strong bg-surface px-2.5 py-1.5 text-base text-fg aria-invalid:border-critical"
        />
      </Field>
      {open.isError ? <Alert tone="error">{t(errorKey(open.error, "open"))}</Alert> : null}
      <div className="flex items-center justify-between gap-2">
        <span className="num text-xs text-fg-2" aria-hidden="true">
          {t("maint.reasonCount", { n: reason.trim().length })}
        </span>
        <Button type="submit" disabled={open.isPending}>
          {open.isPending ? (
            <Loader2 size={14} aria-hidden="true" className="animate-spin motion-reduce:animate-none" />
          ) : (
            <Wrench size={14} aria-hidden="true" />
          )}
          {t(open.isPending ? "maint.opening" : "maint.open")}
        </Button>
      </div>
    </form>
  );
}

function Countdown({ session, now }: { session: Session; now: number }) {
  const left = secondsLeft(session, now);
  const low = left < 300;
  return (
    <div className="flex flex-col items-end">
      <span className="text-xs text-fg-2">{t("maint.remaining")}</span>
      <span
        role="timer"
        aria-live="off"
        aria-label={t("maint.remaining")}
        className={cn("num text-2xl font-semibold tabular-nums", low ? "text-warn-fg" : "text-fg")}
      >
        {formatCountdown(left)}
      </span>
    </div>
  );
}

function ActiveSession({ node, session, now }: { node: DeviceNode; session: Session; now: number }) {
  const commands = useSessionCommands(session.session_id);
  const run = useRunCommand(node.node_id, session.session_id);
  const close = useCloseSession(node.node_id);
  const [closing, setClosing] = useState(false);
  const opener = useOpener();
  const list = commands.data ?? [];
  const waiting = list.some((c) => !isTerminal(c));
  const atLimit = session.commands_used >= session.commands_max;
  const blocked = atLimit ? t("maint.limit") : waiting ? t("maint.waiting") : null;
  const low = secondsLeft(session, now) < 300;
  return (
    <div className="flex flex-col gap-3">
      <div
        className={cn(
          "flex flex-col gap-2 rounded-card border bg-surface p-(--pad-card)",
          low ? "border-warn" : "border-accent",
          ENTER,
        )}
      >
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div className="min-w-0">
            <p className="flex items-center gap-2 text-sm font-semibold text-fg">
              <span aria-hidden="true" className="size-2 rounded-full bg-ok motion-safe:animate-pulse" />
              {t("maint.active")}
            </p>
            <p className="text-sm break-words text-fg-2">{session.reason}</p>
            <p className="text-xs text-fg-2">
              {t("maint.openedBy", { name: session.opened_by.display_name, date: formatTime(session.opened_at) })}
            </p>
          </div>
          <Countdown session={session} now={now} />
        </div>
        <div className="flex flex-col gap-1">
          <Progress
            value={session.commands_used}
            max={session.commands_max}
            tone={atLimit ? "warn" : "accent"}
            aria-label={t("maint.used", { used: session.commands_used, max: session.commands_max })}
          />
          <p className="num text-xs text-fg-2">
            {t("maint.used", { used: session.commands_used, max: session.commands_max })}
          </p>
        </div>
        {low ? <Alert tone="warn">{t("maint.fiveLeft")}</Alert> : null}
        {!node.online ? <Alert tone="warn">{t("maint.offline")}</Alert> : null}
        {run.isError ? <Alert tone="error">{t(errorKey(run.error, "run"))}</Alert> : null}
        {close.isError ? <Alert tone="error">{t(errorKey(close.error, "close"))}</Alert> : null}
        <div className="flex justify-end">
          <Button variant="outline" onClick={() => (opener.remember(), setClosing(true))} disabled={close.isPending}>
            {t("maint.close")}
          </Button>
        </div>
      </div>
      <SessionCommands spaceId={node.space_id} blocked={blocked} busy={run.isPending} onRun={(b) => run.mutate(b)} />
      <Results commands={list} error={commands.isError} />
      <AlertDialog open={closing} onOpenChange={setClosing}>
        <AlertDialogContent onCloseAutoFocus={opener.restore}>
          <AlertDialogHeader>
            <AlertDialogTitle>{t("maint.closeTitle")}</AlertDialogTitle>
            <AlertDialogDescription>{t("maint.closeBody")}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>{t("maint.keep")}</AlertDialogCancel>
            <AlertDialogAction onClick={() => close.mutate(session.session_id)}>
              {t("maint.closeConfirm")}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}

function Results({ commands, error }: { commands: MaintenanceCommand[]; error: boolean }) {
  const sorted = [...commands].sort((a, b) => b.created_at.localeCompare(a.created_at));
  return (
    <section aria-labelledby="maint-results" className="flex flex-col gap-2">
      <h4 id="maint-results" className="text-sm font-semibold text-fg">
        {t("maint.results")}
      </h4>
      {error ? <Alert tone="error">{t("maint.results.error")}</Alert> : null}
      {sorted.length === 0 ? (
        <p className="rounded-inner border border-dashed border-border p-3 text-sm text-fg-2">
          {t("maint.results.empty")}
        </p>
      ) : (
        <ol aria-live="polite" className="flex flex-col gap-1.5">
          {sorted.map((c) => (
            <li
              key={c.command_id}
              className={cn(
                "@container flex flex-col gap-1.5 rounded-inner border border-border bg-surface p-2",
                ENTER,
              )}
            >
              <div className="flex flex-wrap items-center gap-2">
                <p className="min-w-0 flex-1 text-sm font-medium text-fg">{t(commandKey(c.type))}</p>
                <Badge tone={STATE_TONE[c.state]}>{t(`maint.state.${c.state}` as Key)}</Badge>
                <span className="num text-xs text-fg-2">{formatTime(c.acked_at ?? c.created_at)}</span>
              </div>
              {c.state === "succeeded" ? <CommandResult command={c} /> : null}
              {c.state === "failed" || c.state === "expired" ? (
                <p className="text-sm text-critical-fg">{t(failureKey(c.state, c.code))}</p>
              ) : null}
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}

function PastSessions({ sessions }: { sessions: Session[] }) {
  if (!sessions.length) return null;
  return (
    <section aria-labelledby="maint-history" className="flex flex-col gap-1.5">
      <h4 id="maint-history" className="flex items-center gap-1.5 text-sm font-semibold text-fg">
        <History size={14} aria-hidden="true" />
        {t("maint.history")}
      </h4>
      <ul className="divide-y divide-border rounded-inner border border-border bg-surface">
        {sessions.slice(0, 5).map((s) => (
          <li key={s.session_id} className="flex flex-wrap items-center gap-x-3 gap-y-0.5 px-2 py-1.5 text-sm">
            <span className="num shrink-0 text-fg-2">{formatTime(s.opened_at)}</span>
            <span className="min-w-0 flex-1 truncate text-fg" title={s.reason}>
              {s.reason}
            </span>
            <span className="text-xs text-fg-2">
              {t("maint.history.meta", { name: s.opened_by.display_name, n: s.commands_used })}
            </span>
            <Badge tone="nodata">{t(s.state === "expired" ? "maint.history.expired" : "maint.history.closed")}</Badge>
          </li>
        ))}
      </ul>
    </section>
  );
}

export function MaintenanceSession({ node }: { node: DeviceNode }) {
  const sessions = useSessions(node.node_id);
  const now = useNow(1000);
  const items = sessions.data?.items ?? [];
  const live = items.find((s) => isLive(s, now));
  const latest = items[0];
  const justExpired = !live && latest !== undefined && (latest.state === "expired" || latest.state === "open");
  return (
    <section aria-labelledby="maint-title" className="flex flex-col gap-3">
      <header className="flex items-start gap-2">
        <Clock3 size={16} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-2" />
        <div className="min-w-0">
          <h3 id="maint-title" className="text-base font-semibold text-fg">
            {t("maint.title")}
          </h3>
          <p className="text-sm text-fg-2">{t("maint.hint")}</p>
        </div>
      </header>
      {sessions.isPending ? (
        <div aria-busy="true" aria-label={t("maint.loading")} className="grid gap-2">
          <Skeleton className="h-24" />
          <Skeleton className="h-10" />
        </div>
      ) : sessions.isError && !sessions.data ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("maint.error")}
          action={
            <Button variant="outline" onClick={() => void sessions.refetch()}>
              {t("state.retry")}
            </Button>
          }
        />
      ) : live ? (
        <ActiveSession key={live.session_id} node={node} session={live} now={now} />
      ) : (
        <OpenForm node={node} expired={justExpired} />
      )}
      <PastSessions sessions={items.filter((s) => s !== live)} />
    </section>
  );
}
