// Control de modo (FE-59): grupo de opciones nativo (flechas y lector de pantalla sin dependencias) con icono y palabra.
import { CalendarDays, Sun, Wrench } from "lucide-react";
import { useId } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import type { NodeMode } from "./fleetApi";

export const MODES: readonly NodeMode[] = ["normal", "event", "maintenance"];
export const MODE_ICON = { normal: Sun, event: CalendarDays, maintenance: Wrench } as const;

interface Props {
  label: string;
  value: NodeMode;
  onChange: (m: NodeMode) => void;
  disabled?: boolean;
}

export function ModeSelector({ label, value, onChange, disabled }: Props) {
  const nombre = useId();
  return (
    <fieldset className="min-w-0" disabled={disabled}>
      <legend className="sr-only">{label}</legend>
      <div className="inline-flex max-w-full flex-wrap gap-0.5 rounded-control bg-sunken p-0.5">
        {MODES.map((m) => {
          const Icono = MODE_ICON[m];
          return (
            <label
              key={m}
              className={cn(
                "inline-flex h-[calc(var(--control-h)-4px)] min-h-6 cursor-pointer items-center gap-1 rounded-inner px-2 text-sm font-medium transition-colors duration-(--dur-fast) has-focus-visible:outline-2 has-focus-visible:outline-offset-1 has-focus-visible:outline-accent",
                value === m ? "bg-raised text-fg shadow-card" : "text-fg-2 hover:text-fg",
                disabled && "cursor-not-allowed opacity-50",
              )}
            >
              <input
                type="radio"
                name={nombre}
                value={m}
                checked={value === m}
                onChange={() => onChange(m)}
                className="sr-only"
              />
              <Icono size={14} aria-hidden="true" />
              {t(`fleetOps.mode.${m}`)}
            </label>
          );
        })}
      </div>
    </fieldset>
  );
}
