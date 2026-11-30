// Elemento del calendario en dos densidades: `block` (rejilla horaria) y `compact` (mes, una línea). Solo los eventos
// se abren; reservas y cierres se leen. Base: EventChip del MVP, sin nombres de otras personas (INV-05).
import { cn } from "../../lib/cn";
import type { CalItem } from "./calendar";
import { rangeLabel } from "./schedule";
import { itemTitle, KIND_META } from "./kinds";
import { formatTime } from "../bookings/model";
import { t } from "../../i18n";

interface Props {
  item: CalItem;
  tz: string;
  hour12: boolean;
  variant?: "block" | "compact";
  onOpen?: (eventId: string) => void;
  className?: string;
}

export function EventChip({ item, tz, hour12, variant = "block", onOpen, className }: Props) {
  const meta = KIND_META[item.kind];
  const Icono = meta.icon;
  const titulo = itemTitle(item);
  const hora = rangeLabel(item.fromMs, item.toMs, tz, hour12);
  const tipo = t(meta.label);
  const contenido =
    variant === "block" ? (
      <>
        <span className="flex min-w-0 items-center gap-1 font-medium">
          <Icono size={12} aria-hidden="true" className="shrink-0" />
          <span className="truncate">{titulo}</span>
        </span>
        <span className="num truncate text-fg-2">{hora}</span>
        {titulo === tipo ? null : <span className="sr-only">{`, ${tipo}`}</span>}
      </>
    ) : (
      <>
        <Icono size={12} aria-hidden="true" className="shrink-0" />
        <span className="num shrink-0 font-medium @max-[8.5rem]:sr-only">
          {formatTime(new Date(item.fromMs).toISOString(), tz, hour12)}
        </span>
        <span className="truncate @max-[8.5rem]:line-clamp-2 @max-[8.5rem]:hyphens-auto @max-[8.5rem]:whitespace-normal">
          {titulo}
        </span>
        {titulo === tipo ? null : <span className="sr-only">{`, ${tipo}`}</span>}
      </>
    );
  const clases = cn(
    "flex min-w-0 overflow-hidden rounded-inner border-l-[3px] text-left text-xs leading-tight text-fg",
    variant === "block"
      ? "flex-col items-start gap-0.5 px-1.5 py-1"
      : "@container min-h-6 items-center gap-1 px-1 py-0.5",
    meta.chip,
    className,
  );
  const evento = item.eventId;
  return item.kind === "event" && evento && onOpen ? (
    <button
      type="button"
      title={`${titulo}, ${hora}`}
      onClick={() => onOpen(evento)}
      className={cn(
        clases,
        "cursor-pointer transition-transform duration-(--dur-fast) ease-spazia hover:underline motion-safe:active:scale-[0.97]",
      )}
    >
      {contenido}
    </button>
  ) : (
    <div title={`${titulo}, ${hora}`} className={clases}>
      {contenido}
    </div>
  );
}
