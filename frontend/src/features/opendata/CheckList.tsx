// Lista de casillas con rótulo, estado deshabilitado explicado y error del grupo (FE-90).
import { useId } from "react";
import { Checkbox } from "../../components/ui/Checkbox";

export interface Check {
  value: string;
  label: string;
  /** Motivo por el que no se puede marcar. */
  blocked?: string;
}

export function CheckList({
  legend,
  hint,
  empty,
  items,
  selected,
  error,
  onChange,
}: {
  legend: string;
  hint?: string;
  empty: string;
  items: Check[];
  selected: string[];
  error?: string;
  onChange: (selected: string[]) => void;
}) {
  const id = useId();
  return (
    <fieldset aria-describedby={error ? `${id}-err` : undefined} className="grid min-w-0 gap-1">
      <legend className="text-sm font-semibold text-fg">{legend}</legend>
      {hint ? <p className="text-xs text-fg-2">{hint}</p> : null}
      {items.length ? (
        <ul className="grid max-h-48 overflow-y-auto sm:grid-cols-2 sm:gap-x-3">
          {items.map((item, i) => (
            <li key={item.value} className="flex min-h-8 items-center gap-2">
              <Checkbox
                id={`${id}-${i}`}
                disabled={Boolean(item.blocked) && !selected.includes(item.value)}
                checked={selected.includes(item.value)}
                aria-invalid={Boolean(error)}
                onCheckedChange={(on) =>
                  onChange(on === true ? [...selected, item.value] : selected.filter((v) => v !== item.value))
                }
              />
              <label htmlFor={`${id}-${i}`} className="min-w-0 text-sm break-words text-fg">
                {item.label}
                {item.blocked ? <span className="block text-xs text-fg-2">{item.blocked}</span> : null}
              </label>
            </li>
          ))}
        </ul>
      ) : (
        <p className="text-sm text-fg-2">{empty}</p>
      )}
      {error ? (
        <p id={`${id}-err`} className="text-xs text-critical-fg">
          {error}
        </p>
      ) : null}
    </fieldset>
  );
}
