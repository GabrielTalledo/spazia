// Estado vacío o de error de SPEC-004 §2.8: icono lineal, una frase y la acción que lo resuelve.
import type { LucideIcon } from "lucide-react";
import type { ReactNode } from "react";

interface Props {
  icon: LucideIcon;
  title: string;
  hint?: string;
  action?: ReactNode;
}

export function EmptyState({ icon: Icono, title, hint, action }: Props) {
  return (
    <div className="flex flex-col items-start gap-2 rounded-card border border-border bg-surface p-(--pad-card)">
      <Icono size={16} aria-hidden="true" className="text-fg-3" />
      <h2 className="text-base font-semibold text-fg">{title}</h2>
      {hint ? <p className="max-w-prose text-sm text-fg-2">{hint}</p> : null}
      {action}
    </div>
  );
}
