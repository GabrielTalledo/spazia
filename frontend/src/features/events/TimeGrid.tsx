// Rejilla horaria de las vistas semanal y diaria: una columna por día, elementos colocados por hora, los superpuestos
// lado a lado y la línea de la hora actual. De lectura: reservar se hace en «Reservas». Base: TimeGrid del MVP, sin
// arrastre ni librería de animación.
import { useEffect, useRef } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatDay, formatTime, wallTime, zonedInstant, zoneDate } from "../bookings/model";
import { gridBounds, lanes, type CalItem } from "./calendar";
import { EventChip } from "./EventChip";
import { segmentOnDay, type Segment } from "./schedule";

const PX_PER_HOUR = 48;
const PX_PER_MIN = PX_PER_HOUR / 60;

export interface TimeGridProps {
  days: string[];
  today: string;
  now: number;
  items: CalItem[];
  tz: string;
  hour12: boolean;
  label: string;
  onOpenEvent: (eventId: string) => void;
  onOpenDay?: (date: string) => void;
}

export function TimeGrid(p: TimeGridProps) {
  const columnas = p.days.map((dia) => {
    const tramos: { item: CalItem; seg: Segment }[] = [];
    for (const item of p.items) {
      const seg = segmentOnDay(item, dia, p.tz);
      if (seg) tramos.push({ item, seg });
    }
    return { dia, tramos, carriles: lanes(tramos.map((x) => x.seg)) };
  });
  const { startMin, endMin } = gridBounds(columnas.flatMap((c) => c.tramos.map((x) => x.seg)));
  const horas = Array.from({ length: (endMin - startMin) / 60 }, (_, i) => startMin / 60 + i);
  const [h, m] = wallTime(new Date(p.now).toISOString(), p.tz).split(":").map(Number);
  const ahora = h * 60 + m;
  const hoyVisible = p.days.includes(zoneDate(p.now, p.tz));
  const scroller = useRef<HTMLDivElement>(null);
  const primero = p.days[0];
  const primeraHora = Math.min(...columnas.flatMap((c) => c.tramos.map((x) => x.seg.startMin)), 1440);

  // Posición inicial: la hora de lo más temprano que hay que ver (el primer elemento o la hora actual), para que ningún
  // elemento quede cortado por arriba; sin nada, las 08:00.
  useEffect(() => {
    const el = scroller.current;
    if (!el) return;
    const primera = Math.min(primeraHora, hoyVisible ? ahora : 1440);
    const ref = Math.floor((primera === 1440 ? 480 : primera) / 60) * 60;
    el.scrollTop = Math.max(0, (ref - startMin) * PX_PER_MIN - 8);
    // Solo al cambiar de periodo o cuando llegan los datos; el paso del tiempo no mueve la vista.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [primero, p.days.length, primeraHora]);

  const plantilla = `3.5rem repeat(${p.days.length}, minmax(0, 1fr))`;
  const rotuloHora = (hora: number) =>
    formatTime(zonedInstant(primero, `${String(hora % 24).padStart(2, "0")}:00`, p.tz), p.tz, p.hour12);

  return (
    <div
      ref={scroller}
      role="region"
      aria-label={p.label}
      tabIndex={0}
      className="max-h-[40rem] overflow-auto rounded-card border border-border bg-surface xl:max-h-max xl:min-h-[32rem] xl:grow xl:basis-0"
    >
      <div
        className="sticky top-0 z-10 grid border-b border-border bg-surface"
        style={{ gridTemplateColumns: plantilla }}
      >
        <span />
        {p.days.map((dia) => {
          const contenido = (
            <>
              <span className="text-xs text-fg-2 capitalize">{formatDay(dia, "weekday")}</span>
              <span
                className={cn(
                  "num flex size-6 items-center justify-center rounded-full text-sm font-semibold",
                  dia === p.today ? "bg-accent text-on-accent" : "text-fg",
                )}
              >
                {formatDay(dia, "number")}
              </span>
            </>
          );
          return p.onOpenDay ? (
            <button
              key={dia}
              type="button"
              onClick={() => p.onOpenDay?.(dia)}
              className="flex flex-col items-center border-l border-border py-1 transition-colors duration-(--dur-fast) hover:bg-hover"
            >
              {contenido}
              <span className="sr-only">{`, ${t("events.openDay", { day: formatDay(dia, "long") })}`}</span>
            </button>
          ) : (
            <div key={dia} className="flex flex-col items-center border-l border-border py-1">
              {contenido}
            </div>
          );
        })}
      </div>
      <div className="grid" style={{ gridTemplateColumns: plantilla, height: horas.length * PX_PER_HOUR }}>
        <div aria-hidden="true">
          {horas.map((hora) => (
            <div key={hora} className="num pr-1 text-right text-xs text-fg-2" style={{ height: PX_PER_HOUR }}>
              {rotuloHora(hora)}
            </div>
          ))}
        </div>
        {columnas.map((c) => (
          <ul
            key={c.dia}
            aria-label={formatDay(c.dia, "long")}
            className={cn("relative min-w-0 border-l border-border", c.dia === p.today && "bg-hover/40")}
          >
            {horas.map((hora, i) => (
              <li
                key={hora}
                aria-hidden="true"
                className="absolute inset-x-0 border-t border-border"
                style={{ top: i * PX_PER_HOUR }}
              />
            ))}
            {c.tramos.map(({ item, seg }, i) => {
              const { lane, of } = c.carriles[i];
              return (
                <li
                  key={item.key}
                  className="absolute flex px-0.5 datum-flash"
                  style={{
                    top: (seg.startMin - startMin) * PX_PER_MIN,
                    height: Math.max(24, (seg.endMin - seg.startMin) * PX_PER_MIN - 1),
                    left: `${(lane / of) * 100}%`,
                    width: `${100 / of}%`,
                  }}
                >
                  <EventChip item={item} tz={p.tz} hour12={p.hour12} onOpen={p.onOpenEvent} className="size-full" />
                </li>
              );
            })}
            {c.dia === zoneDate(p.now, p.tz) && ahora >= startMin && ahora < endMin ? (
              <li
                aria-hidden="true"
                className="pointer-events-none absolute inset-x-0 h-px bg-critical"
                style={{ top: (ahora - startMin) * PX_PER_MIN }}
              >
                <span className="absolute -top-[3px] -left-1 size-[7px] rounded-full bg-critical" />
              </li>
            ) : null}
          </ul>
        ))}
      </div>
    </div>
  );
}
