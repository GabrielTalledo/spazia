// Vista `/bookings` (RF-10): reservar, mis reservas y, para operador y administrador, reservas del espacio, cierres y
// política. La sección activa y el día viven en la URL (`?tab=`, `?day=`). Base: features/reservas/index.tsx del MVP.
import { CalendarDays, TriangleAlert } from "lucide-react";
import { useRef, type KeyboardEvent } from "react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { SlotGridSkeleton } from "./SlotGrid";
import { useMe } from "../../app/useSession";
import { registerMessages, t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { BookTab } from "./BookTab";
import { ClosuresTab } from "./ClosuresTab";
import { useBookingSpace, useNow, usePolicy } from "./hooks";
import { bookingsMessages } from "./messages";
import { MineTab } from "./MineTab";
import { bookableDays, zoneDate } from "./model";
import { PolicyTab } from "./PolicyTab";
import { SpaceTab } from "./SpaceTab";
import { OfferBanner } from "./WaitlistPanel";

registerMessages(bookingsMessages);

type Tab = "book" | "mine" | "space" | "closures" | "policy";
const LABEL: Record<Tab, Key> = {
  book: "bookings.tab.book",
  mine: "bookings.tab.mine",
  space: "bookings.tab.space",
  closures: "bookings.tab.closures",
  policy: "bookings.tab.policy",
};
const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

export default function BookingsView() {
  const { role } = useMe();
  const personal = role === "operator" || role === "admin";
  const tabs: Tab[] = personal ? ["book", "mine", "space", "closures", "policy"] : ["book", "mine"];
  const [params, setParams] = useSearchParams();
  const pedida = params.get("tab") as Tab | null;
  const tab: Tab = pedida && tabs.includes(pedida) ? pedida : "book";
  const refs = useRef<Partial<Record<Tab, HTMLButtonElement | null>>>({});
  const now = useNow();
  const { space, status, refetch, capacity, tz, detailReady } = useBookingSpace();
  const politica = usePolicy(space?.space_id ?? "");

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
  const irA = (destino: Tab) => {
    poner({ tab: destino === "book" ? null : destino });
    refs.current[destino]?.focus();
  };
  const teclado = (e: KeyboardEvent, i: number) => {
    const paso = e.key === "ArrowRight" ? 1 : e.key === "ArrowLeft" ? -1 : 0;
    const extremo = e.key === "Home" ? tabs[0] : e.key === "End" ? tabs[tabs.length - 1] : null;
    if (!paso && !extremo) return;
    e.preventDefault();
    irA(extremo ?? tabs[(i + paso + tabs.length) % tabs.length]);
  };

  const encabezado = (
    <header className="flex flex-col gap-1">
      <h1 className="text-title text-fg">{t("bookings.title")}</h1>
      {space ? <p className="text-sm text-fg-2">{t("bookings.subtitle", { space: space.name })}</p> : null}
    </header>
  );

  if (status === "pending" || (space && (!detailReady || politica.status === "pending")))
    return (
      <section className="flex flex-col gap-(--gap)">
        {encabezado}
        {/* Esqueleto con la forma real: pestañas, cinta de días y rejilla con su resumen (sin salto de diseño, CLS). */}
        <div aria-hidden="true" className="flex flex-col gap-(--gap)">
          <Skeleton className="h-(--control-h) w-full max-w-md" />
          <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1fr)_20rem]">
            <div className="flex min-w-0 flex-col gap-(--gap)">
              <div className="flex gap-2 overflow-hidden">
                {Array.from({ length: 8 }, (_, i) => (
                  <Skeleton key={i} className="h-14 min-w-16" />
                ))}
              </div>
              <div className="rounded-card border border-border bg-surface p-(--pad-card)">
                <Skeleton className="mb-3 h-5 w-48" />
                <SlotGridSkeleton />
              </div>
            </div>
            <Skeleton className="h-48" />
          </div>
        </div>
        <span className="sr-only" role="status">
          {t("state.loading")}
        </span>
      </section>
    );
  if (status === "error" || politica.status === "error")
    return (
      <section className="flex flex-col gap-(--gap)">
        {encabezado}
        <EmptyState
          icon={TriangleAlert}
          title={t("bookings.loadError.title")}
          hint={t("bookings.loadError.hint")}
          action={
            <Button onClick={() => void (status === "error" ? refetch() : politica.refetch())}>
              {t("state.retry")}
            </Button>
          }
        />
      </section>
    );
  if (!space || !politica.data)
    return (
      <section className="flex flex-col gap-(--gap)">
        {encabezado}
        <EmptyState icon={CalendarDays} title={t("bookings.noSpace.title")} hint={t("bookings.noSpace.hint")} />
      </section>
    );

  const policy = politica.data;
  const today = zoneDate(now, tz);
  const pedido = params.get("day");
  const dias = bookableDays(today, policy.max_advance_days);
  const diaReserva = pedido && dias.includes(pedido) ? pedido : today;
  const diaEspacio = pedido && DATE_RE.test(pedido) ? pedido : today;

  return (
    <section className="flex min-w-0 flex-col gap-(--gap)">
      {encabezado}
      <OfferBanner tz={tz} now={now} />
      <div
        role="tablist"
        aria-label={t("bookings.tabs.label")}
        className="flex gap-1 overflow-x-auto border-b border-border"
      >
        {tabs.map((id, i) => (
          <button
            key={id}
            ref={(el) => {
              refs.current[id] = el;
            }}
            type="button"
            role="tab"
            id={`bk-tab-${id}`}
            aria-selected={tab === id}
            aria-controls="bk-panel"
            tabIndex={tab === id ? 0 : -1}
            onClick={() => irA(id)}
            onKeyDown={(e) => teclado(e, i)}
            className={cn(
              "h-(--control-h) shrink-0 border-b-2 px-3 text-base whitespace-nowrap transition-colors duration-(--dur-fast) ease-spazia",
              tab === id ? "border-accent font-medium text-fg" : "border-transparent text-fg-2 hover:text-fg",
            )}
          >
            {t(LABEL[id])}
          </button>
        ))}
      </div>
      <div role="tabpanel" id="bk-panel" aria-labelledby={`bk-tab-${tab}`} className="min-w-0">
        {tab === "book" ? (
          <BookTab
            key={space.space_id}
            space={space}
            tz={tz}
            capacity={capacity}
            policy={policy}
            today={today}
            day={diaReserva}
            now={now}
            onDay={(d) => poner({ day: d === today ? null : d })}
            onMine={() => irA("mine")}
          />
        ) : tab === "mine" ? (
          <MineTab spaceId={space.space_id} policy={policy} tz={tz} now={now} onBook={() => irA("book")} />
        ) : tab === "space" ? (
          <SpaceTab
            spaceId={space.space_id}
            tz={tz}
            now={now}
            day={diaEspacio}
            onDay={(d) => poner({ day: d === today ? null : d })}
            arrivals={policy.check_in_required ?? false}
          />
        ) : tab === "closures" ? (
          <ClosuresTab key={space.space_id} spaceId={space.space_id} tz={tz} now={now} today={today} />
        ) : (
          <PolicyTab key={space.space_id} spaceId={space.space_id} policy={policy} />
        )}
      </div>
    </section>
  );
}
