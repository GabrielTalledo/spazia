// Grupo de selección única con vista previa (FE-95, DLT-021): radiogrupo con foco itinerante y flechas, como pide WAI-ARIA.
// Importado del MVP (configuracion/OptionCard) y adaptado: tokens de Spazia, teclado completo y realce que solo anima opacity.
import { Check } from "lucide-react";
import { useId, useRef, type KeyboardEvent, type ReactNode } from "react";
import { cn } from "../../lib/cn";

export interface Option<T extends string> {
  value: T;
  label: string;
  hint?: string;
  preview?: ReactNode;
}

interface Props<T extends string> {
  label: string;
  description?: string;
  value: T;
  onChange: (valor: T) => void;
  options: readonly Option<T>[];
  columns?: 2 | 3 | 4 | 5;
  /** Al pasar el cursor o enfocar una opción (p. ej. precargar una fuente). */
  onPreview?: (valor: T) => void;
}

const COLUMNAS = {
  2: "grid-cols-2",
  3: "grid-cols-1 min-[400px]:grid-cols-3",
  4: "grid-cols-2 sm:grid-cols-4",
  5: "grid-cols-3 sm:grid-cols-5",
} as const;

export function OptionGroup<T extends string>({
  label,
  description,
  value,
  onChange,
  options,
  columns = 3,
  onPreview,
}: Props<T>) {
  const id = useId();
  const grupo = useRef<HTMLDivElement>(null);
  // Sin opción marcada (p. ej. preajuste personalizado), la primera recibe el foco del grupo.
  const ninguna = !options.some((o) => o.value === value);
  const mover = (evento: KeyboardEvent, indice: number) => {
    const paso = { ArrowRight: 1, ArrowDown: 1, ArrowLeft: -1, ArrowUp: -1 }[evento.key];
    const extremo = evento.key === "Home" ? 0 : evento.key === "End" ? options.length - 1 : undefined;
    if (paso === undefined && extremo === undefined) return;
    evento.preventDefault();
    const siguiente = extremo ?? (indice + (paso ?? 0) + options.length) % options.length;
    onChange(options[siguiente].value);
    grupo.current?.querySelectorAll<HTMLButtonElement>("[role=radio]")[siguiente]?.focus();
  };
  return (
    <div className="grid min-w-0 gap-2">
      <div>
        <p id={id} className="text-sm font-semibold text-fg">
          {label}
        </p>
        {description ? (
          <p id={`${id}-d`} className="text-xs text-fg-3">
            {description}
          </p>
        ) : null}
      </div>
      <div
        ref={grupo}
        role="radiogroup"
        aria-labelledby={id}
        aria-describedby={description ? `${id}-d` : undefined}
        className={cn("grid gap-2", COLUMNAS[columns])}
      >
        {options.map((o, i) => {
          const activa = o.value === value;
          return (
            <button
              key={o.value}
              type="button"
              role="radio"
              aria-checked={activa}
              tabIndex={activa || (ninguna && i === 0) ? 0 : -1}
              onClick={() => onChange(o.value)}
              onKeyDown={(e) => mover(e, i)}
              onPointerEnter={onPreview ? () => onPreview(o.value) : undefined}
              onFocus={onPreview ? () => onPreview(o.value) : undefined}
              className={cn(
                "group relative grid min-w-0 gap-2 rounded-control border p-2 text-left",
                "transition-[background-color,border-color] duration-(--dur-fast) ease-spazia",
                activa
                  ? "border-accent bg-accent-soft"
                  : "border-border bg-surface hover:border-border-strong hover:bg-hover",
              )}
            >
              {o.preview}
              <span className="flex min-w-0 items-center justify-between gap-1">
                <span className="truncate text-sm font-medium text-fg">{o.label}</span>
                <Check
                  size={14}
                  aria-hidden="true"
                  className={cn(
                    "shrink-0 text-accent transition-[opacity,transform] duration-(--dur-base) ease-spazia",
                    activa ? "scale-100 opacity-100" : "scale-75 opacity-0",
                  )}
                />
              </span>
              {o.hint ? <span className="-mt-1 text-xs text-fg-3">{o.hint}</span> : null}
            </button>
          );
        })}
      </div>
    </div>
  );
}
