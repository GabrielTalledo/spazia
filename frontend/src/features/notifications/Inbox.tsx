// Bandeja del centro de notificaciones (FE-36): filas de una línea agrupadas por día, lectura individual al abrir y masiva
// hasta el instante en que se pide (no marca lo que llega mientras se lee), detalle lateral con enlace al origen.
// Base: NotificationCenter del MVP (feat/panel-moderno), llevado de ventana emergente a vista con detalle (DLT-029).
import { useQueryClient } from "@tanstack/react-query";
import { CheckCheck, Inbox as InboxIcon, RotateCw, TriangleAlert } from "lucide-react";
import { useMemo, useState, type ReactNode } from "react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useLiveEvent } from "../../live/LiveProvider";
import { useNow } from "../../routes/panel/hooks/useNow";
import type { Notification } from "./api";
import { useInbox, useMarkAllRead, useMarkRead, nkeys } from "./hooks";
import { InboxDetail } from "./InboxDetail";
import { KIND, groupByDay, unreadCount } from "./model";
import { FallbackIcon, KIND_ICON, Toast } from "./parts";
import { formatClock, localizeTimes } from "../../lib/datetime";

type Role = "user" | "operator" | "admin";

export function Inbox({
  role,
  slugOf,
  nameOf,
  aside,
}: {
  role: Role;
  slugOf: (id: string) => string | undefined;
  nameOf: (id: string) => string | undefined;
  /** Módulos de la columna lateral bajo el detalle (p. ej. «Cómo te avisamos»). */
  aside?: ReactNode;
}) {
  const [params, setParams] = useSearchParams();
  const soloSinLeer = params.get("show") === "unread";
  const elegida = params.get("n");
  const qc = useQueryClient();
  const bandeja = useInbox(soloSinLeer);
  const leer = useMarkRead();
  const leerTodas = useMarkAllRead();
  const now = useNow();
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  useLiveEvent("alert", () => void qc.invalidateQueries({ queryKey: nkeys.inbox }));

  const items = useMemo(() => bandeja.data?.pages.flatMap((p) => p.items) ?? [], [bandeja.data]);
  // Sin memoria: el rótulo de cada día depende del formato de fecha elegido (FE-95).
  const grupos = groupByDay(items, now);
  const sinLeer = unreadCount(items);
  const actual = items.find((n) => n.notification_id === elegida) ?? null;

  const poner = (cambio: Record<string, string | null>) =>
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        for (const [k, v] of Object.entries(cambio)) {
          if (v === null) n.delete(k);
          else n.set(k, v);
        }
        return n;
      },
      { replace: true },
    );
  const abrir = (n: Notification) => {
    poner({ n: n.notification_id });
    if (!n.read_at)
      leer.mutate(n.notification_id, { onError: () => setAviso({ text: t("notif.error.action"), error: true }) });
  };
  const marcarTodas = () =>
    leerTodas.mutate(new Date().toISOString(), {
      onSuccess: (r) =>
        setAviso({ text: r.updated ? t("notif.markAll.done", { n: r.updated }) : t("notif.markAll.none") }),
      onError: () => setAviso({ text: t("notif.error.action"), error: true }),
    });

  return (
    <div className="flex min-h-0 flex-col gap-(--gap) lg:flex-1">
      <div className="flex flex-wrap items-center gap-2">
        <div
          role="radiogroup"
          aria-label={t("notif.filter.label")}
          className="flex rounded-control border border-border p-0.5"
        >
          {(["all", "unread"] as const).map((f) => {
            const activo = (f === "unread") === soloSinLeer;
            return (
              <button
                key={f}
                type="button"
                role="radio"
                aria-checked={activo}
                onClick={() => poner({ show: f === "unread" ? "unread" : null })}
                className={cn(
                  "h-7 rounded-[calc(var(--radius-control)-2px)] px-3 text-sm transition-colors duration-(--dur-fast) ease-spazia",
                  activo ? "bg-accent-soft font-medium text-fg" : "text-fg-2 hover:bg-hover hover:text-fg",
                )}
              >
                {t(f === "unread" ? "notif.filter.unread" : "notif.filter.all")}
              </button>
            );
          })}
        </div>
        <span className="num text-sm text-fg-2" aria-live="polite">
          {sinLeer ? t("notif.unread", { n: sinLeer }) : t("notif.unread.none")}
        </span>
        <span className="flex-1" />
        <Button variant="outline" onClick={marcarTodas} disabled={sinLeer === 0 || leerTodas.isPending}>
          <CheckCheck size={14} aria-hidden="true" />
          {t("notif.markAll")}
        </Button>
      </div>
      <Toast text={aviso?.text ?? null} error={aviso?.error} />
      {/* Desde lg la vista ocupa el alto disponible: la lista se desplaza por dentro y la lateral (360 px) lleva el
          detalle a todo el alto con sus módulos debajo (H5 de la crítica de F6). */}
      <div className="grid min-h-0 gap-(--gap) lg:flex-1 lg:grid-cols-[minmax(0,1fr)_360px]">
        <div className="min-w-0 rounded-card border border-border bg-surface shadow-card lg:min-h-0 lg:overflow-y-auto lg:overscroll-contain">
          {bandeja.status === "pending" ? (
            <div aria-hidden="true" className="grid gap-1 p-2">
              {[0, 1, 2, 3, 4, 5].map((i) => (
                <Skeleton key={i} className="h-7" />
              ))}
            </div>
          ) : bandeja.status === "error" ? (
            <EmptyState
              icon={TriangleAlert}
              title={t("notif.error.title")}
              hint={t("notif.error.hint")}
              action={<Button onClick={() => void bandeja.refetch()}>{t("state.retry")}</Button>}
            />
          ) : items.length === 0 ? (
            <EmptyState
              icon={InboxIcon}
              title={t(soloSinLeer ? "notif.empty.unreadTitle" : "notif.empty.title")}
              hint={t(soloSinLeer ? "notif.empty.unreadHint" : "notif.empty.hint")}
            />
          ) : (
            <div aria-label={t("notif.list.label")} role="region" className="flex flex-col">
              {grupos.map((g) => (
                <div key={g.key} className="flex flex-col">
                  <h3 className="sticky top-0 z-10 border-b border-border bg-sunken px-3 py-1 text-xs font-medium text-fg-2 first-letter:uppercase">
                    {t(g.label.key, g.label.params)}
                  </h3>
                  <ul className="flex flex-col divide-y divide-border">
                    {g.items.map((n) => (
                      <li key={n.notification_id}>
                        <Row
                          n={n}
                          selected={n.notification_id === elegida}
                          space={nameOf(n.space_id ?? "")}
                          onOpen={() => abrir(n)}
                        />
                      </li>
                    ))}
                  </ul>
                </div>
              ))}
              {bandeja.hasNextPage ? (
                <div className="border-t border-border p-2">
                  <Button
                    variant="ghost"
                    onClick={() => void bandeja.fetchNextPage()}
                    disabled={bandeja.isFetchingNextPage}
                  >
                    <RotateCw
                      size={14}
                      aria-hidden="true"
                      className={cn(bandeja.isFetchingNextPage && "motion-safe:animate-spin")}
                    />
                    {t("notif.more")}
                  </Button>
                </div>
              ) : null}
            </div>
          )}
        </div>
        <div className="flex min-h-0 min-w-0 flex-col gap-(--gap)">
          <InboxDetail
            n={actual}
            role={role}
            slugOf={slugOf}
            spaceName={actual?.space_id ? nameOf(actual.space_id) : undefined}
            onClose={() => poner({ n: null })}
          />
          {aside}
        </div>
      </div>
    </div>
  );
}

function Row({
  n,
  selected,
  space,
  onOpen,
}: {
  n: Notification;
  selected: boolean;
  space?: string;
  onOpen: () => void;
}) {
  const Icono = KIND_ICON[n.source_kind] ?? FallbackIcon;
  const nueva = !n.read_at;
  return (
    <button
      type="button"
      onClick={onOpen}
      aria-current={selected ? "true" : undefined}
      className={cn(
        "flex min-h-8 w-full min-w-0 items-center gap-2 border-l-2 px-3 py-1 text-left transition-colors duration-(--dur-fast) ease-spazia hover:bg-hover focus-visible:relative",
        selected ? "border-l-accent bg-accent-soft" : "border-l-transparent",
      )}
    >
      <span
        className={cn("size-1.5 shrink-0 rounded-full", nueva ? "bg-accent" : "bg-transparent")}
        aria-hidden="true"
      />
      {nueva ? <span className="sr-only">{t("notif.unreadDot")}</span> : null}
      <Icono size={14} aria-hidden="true" className="shrink-0 text-fg-3" />
      <span className="sr-only">{t(KIND[n.source_kind])}</span>
      <span
        className={cn("min-w-0 flex-1 truncate text-sm", nueva ? "font-medium text-fg" : "text-fg-2")}
        title={localizeTimes(n.title)}
      >
        {localizeTimes(n.title)}
      </span>
      {n.stage === "escalation" ? (
        <span className="shrink-0 rounded-chip bg-warn-bg px-1.5 py-0.5 text-xs font-medium text-warn-fg">
          {t("notif.escalated")}
        </span>
      ) : null}
      {/* Columna fija del espacio: las horas quedan alineadas aunque un aviso general no tenga espacio. */}
      <span className="w-36 shrink-0 truncate text-right text-xs text-fg-3 max-sm:hidden">{space ?? ""}</span>
      <span className="num shrink-0 text-xs text-fg-2">{formatClock(n.created_at)}</span>
    </button>
  );
}
