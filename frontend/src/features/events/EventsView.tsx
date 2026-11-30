// Vista `/events` (FE-10, FE-11, IND-18): calendario del espacio activo en mes, semana o día, próximos eventos con
// cupo, inscripción y lista de espera, exportación a iCalendar y, para el personal, alta y edición de eventos.
import { CalendarDays, Download, Plus, TriangleAlert } from "lucide-react";
import { useState, type ReactNode } from "react";
import { useSearchParams } from "react-router";
import { SPACE_PARAM } from "../../app/useSpaces";
import { useMe } from "../../app/useSession";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { PageHeader } from "../../components/ui/PageHeader";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { eventsMessages } from "../../i18n/es/events";
import { cn } from "../../lib/cn";
import { usePrefs } from "../../theme/usePrefs";
import { useBookingSpace, useNow, usePolicy } from "../bookings/hooks";
import { bookingsMessages } from "../bookings/messages";
import { addDays, zonedInstant, zoneDate } from "../bookings/model";
import { useMyWaitlist } from "../bookings/waitlist";
import { OfferBanner } from "../bookings/WaitlistPanel";
import { eventsIcsUrl, type SpaceEvent } from "./api";
import { periodRange, toItems } from "./calendar";
import { CalendarShell } from "./CalendarShell";
import { EventForm } from "./EventForm";
import { EventSheet } from "./EventSheet";
import { useCalendar, useEvents, useMyRegistrations } from "./hooks";
import { PeriodSummary } from "./PeriodSummary";
import { UpcomingList } from "./UpcomingList";
import { useCalendarRange } from "./useCalendarRange";

registerMessages(bookingsMessages);
registerMessages(eventsMessages);

// Desde `xl` la vista llena el alto de la ventana: el calendario crece y la columna derecha no lo estira.
const SECTION = "flex min-w-0 flex-col gap-(--gap) xl:min-h-full";
const GRID = "grid gap-(--gap) xl:flex-auto xl:grid-cols-[minmax(0,1fr)_20rem]";

/** Ventana de «próximos eventos»: la semana pasada (para revisar la asistencia) y los seis meses siguientes. */
const BACK_DAYS = 7;
const AHEAD_DAYS = 180;

function Header({ spaceName, actions }: { spaceName?: string; actions?: ReactNode }) {
  return (
    <PageHeader
      title={t("events.title")}
      description={spaceName ? t("events.subtitle", { space: spaceName }) : undefined}
      actions={actions}
      className="mb-0"
    />
  );
}

interface WorkspaceProps {
  spaceId: string;
  slug: string;
  spaceName: string;
  tz: string;
}

function Workspace({ spaceId, slug, spaceName, tz }: WorkspaceProps) {
  const { role } = useMe();
  const staff = role === "operator" || role === "admin";
  const hour12 = usePrefs().hourFormat === "12h";
  const now = useNow();
  const today = zoneDate(now, tz);
  const [params, setParams] = useSearchParams();
  const cal = useCalendarRange(today, tz);
  const calendario = useCalendar(spaceId, cal.from, cal.to);
  const desde = zonedInstant(addDays(today, -BACK_DAYS), "00:00", tz);
  const hasta = zonedInstant(addDays(today, AHEAD_DAYS), "00:00", tz);
  const proximos = useEvents(spaceId, desde, hasta);
  // Los eventos del periodo visible completan la lista: así un evento antiguo o lejano también abre su detalle.
  const delPeriodo = useEvents(spaceId, cal.from, cal.to);
  const mias = useMyRegistrations();
  const espera = useMyWaitlist();
  const politica = usePolicy(spaceId);
  const [formulario, setFormulario] = useState<{ event: SpaceEvent | null } | null>(null);

  const abierto = params.get("event");
  const abrir = (eventId: string | null) =>
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        if (eventId) n.set("event", eventId);
        else n.delete("event");
        return n;
      },
      { replace: true },
    );
  const todos = [...(proximos.data ?? []), ...(delPeriodo.data ?? [])];
  const evento = abierto ? (todos.find((e) => e.event_id === abierto) ?? null) : null;
  const elementos = toItems(calendario.data);
  const inscritos = new Set((mias.data ?? []).filter((r) => r.status === "registered").map((r) => r.event_id));

  return (
    <>
      <Header
        spaceName={spaceName}
        actions={
          <>
            <Button asChild variant="outline">
              <a href={eventsIcsUrl(spaceId)} download>
                <Download size={14} aria-hidden="true" />
                {t("events.ics")}
              </a>
            </Button>
            {staff ? (
              <Button onClick={() => setFormulario({ event: null })}>
                <Plus size={14} aria-hidden="true" />
                {t("events.new")}
              </Button>
            ) : null}
          </>
        }
      />
      <OfferBanner tz={tz} now={now} />
      <div className={cn(GRID, "min-w-0")}>
        <CalendarShell
          cal={cal}
          items={elementos}
          status={calendario.status}
          fetching={calendario.isFetching}
          today={today}
          now={now}
          tz={tz}
          hour12={hour12}
          bookHref={(d) =>
            d >= today
              ? `/bookings?${new URLSearchParams({ [SPACE_PARAM]: slug, ...(d === today ? {} : { day: d }) })}`
              : null
          }
          onRetry={() => void calendario.refetch()}
          onOpenEvent={abrir}
        />
        <aside className="relative min-w-0">
          <div className="flex flex-col gap-(--gap) xl:absolute xl:inset-0">
            <UpcomingList
              events={proximos.data ?? []}
              registered={inscritos}
              status={proximos.status}
              tz={tz}
              hour12={hour12}
              now={now}
              onRetry={() => void proximos.refetch()}
              onOpen={abrir}
              className="xl:min-h-0 xl:shrink xl:overflow-y-auto"
            />
            <PeriodSummary
              view={cal.view}
              items={elementos}
              period={periodRange(cal.view, cal.anchor, tz)}
              status={calendario.status}
              tz={tz}
              hour12={hour12}
              now={now}
              onOpenDay={(d) => cal.goTo(d, "day")}
              compact={(proximos.data?.length ?? 0) > 3}
              className="xl:max-h-[65%] xl:shrink-0 xl:overflow-y-auto"
            />
          </div>
        </aside>
      </div>
      <EventSheet
        event={evento}
        missing={Boolean(abierto) && !evento && proximos.status !== "pending" && delPeriodo.status !== "pending"}
        spaceId={spaceId}
        tz={tz}
        hour12={hour12}
        now={now}
        staff={staff}
        waitlistEnabled={politica.data?.waitlist_enabled ?? false}
        registrations={mias.data ?? []}
        waitlist={espera.data ?? []}
        onClose={() => abrir(null)}
        onEdit={(e) => {
          abrir(null);
          setFormulario({ event: e });
        }}
      />
      {formulario ? (
        <EventForm
          spaceId={spaceId}
          tz={tz}
          today={today}
          event={formulario.event}
          onClose={() => setFormulario(null)}
          onSaved={(id) => {
            setFormulario(null);
            if (id) abrir(id);
          }}
        />
      ) : null}
    </>
  );
}

export default function EventsView() {
  const { space, status, refetch, tz, detailReady } = useBookingSpace();
  const cargando = status === "pending" || Boolean(space && !detailReady);

  if (space && !cargando && status !== "error")
    return (
      <section className={SECTION}>
        <Workspace key={space.space_id} spaceId={space.space_id} slug={space.slug} spaceName={space.name} tz={tz} />
      </section>
    );

  let cuerpo;
  if (cargando)
    cuerpo = (
      <>
        <div aria-hidden="true" className={GRID}>
          <Skeleton className="h-[36rem] xl:h-auto xl:min-h-[36rem]" />
          <Skeleton className="h-64" />
        </div>
        <span className="sr-only" role="status">
          {t("state.loading")}
        </span>
      </>
    );
  else if (status === "error")
    cuerpo = (
      <EmptyState
        icon={TriangleAlert}
        title={t("events.loadError.title")}
        hint={t("events.loadError.hint")}
        action={<Button onClick={() => void refetch()}>{t("state.retry")}</Button>}
      />
    );
  else cuerpo = <EmptyState icon={CalendarDays} title={t("events.noSpace.title")} hint={t("events.noSpace.hint")} />;

  return (
    <section className={SECTION}>
      <Header spaceName={space?.name} />
      {cuerpo}
    </section>
  );
}
