// Estado del calendario en la URL (`?view=`, `?day=`): se comparte y sobrevive a la recarga. Bajo 640 px la semana de
// siete columnas no cabe y se muestra el día. Base: useCalendarRange del MVP, sin almacenamiento local ni hora fija.
import { useCallback } from "react";
import { useSearchParams } from "react-router";
import { useMediaQuery } from "../../app/useMediaQuery";
import { CALENDAR_VIEWS, navigate, rangeTitle, visibleDays, visibleRange, type CalendarView } from "./calendar";

const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

export function useCalendarRange(today: string, tz: string) {
  const [params, setParams] = useSearchParams();
  const narrow = useMediaQuery("(max-width: 639px)");
  const pedida = params.get("view") as CalendarView | null;
  const elegida: CalendarView = pedida && CALENDAR_VIEWS.includes(pedida) ? pedida : "month";
  const view: CalendarView = narrow && elegida === "week" ? "day" : elegida;
  const dia = params.get("day");
  const anchor = dia && DATE_RE.test(dia) && !Number.isNaN(Date.parse(dia)) ? dia : today;

  const goTo = useCallback(
    (date: string, v?: CalendarView) =>
      setParams(
        (p) => {
          const n = new URLSearchParams(p);
          if (date === today) n.delete("day");
          else n.set("day", date);
          if (v === "month") n.delete("view");
          else if (v) n.set("view", v);
          return n;
        },
        { replace: true },
      ),
    [setParams, today],
  );

  return {
    view,
    anchor,
    days: visibleDays(view, anchor),
    title: rangeTitle(view, anchor),
    ...visibleRange(view, anchor, tz),
    weekAvailable: !narrow,
    goTo,
    setView: (v: CalendarView) => goTo(anchor, v),
    prev: () => goTo(navigate(view, anchor, -1)),
    next: () => goTo(navigate(view, anchor, 1)),
    goToday: () => goTo(today),
  };
}

export type CalendarRange = ReturnType<typeof useCalendarRange>;
