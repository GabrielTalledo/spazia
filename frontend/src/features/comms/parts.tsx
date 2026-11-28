// Piezas comunes de Comunicaciones: recuadro con título, filas en carga y controles de texto (FE-28).
import { useId, type ReactNode } from "react";
import { Skeleton } from "../../components/ui/Skeleton";
import { cn } from "../../lib/cn";

const INPUT =
  "w-full min-w-0 rounded-control border border-border-strong bg-surface px-2 text-base text-fg aria-invalid:border-critical read-only:bg-sunken disabled:bg-sunken disabled:text-fg-2";
export const ONE_LINE = cn(INPUT, "h-(--control-h)");
/** Área de texto de `@shadcn/textarea` sobre los tokens: crece con el contenido sin dependencias. */
export const AREA = cn(INPUT, "field-sizing-content min-h-24 py-1.5");

export function Box({
  title,
  aside,
  children,
  className,
}: {
  title: string;
  aside?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  const id = useId();
  return (
    <section
      aria-labelledby={id}
      className={cn(
        "flex min-w-0 flex-col gap-2 rounded-card border border-border bg-surface p-(--pad-card) shadow-card",
        className,
      )}
    >
      <div className="flex min-h-(--control-h) flex-wrap items-center justify-between gap-2">
        <h2 id={id} className="text-base font-semibold text-fg">
          {title}
        </h2>
        {aside}
      </div>
      {children}
    </section>
  );
}

export const Rows = () => (
  <div aria-hidden="true" className="grid gap-1">
    {[0, 1, 2, 3].map((i) => (
      <Skeleton key={i} className="h-9" />
    ))}
  </div>
);
