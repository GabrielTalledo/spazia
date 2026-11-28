// Selector de una opción entre pocas (periodo, agrupación): grupo de botones con `aria-pressed`, foco visible y teclado nativo.
// Base: ToggleGroup del panel de la IA del MVP, recreado con los tokens (sin dependencia nueva).
import { cn } from "../../lib/cn";

export function Segmented<T extends string | number>({
  label,
  value,
  options,
  onChange,
}: {
  label: string;
  value: T;
  options: { value: T; label: string }[];
  onChange: (v: T) => void;
}) {
  return (
    <div
      role="group"
      aria-label={label}
      className="inline-flex rounded-control border border-border-strong bg-surface p-0.5"
    >
      {options.map((o) => (
        <button
          key={String(o.value)}
          type="button"
          aria-pressed={o.value === value}
          onClick={() => onChange(o.value)}
          className={cn(
            "h-7 rounded-chip px-2.5 text-sm transition-colors duration-(--dur-fast) ease-spazia outline-none focus-visible:ring-2 focus-visible:ring-(--ring) motion-reduce:transition-none",
            o.value === value ? "bg-accent-soft font-medium text-fg" : "text-fg-2 hover:bg-hover",
          )}
        >
          {o.label}
        </button>
      ))}
    </div>
  );
}
