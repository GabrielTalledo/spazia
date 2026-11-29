// Encabezado de vista importado del MVP (`shared/ui/PageHeader.tsx`): un único `h1` con el tamaño de título de los tokens,
// descripción de una línea, rótulo referencial opcional y acciones a la derecha que pasan debajo a 390 px.
import type { ReactNode } from "react";
import { cn } from "../../lib/cn";
import { ReferentialTag } from "./ReferentialTag";

interface Props {
  title: string;
  description?: ReactNode;
  actions?: ReactNode;
  /** Rótulos junto al título (por ejemplo, una insignia de estado). */
  meta?: ReactNode;
  /** La vista muestra valores estimados: se rotula «Referencial, no confiable» (FE-77). */
  referential?: boolean;
  /** Id del título para que la vista lo enfoque al navegar (`useFocusHeading`). */
  titleId?: string;
  className?: string;
}

export function PageHeader({ title, description, actions, meta, referential = false, titleId, className }: Props) {
  return (
    <header
      data-slot="page-header"
      className={cn("mb-3 flex flex-wrap items-end justify-between gap-x-6 gap-y-2", className)}
    >
      <div className="min-w-0">
        <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
          <h1 id={titleId} tabIndex={-1} className="text-title leading-tight text-fg outline-none">
            {title}
          </h1>
          {referential ? <ReferentialTag /> : null}
          {meta}
        </div>
        {description ? (
          <p className="mt-1 line-clamp-2 max-w-prose text-sm text-fg-2 sm:line-clamp-1">{description}</p>
        ) : null}
      </div>
      {actions ? <div className="flex flex-wrap items-center gap-2 [&>button]:shrink-0">{actions}</div> : null}
    </header>
  );
}
