// Tarjeta de shadcn/ui importada del MVP (`shared/ui/card.tsx`) sin degradados ni motivo de marca (sin ruido visual): radio,
// relleno y sombra de los tokens; `interactive` eleva la tarjeta al pasar el puntero solo con transform.
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";

/**
 * `default`: tarjeta base · `kpi`: compacta para una cifra · `list`: sin relleno, las filas llevan su separación ·
 * `subpanel`: fondo hundido para agrupar dentro de otra tarjeta.
 */
export const cardVariants = cva("relative flex min-w-0 flex-col rounded-card border text-fg", {
  variants: {
    variant: {
      default: "gap-3 border-border bg-surface p-(--pad-card) shadow-card",
      kpi: "gap-0 overflow-hidden border-border bg-surface p-(--pad-card) shadow-card",
      list: "gap-0 overflow-hidden border-border bg-surface shadow-card",
      subpanel: "gap-0 border-transparent bg-sunken p-3",
    },
    interactive: {
      true: "transition-[translate,box-shadow] duration-(--dur-base) ease-spazia hover:-translate-y-(--lift) focus-within:-translate-y-(--lift) motion-reduce:transition-none motion-reduce:hover:translate-y-0",
      false: "",
    },
  },
  defaultVariants: { variant: "default", interactive: false },
});

export interface CardProps extends ComponentProps<"div">, VariantProps<typeof cardVariants> {}

export function Card({ className, variant, interactive, ...props }: CardProps) {
  return (
    <div
      data-slot="card"
      data-variant={variant ?? "default"}
      className={cn(cardVariants({ variant, interactive }), className)}
      {...props}
    />
  );
}

export function CardHeader({ className, ...props }: ComponentProps<"div">) {
  return (
    <div
      data-slot="card-header"
      className={cn("grid auto-rows-min items-start gap-1 has-data-[slot=card-action]:grid-cols-[1fr_auto]", className)}
      {...props}
    />
  );
}

export function CardTitle({ className, ...props }: ComponentProps<"h2">) {
  return (
    <h2 data-slot="card-title" className={cn("text-sm leading-tight font-semibold text-fg", className)} {...props} />
  );
}

export function CardDescription({ className, ...props }: ComponentProps<"p">) {
  return <p data-slot="card-description" className={cn("text-sm text-fg-2", className)} {...props} />;
}

export function CardAction({ className, ...props }: ComponentProps<"div">) {
  return (
    <div
      data-slot="card-action"
      className={cn("col-start-2 row-span-2 row-start-1 self-start justify-self-end", className)}
      {...props}
    />
  );
}

export function CardContent({ className, ...props }: ComponentProps<"div">) {
  return <div data-slot="card-content" className={cn("min-w-0", className)} {...props} />;
}

export function CardFooter({ className, ...props }: ComponentProps<"div">) {
  return (
    <div
      data-slot="card-footer"
      className={cn("flex items-center gap-2 border-t border-border pt-3 text-sm", className)}
      {...props}
    />
  );
}
