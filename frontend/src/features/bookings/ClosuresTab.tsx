// Cierres y mantenimiento (FE-09, FE-22): se programan con motivo y aviso a las personas afectadas; bloquean las
// reservas del horario y aparecen en la disponibilidad. Base: bloque de cierres de ReservasConfig del MVP, adaptado.
import { CalendarOff, TriangleAlert } from "lucide-react";
import { useRef, useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Module } from "../../routes/panel/Module";
import { usePrefs } from "../../theme/usePrefs";
import type { Closure } from "./api";
import { useCancelClosure, useClosures } from "./hooks";
import { describeError, formatDay, formatTime, zoneDate, type Message } from "./model";
import { ClosureForm, reasonOf } from "./ClosureForm";
import { ConfirmInline, Notice, Tag } from "./parts";

interface Props {
  spaceId: string;
  tz: string;
  now: number;
  today: string;
}

export function ClosuresTab({ spaceId, tz, now, today }: Props) {
  return (
    <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1fr)_24rem]">
      <Lista spaceId={spaceId} tz={tz} now={now} today={today} />
      <ClosureForm spaceId={spaceId} tz={tz} now={now} today={today} />
    </div>
  );
}

function Lista({ spaceId, tz, now, today }: Props) {
  const hour12 = usePrefs().hourFormat === "12h";
  const cierres = useClosures(spaceId, today, 90, tz);
  const anular = useCancelClosure(spaceId);
  const [abierto, setAbierto] = useState<string | null>(null);
  const [aviso, setAviso] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const disparadores = useRef<Record<string, HTMLButtonElement | null>>({});

  const rango = (c: Closure) => {
    const d1 = zoneDate(Date.parse(c.starts_at), tz);
    const d2 = zoneDate(Date.parse(c.ends_at), tz);
    const h1 = formatTime(c.starts_at, tz, hour12);
    const h2 = formatTime(c.ends_at, tz, hour12);
    return d1 === d2
      ? `${formatDay(d1, "short")} · ${h1} – ${h2}`
      : `${formatDay(d1, "short")} ${h1} – ${formatDay(d2, "short")} ${h2}`;
  };
  const vigentes = (cierres.data ?? [])
    .filter((c) => Date.parse(c.ends_at) > now)
    .sort((a, b) => Date.parse(a.starts_at) - Date.parse(b.starts_at));

  let cuerpo;
  if (cierres.status === "pending") cuerpo = <Skeleton className="h-40" />;
  else if (cierres.status === "error")
    cuerpo = (
      <EmptyState
        icon={TriangleAlert}
        title={t("bookings.loadError.title")}
        hint={t("bookings.loadError.hint")}
        action={<Button onClick={() => void cierres.refetch()}>{t("state.retry")}</Button>}
      />
    );
  else if (vigentes.length === 0)
    cuerpo = (
      <div className="flex items-start gap-2 py-2">
        <CalendarOff size={16} aria-hidden="true" className="mt-0.5 text-fg-3" />
        <div>
          <p className="text-base font-medium text-fg">{t("bookings.closures.emptyTitle")}</p>
          <p className="max-w-prose text-sm text-fg-2">{t("bookings.closures.emptyHint")}</p>
        </div>
      </div>
    );
  else
    cuerpo = (
      <ul className="flex flex-col divide-y divide-border">
        {vigentes.map((c) => {
          const id = c.closure_id ?? c.starts_at;
          const motivo = reasonOf(c.reason);
          const dia = formatDay(zoneDate(Date.parse(c.starts_at), tz), "long");
          return (
            <li key={id} className="flex flex-col gap-2 py-2">
              <div className="flex flex-wrap items-start justify-between gap-2">
                <div className="flex min-w-0 flex-col gap-1">
                  <div className="flex flex-wrap items-center gap-2">
                    <Tag tone={motivo.tone}>{t(motivo.key)}</Tag>
                    <span className="num text-sm text-fg first-letter:uppercase">{rango(c)}</span>
                  </div>
                  <p className="text-sm break-words text-fg-2">{c.description}</p>
                  {c.affected_reservations ? (
                    <p className="text-xs text-fg-3">
                      {c.affected_reservations === 1
                        ? t("bookings.closures.affected.one")
                        : t("bookings.closures.affected.other", { n: c.affected_reservations })}
                    </p>
                  ) : null}
                </div>
                {c.closure_id ? (
                  <Button
                    ref={(el) => {
                      disparadores.current[id] = el;
                    }}
                    variant="ghost"
                    aria-label={t("bookings.closures.removeFor", { day: dia })}
                    aria-expanded={abierto === id}
                    onClick={() => {
                      setAviso(null);
                      setAbierto(id);
                    }}
                  >
                    {t("bookings.closures.remove")}
                  </Button>
                ) : null}
              </div>
              {abierto === id && c.closure_id ? (
                <ConfirmInline
                  id={`cl-${id}`}
                  title={t("bookings.closures.removeTitle")}
                  body={t("bookings.closures.removeBody")}
                  confirm={t("bookings.closures.removeConfirm")}
                  keep={t("bookings.cancel.keep")}
                  busy={anular.isPending}
                  onConfirm={() =>
                    anular.mutate(c.closure_id!, {
                      onSuccess: () => setAviso({ kind: "ok", message: { key: "bookings.closures.removed" } }),
                      onError: (e) => setAviso({ kind: "error", message: describeError(e) }),
                      onSettled: () => setAbierto(null),
                    })
                  }
                  onKeep={() => {
                    setAbierto(null);
                    disparadores.current[id]?.focus();
                  }}
                />
              ) : null}
            </li>
          );
        })}
      </ul>
    );

  return (
    <Module title={t("bookings.closures.listTitle")}>
      {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}
      {cuerpo}
    </Module>
  );
}
