// Vista mensual: las semanas de lunes a domingo que tocan el mes, con hasta 3 elementos por día (puntos de color en móvil). En pantallas
// anchas las semanas se reparten el alto de la ventana. Teclado: flechas ±1 y ±7 días, RePág y AvPág cambian de mes,
// Enter abre el día. Base: MonthView del MVP, sin librería de animación.
import { useEffect, useRef, useState, type KeyboardEvent } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { addDays, formatDay } from "../bookings/model";
import { weekdayName } from "../bookings/series";
import { addMonths, type CalItem } from "./calendar";
import { EventChip } from "./EventChip";
import { segmentOnDay } from "./schedule";
import { KIND_META } from "./kinds";

const MAX_CHIPS = 3;
const STEP: Record<string, number> = { ArrowRight: 1, ArrowLeft: -1, ArrowDown: 7, ArrowUp: -7 };

interface Props {
  days: string[];
  anchor: string;
  today: string;
  items: CalItem[];
  tz: string;
  hour12: boolean;
  label: string;
  onOpenDay: (date: string) => void;
  onOpenEvent: (eventId: string) => void;
  onMoveAnchor: (date: string) => void;
}

export function MonthView(p: Props) {
  // El foco lógico recuerda el ancla con la que se fijó: si el ancla cambia (botones de arriba), la sigue.
  const [foco, setFoco] = useState({ date: p.anchor, anchor: p.anchor });
  const enfocado = foco.anchor === p.anchor ? foco.date : p.anchor;
  // Día que el teclado pidió enfocar: al cambiar de mes se espera a que el ancla nueva llegue desde la dirección.
  const pedido = useRef<string | null>(null);
  const raiz = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (pedido.current !== enfocado) return;
    pedido.current = null;
    raiz.current?.querySelector<HTMLElement>(`[data-day="${enfocado}"]`)?.focus();
  }, [enfocado, p.days]);

  const teclado = (e: KeyboardEvent) => {
    const actual = (e.target as HTMLElement).closest<HTMLElement>("[data-day]")?.dataset.day;
    if (!actual) return;
    const destino =
      e.key in STEP
        ? addDays(actual, STEP[e.key])
        : e.key === "PageDown"
          ? addMonths(actual, 1)
          : e.key === "PageUp"
            ? addMonths(actual, -1)
            : null;
    if (!destino) return;
    e.preventDefault();
    pedido.current = destino;
    const mismoMes = destino.slice(0, 7) === p.anchor.slice(0, 7);
    setFoco({ date: destino, anchor: mismoMes ? p.anchor : destino });
    if (!mismoMes) p.onMoveAnchor(destino);
  };

  const semanas = Array.from({ length: p.days.length / 7 }, (_, i) => p.days.slice(i * 7, i * 7 + 7));

  return (
    <div
      ref={raiz}
      role="grid"
      aria-label={p.label}
      onKeyDown={teclado}
      className="flex min-w-0 flex-col overflow-hidden rounded-card border border-border bg-surface xl:flex-auto"
    >
      <div role="row" className="grid grid-cols-7 border-b border-border">
        {[1, 2, 3, 4, 5, 6, 7].map((d) => (
          <div key={d} role="columnheader" className="py-1.5 text-center text-xs font-medium text-fg-2 capitalize">
            <span aria-hidden="true">{weekdayName(d)}</span>
            <span className="sr-only">{weekdayName(d, "long")}</span>
          </div>
        ))}
      </div>
      {semanas.map((semana) => (
        <div key={semana[0]} role="row" className="grid grid-cols-7 border-b border-border last:border-b-0 xl:flex-1">
          {semana.map((dia) => {
            const lista = p.items.filter((i) => segmentOnDay(i, dia, p.tz) !== null);
            const delMes = dia.slice(0, 7) === p.anchor.slice(0, 7);
            const hoy = dia === p.today;
            const extra = lista.length - MAX_CHIPS;
            const cuenta =
              lista.length === 0
                ? t("events.day.empty")
                : lista.length === 1
                  ? t("events.day.one")
                  : t("events.day.other", { n: lista.length });
            return (
              <div
                key={dia}
                role="gridcell"
                aria-selected={dia === enfocado}
                className={cn(
                  "flex min-h-14 min-w-0 flex-col gap-0.5 border-l border-border p-0.5 first:border-l-0 sm:min-h-24 sm:p-1 xl:min-h-20",
                  !delMes && "bg-sunken",
                )}
              >
                <button
                  type="button"
                  data-day={dia}
                  tabIndex={dia === enfocado ? 0 : -1}
                  aria-current={hoy ? "date" : undefined}
                  onClick={() => p.onOpenDay(dia)}
                  className={cn(
                    "num flex size-7 items-center justify-center rounded-full text-sm transition-colors duration-(--dur-fast) ease-spazia hover:bg-hover",
                    delMes ? "text-fg" : "text-fg-2",
                    hoy && "bg-accent font-semibold text-on-accent hover:bg-accent-hover",
                  )}
                >
                  <span aria-hidden="true">{Number(dia.slice(8))}</span>
                  <span className="sr-only">{`${formatDay(dia, "long")}, ${cuenta}`}</span>
                </button>
                <div aria-hidden="true" className="flex flex-wrap gap-0.5 px-1 sm:hidden">
                  {lista.slice(0, 4).map((i) => (
                    <span key={i.key} className={cn("size-1.5 rounded-full", KIND_META[i.kind].dot)} />
                  ))}
                </div>
                <div className="hidden min-w-0 flex-col gap-0.5 sm:flex">
                  {lista.slice(0, MAX_CHIPS).map((i) => (
                    <EventChip
                      key={i.key}
                      item={i}
                      tz={p.tz}
                      hour12={p.hour12}
                      variant="compact"
                      onOpen={p.onOpenEvent}
                      className="w-full datum-flash"
                    />
                  ))}
                  {extra > 0 ? (
                    <button
                      type="button"
                      onClick={() => p.onOpenDay(dia)}
                      className="min-h-6 px-1 text-left text-xs font-medium text-fg-2 hover:text-fg"
                    >
                      {t("events.day.more", { n: extra })}
                    </button>
                  ) : null}
                </div>
              </div>
            );
          })}
        </div>
      ))}
    </div>
  );
}
