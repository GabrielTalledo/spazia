// Rejilla de franjas del día (FE-01, FE-22): cada franja dice su estado con palabra y color, y su condición esperada.
// Solo las libres son botones; las demás se leen pero no se eligen. Base: rejilla de horas del BookingWizard del MVP.
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import type { Closure, Reservation, Slot } from "./api";
import { LEVEL_KEY } from "./BookSide";
import { LEVEL_TONE, type Tone } from "./model";
import { Tag } from "./parts";

export type View = "free" | "reserved" | "mine" | "closed" | "maintenance" | "environmental" | "event" | "past";

export const VIEW: Record<View, { key: Key; cls: string }> = {
  free: {
    key: "bookings.slot.free",
    cls: "border-border-strong border-l-4 border-l-ok bg-surface text-fg hover:bg-hover",
  },
  reserved: { key: "bookings.slot.reserved", cls: "border-dashed border-border bg-sunken text-fg-3" },
  mine: { key: "bookings.slot.mine", cls: "border-accent bg-accent-soft text-fg" },
  closed: { key: "bookings.slot.closed", cls: "border-warn bg-warn-bg text-warn-fg" },
  maintenance: { key: "bookings.slot.maintenance", cls: "border-warn bg-warn-bg text-warn-fg" },
  environmental: { key: "bookings.slot.environmental", cls: "border-warn bg-warn-bg text-warn-fg" },
  event: { key: "bookings.slot.event", cls: "border-border bg-accent-soft text-fg-2" },
  past: { key: "bookings.slot.past", cls: "border-border bg-sunken text-fg-3" },
};

export const LEGEND: { view: View; tone: Tone }[] = [
  { view: "free", tone: "ok" },
  { view: "reserved", tone: "nodata" },
  { view: "mine", tone: "accent" },
  { view: "maintenance", tone: "warn" },
  { view: "event", tone: "accent" },
];

const overlaps = (a: { starts_at: string; ends_at: string }, b: { starts_at: string; ends_at: string }) =>
  Date.parse(a.starts_at) < Date.parse(b.ends_at) && Date.parse(a.ends_at) > Date.parse(b.starts_at);

export function viewOf(s: Slot, ahora: number, mias: Reservation[], cierres: Closure[]): View {
  if (s.status === "reserved" && mias.some((r) => overlaps(r, s))) return "mine";
  if (s.status === "closed") {
    const c = cierres.find((x) => overlaps(x, s));
    return c?.reason === "maintenance" ? "maintenance" : c?.reason === "environmental" ? "environmental" : "closed";
  }
  if (s.status === "event") return "event";
  if (Date.parse(s.starts_at) <= ahora) return "past";
  return s.status === "free" ? "free" : "reserved";
}

interface Props {
  slots: Slot[];
  views: View[];
  start: number | null;
  count: number;
  hora: (iso: string) => string;
  onPick: (i: number) => void;
}

export function SlotGrid({ slots, views, start, count, hora, onPick }: Props) {
  return (
    <ul aria-label={t("bookings.slots.label")} className="grid grid-cols-2 gap-2 sm:grid-cols-3 xl:grid-cols-4">
      {slots.map((s, i) => {
        const v = views[i];
        const elegida = start !== null && i >= start && i < start + Math.max(count, 1);
        const nivel = s.expected_condition?.level ?? null;
        const tiempo = `${hora(s.starts_at)} – ${hora(s.ends_at)}`;
        const aria = nivel
          ? t("bookings.slot.ariaCondition", { time: tiempo, status: t(VIEW[v].key), level: t(LEVEL_KEY[nivel]) })
          : t("bookings.slot.aria", { time: tiempo, status: t(VIEW[v].key) });
        const contenido = (
          <>
            <span className="num text-sm font-semibold">{hora(s.starts_at)}</span>
            <span className={cn("text-xs", elegida ? "text-on-accent" : "")}>
              {elegida ? t("bookings.slot.selected") : t(VIEW[v].key)}
            </span>
            {nivel && v !== "past" ? (
              <Tag tone={LEVEL_TONE[nivel]} className="mt-0.5 self-start">
                {t(LEVEL_KEY[nivel])}
              </Tag>
            ) : null}
          </>
        );
        const base =
          "flex min-h-16 w-full flex-col items-start gap-0.5 rounded-inner border p-2 text-left transition-[background-color,border-color,transform] duration-(--dur-fast) ease-spazia";
        return (
          <li key={s.starts_at}>
            {v === "free" ? (
              <button
                type="button"
                aria-pressed={elegida}
                aria-label={aria}
                onClick={() => onPick(i)}
                className={cn(
                  base,
                  "motion-safe:active:scale-[0.98]",
                  elegida ? "border-accent bg-accent text-on-accent hover:bg-accent-hover" : VIEW.free.cls,
                )}
              >
                {contenido}
              </button>
            ) : (
              <div aria-label={aria} role="group" className={cn(base, VIEW[v].cls)}>
                {contenido}
              </div>
            )}
          </li>
        );
      })}
    </ul>
  );
}

export function Legend() {
  return (
    <div className="flex flex-col gap-1 border-t border-border pt-2">
      <ul aria-label={t("bookings.legend.label")} className="flex flex-wrap gap-1.5">
        {LEGEND.map((l) => (
          <li key={l.view}>
            <Tag tone={l.tone}>{t(VIEW[l.view].key)}</Tag>
          </li>
        ))}
      </ul>
      <p className="text-xs text-fg-3">{t("bookings.legend.condition")}</p>
    </div>
  );
}
