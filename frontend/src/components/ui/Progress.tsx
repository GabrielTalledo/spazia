// Barra de avance de shadcn/ui importada del MVP (`shared/ui/progress.tsx`): rol `progressbar` con valor para el lector de
// pantalla (Radix), relleno con el acento o un tono de estado y avance animado solo con transform.
import * as ProgressPrimitive from "@radix-ui/react-progress";
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";

type Tone = "accent" | "ok" | "warn" | "critical";

const FILL: Record<Tone, string> = { accent: "bg-accent", ok: "bg-ok", warn: "bg-warn", critical: "bg-critical" };

export function Progress({
  className,
  value,
  max = 100,
  tone = "accent",
  ...props
}: ComponentProps<typeof ProgressPrimitive.Root> & { tone?: Tone }) {
  const pct = Math.min(100, Math.max(0, ((value ?? 0) / max) * 100));
  return (
    <ProgressPrimitive.Root
      data-slot="progress"
      value={value}
      max={max}
      className={cn("relative h-1.5 w-full overflow-hidden rounded-full bg-sunken", className)}
      {...props}
    >
      <ProgressPrimitive.Indicator
        data-slot="progress-indicator"
        className={cn(
          "h-full w-full transition-transform duration-(--dur-slow) ease-spazia motion-reduce:transition-none",
          FILL[tone],
        )}
        style={{ transform: `translateX(-${100 - pct}%)` }}
      />
    </ProgressPrimitive.Root>
  );
}
