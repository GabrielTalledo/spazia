// Presentación de los tipos de elemento del calendario: color, icono y palabra (el color nunca va solo, WCAG 1.4.1).
// Base: lib/kinds del MVP, ampliado a reserva propia, ocupado y cierre.
import { Lock, PartyPopper, UserRound, Wrench, type LucideIcon } from "lucide-react";
import { t, type Key } from "../../i18n";
import type { CalItem, ItemKind } from "./calendar";

export interface KindMeta {
  label: Key;
  icon: LucideIcon;
  /** Fondo suave y borde izquierdo del elemento. */
  chip: string;
  /** Punto de color para la leyenda. */
  dot: string;
}

export const KIND_META: Record<ItemKind, KindMeta> = {
  event: { label: "events.kind.event", icon: PartyPopper, chip: "border-accent bg-accent-soft", dot: "bg-accent" },
  mine: { label: "events.kind.mine", icon: UserRound, chip: "border-ok bg-ok-bg", dot: "bg-ok" },
  reservation: { label: "events.kind.busy", icon: Lock, chip: "border-nodata bg-nodata-bg", dot: "bg-nodata" },
  closure: { label: "events.kind.closure", icon: Wrench, chip: "border-warn bg-warn-bg", dot: "bg-warn" },
};

export const KINDS: ItemKind[] = ["event", "mine", "reservation", "closure"];

export const itemTitle = (item: CalItem) => item.title || t(KIND_META[item.kind].label);
