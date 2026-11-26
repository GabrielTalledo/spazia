// Campo de formulario: rótulo asociado al control y notas debajo (ayuda y error).
// Las notas usan ids `<id>-hint` y `<id>-err` para que el control las enlace con aria-describedby.
import type { ReactNode } from "react";

interface FieldProps {
  id: string;
  label: string;
  hint?: string;
  error?: string;
  children: ReactNode;
}

export function Field({ id, label, hint, error, children }: FieldProps) {
  const notas = [
    { sufijo: "hint", texto: hint, tono: "text-fg-2" },
    { sufijo: "err", texto: error, tono: "text-critical-fg" },
  ].filter((n) => Boolean(n.texto));
  return (
    <div className="flex flex-col gap-1">
      <label className="text-sm font-medium text-fg" htmlFor={id}>
        {label}
      </label>
      {children}
      {notas.map((n) => (
        <p key={n.sufijo} id={`${id}-${n.sufijo}`} className={`text-xs ${n.tono}`}>
          {n.texto}
        </p>
      ))}
    </div>
  );
}
