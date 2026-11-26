// Esqueleto de shadcn/ui sobre tokens (IUI-F0-05): bloque con la forma final; el pulso es solo de opacidad y se apaga con movimiento reducido.
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";

export function Skeleton({ className, ...props }: ComponentProps<"div">) {
  return (
    <div aria-hidden="true" className={cn("rounded-card bg-sunken motion-safe:animate-pulse", className)} {...props} />
  );
}
