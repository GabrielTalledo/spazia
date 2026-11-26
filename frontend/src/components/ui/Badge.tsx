// Insignia de shadcn/ui (`@shadcn/badge`) sobre los tokens de Spazia: el tono viene de los semánticos y nunca va solo,
// siempre con su palabra y un punto o icono (WCAG 1.4.1).
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";

export const badgeVariants = cva(
  "inline-flex shrink-0 items-center gap-1 rounded-chip px-1.5 py-0.5 text-xs font-medium whitespace-nowrap",
  {
    variants: {
      tone: {
        critical: "bg-critical-bg text-critical-fg",
        warn: "bg-warn-bg text-warn-fg",
        ok: "bg-ok-bg text-ok-fg",
        nodata: "bg-nodata-bg text-nodata-fg",
        accent: "bg-accent-soft text-fg",
        outline: "border border-border text-fg-2",
      },
    },
    defaultVariants: { tone: "nodata" },
  },
);

const DOT = {
  critical: "bg-critical",
  warn: "bg-warn",
  ok: "bg-ok",
  nodata: "bg-nodata",
  accent: "bg-accent",
  outline: "bg-border-strong",
} as const;

export type BadgeTone = NonNullable<VariantProps<typeof badgeVariants>["tone"]>;

export interface BadgeProps extends ComponentProps<"span">, VariantProps<typeof badgeVariants> {
  /** Punto de color delante del texto; se omite cuando la insignia ya lleva icono. */
  dot?: boolean;
}

export function Badge({ className, tone, dot = true, children, ...props }: BadgeProps) {
  return (
    <span className={cn(badgeVariants({ tone }), className)} {...props}>
      {dot ? <span aria-hidden="true" className={cn("size-1.5 shrink-0 rounded-full", DOT[tone ?? "nodata"])} /> : null}
      {children}
    </span>
  );
}
