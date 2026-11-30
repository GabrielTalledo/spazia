// Marco del calendario: anterior, siguiente, hoy, título del periodo, vistas mes, semana y día, leyenda y la vista
// activa. No consulta datos. Base: CalendarShell del MVP, con las pestañas del sistema en lugar de ToggleGroup.
import { ChevronLeft, ChevronRight, LoaderCircle, TriangleAlert } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "../../components/ui/Tabs";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { ModuleNote } from "../../routes/panel/Module";
import { CALENDAR_VIEWS, type CalendarView, type CalItem } from "./calendar";
import { DayView } from "./DayView";
import { KIND_META, KINDS } from "./kinds";
import { MonthView } from "./MonthView";
import type { CalendarRange } from "./useCalendarRange";
import { WeekView } from "./WeekView";

const VIEW_LABEL: Record<CalendarView, Key> = {
  month: "events.view.month",
  week: "events.view.week",
  day: "events.view.day",
};

interface Props {
  cal: CalendarRange;
  items: CalItem[];
  status: "pending" | "error" | "success";
  fetching: boolean;
  today: string;
  now: number;
  tz: string;
  hour12: boolean;
  bookHref: (date: string) => string | null;
  onRetry: () => void;
  onOpenEvent: (eventId: string) => void;
}

export function CalendarShell(p: Props) {
  const { cal } = p;
  const label = t("events.calendar.label", { range: cal.title });
  const grid = {
    days: cal.days,
    today: p.today,
    now: p.now,
    items: p.items,
    tz: p.tz,
    hour12: p.hour12,
    label,
    onOpenEvent: p.onOpenEvent,
  };

  let vista;
  if (p.status === "pending")
    vista = <Skeleton className="h-[33rem] rounded-card xl:h-auto xl:min-h-[33rem] xl:flex-auto" />;
  else if (p.status === "error")
    vista = (
      <div className="flex gap-2 rounded-card border border-border bg-surface p-(--pad-card)">
        <TriangleAlert size={16} aria-hidden="true" className="mt-2 text-fg-3" />
        <ModuleNote
          title={t("events.loadError.title")}
          hint={t("events.loadError.hint")}
          action={
            <Button variant="outline" onClick={p.onRetry}>
              {t("state.retry")}
            </Button>
          }
        />
      </div>
    );
  else if (cal.view === "month")
    vista = (
      <MonthView
        {...grid}
        anchor={cal.anchor}
        onOpenDay={(d) => cal.goTo(d, "day")}
        onMoveAnchor={(d) => cal.goTo(d)}
      />
    );
  else if (cal.view === "week") vista = <WeekView {...grid} onOpenDay={(d) => cal.goTo(d, "day")} />;
  else vista = <DayView {...grid} bookHref={p.bookHref(cal.anchor)} />;

  return (
    <section aria-label={t("events.calendar.title")} className="flex min-w-0 flex-col">
      <Tabs value={cal.view} onValueChange={(v) => cal.setView(v as CalendarView)} className="gap-2 xl:flex-auto">
        <div className="flex flex-wrap items-center gap-2">
          <div className="flex items-center gap-1">
            <Button variant="outline" size="icon" onClick={cal.prev} aria-label={t("events.prev")}>
              <ChevronLeft size={14} aria-hidden="true" />
            </Button>
            <Button variant="outline" size="icon" onClick={cal.next} aria-label={t("events.next")}>
              <ChevronRight size={14} aria-hidden="true" />
            </Button>
            <Button variant="outline" onClick={cal.goToday}>
              {t("events.today")}
            </Button>
          </div>
          <h2
            className="order-last w-full min-w-0 text-base font-semibold text-fg first-letter:uppercase sm:order-none sm:w-auto sm:flex-1"
            aria-live="polite"
          >
            {cal.title}
          </h2>
          {/* El indicador reserva su lugar: aparecer no desplaza la barra. */}
          <span className="size-4" role="status">
            {p.fetching && p.status === "success" ? (
              <>
                <LoaderCircle size={16} aria-hidden="true" className="text-fg-3 motion-safe:animate-spin" />
                <span className="sr-only">{t("events.refreshing")}</span>
              </>
            ) : null}
          </span>
          <TabsList aria-label={t("events.view.label")} className="ml-auto">
            {CALENDAR_VIEWS.filter((v) => v !== "week" || cal.weekAvailable).map((v) => (
              <TabsTrigger key={v} value={v}>
                {t(VIEW_LABEL[v])}
              </TabsTrigger>
            ))}
          </TabsList>
        </div>
        <ul aria-label={t("events.legend")} className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-fg-2">
          {KINDS.map((k) => {
            const Icono = KIND_META[k].icon;
            return (
              <li key={k} className="flex items-center gap-1">
                <span aria-hidden="true" className={cn("size-2 rounded-full", KIND_META[k].dot)} />
                <Icono size={12} aria-hidden="true" />
                {t(KIND_META[k].label)}
              </li>
            );
          })}
        </ul>
        <TabsContent value={cal.view} className="datum-flash flex flex-auto flex-col">
          {vista}
        </TabsContent>
      </Tabs>
    </section>
  );
}
