// Botón de shadcn/ui sobre los tokens de Spazia: alto, radio y movimiento salen de la hoja de tokens.
import { Slot } from "@radix-ui/react-slot";
import { cva, type VariantProps } from "class-variance-authority";
import type { ButtonHTMLAttributes } from "react";
import { cn } from "../../lib/cn";

export const variantes = cva(
  "inline-flex min-w-6 shrink-0 items-center justify-center gap-2 rounded-control text-base font-medium whitespace-nowrap transition-colors duration-(--dur-fast) ease-spazia disabled:pointer-events-none disabled:opacity-50",
  {
    variants: {
      variant: {
        default: "bg-accent text-on-accent hover:bg-accent-hover",
        outline: "border border-border-strong bg-surface text-fg hover:bg-hover",
        ghost: "text-fg-2 hover:bg-hover hover:text-fg",
      },
      size: { default: "h-(--control-h) px-3", icon: "h-(--control-h) w-(--control-h) px-0" },
    },
    defaultVariants: { variant: "default", size: "default" },
  },
);

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement>, VariantProps<typeof variantes> {
  asChild?: boolean;
}

export function Button({ className, variant, size, asChild = false, ...props }: ButtonProps) {
  const Componente = asChild ? Slot : "button";
  return <Componente className={cn(variantes({ variant, size }), className)} {...props} />;
}
