// Tabla de shadcn/ui importada del MVP (`shared/ui/table.tsx`): filas de una línea con el alto de fila de la densidad
// elegida, cifras tabulares y, si es ancha, contenedor desplazable que se vuelve región enfocable con nombre (`containerProps`).
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";

export function Table({
  className,
  containerProps,
  ...props
}: ComponentProps<"table"> & { containerProps?: ComponentProps<"div"> }) {
  return (
    <div data-slot="table-container" className="relative w-full overflow-x-auto" {...containerProps}>
      <table data-slot="table" className={cn("num w-full caption-bottom text-sm", className)} {...props} />
    </div>
  );
}

export function TableHeader({ className, ...props }: ComponentProps<"thead">) {
  return (
    <thead data-slot="table-header" className={cn("[&_tr]:border-b [&_tr]:border-border", className)} {...props} />
  );
}

export function TableBody({ className, ...props }: ComponentProps<"tbody">) {
  return <tbody data-slot="table-body" className={cn("[&_tr:last-child]:border-0", className)} {...props} />;
}

export function TableFooter({ className, ...props }: ComponentProps<"tfoot">) {
  return (
    <tfoot
      data-slot="table-footer"
      className={cn("border-t border-border bg-sunken font-medium [&>tr]:last:border-b-0", className)}
      {...props}
    />
  );
}

export function TableRow({ className, ...props }: ComponentProps<"tr">) {
  return (
    <tr
      data-slot="table-row"
      className={cn(
        "border-b border-border transition-colors duration-(--dur-fast) hover:bg-hover has-aria-expanded:bg-hover data-[state=selected]:bg-accent-soft",
        className,
      )}
      {...props}
    />
  );
}

export function TableHead({ className, ...props }: ComponentProps<"th">) {
  return (
    <th
      data-slot="table-head"
      className={cn(
        "h-(--row-h) px-2 text-left align-middle text-xs font-medium whitespace-nowrap text-fg-2 [&:has([role=checkbox])]:pr-0",
        className,
      )}
      {...props}
    />
  );
}

export function TableCell({ className, ...props }: ComponentProps<"td">) {
  return (
    <td
      data-slot="table-cell"
      className={cn("h-(--row-h) px-2 align-middle whitespace-nowrap text-fg [&:has([role=checkbox])]:pr-0", className)}
      {...props}
    />
  );
}

export function TableCaption({ className, ...props }: ComponentProps<"caption">) {
  return <caption data-slot="table-caption" className={cn("mt-3 text-xs text-fg-2", className)} {...props} />;
}
