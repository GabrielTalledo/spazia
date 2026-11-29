// Interruptor de shadcn/ui importado del MVP (`shared/ui/switch.tsx`): rol `switch` de Radix, encendido con el acento y la
// perilla que se desplaza solo con transform; área de toque de 24 px de alto como mínimo (WCAG 2.5.8).
import * as SwitchPrimitive from "@radix-ui/react-switch";
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";

export function Switch({
  className,
  size = "default",
  ...props
}: ComponentProps<typeof SwitchPrimitive.Root> & { size?: "sm" | "default" }) {
  return (
    <SwitchPrimitive.Root
      data-slot="switch"
      data-size={size}
      className={cn(
        "peer group/switch relative inline-flex shrink-0 items-center rounded-full border border-transparent transition-colors duration-(--dur-fast) ease-spazia before:absolute before:-inset-y-1.5 before:inset-x-0 before:content-[''] disabled:cursor-not-allowed disabled:opacity-50 data-[size=default]:h-5 data-[size=default]:w-9 data-[size=sm]:h-4 data-[size=sm]:w-7 data-[state=checked]:bg-accent data-[state=unchecked]:bg-border-strong",
        className,
      )}
      {...props}
    >
      <SwitchPrimitive.Thumb
        data-slot="switch-thumb"
        className="pointer-events-none block rounded-full bg-surface shadow-card transition-transform duration-(--dur-fast) ease-spazia group-data-[size=default]/switch:size-4 group-data-[size=sm]/switch:size-3 data-[state=unchecked]:translate-x-0.5 group-data-[size=default]/switch:data-[state=checked]:translate-x-4.5 group-data-[size=sm]/switch:data-[state=checked]:translate-x-3.5 motion-reduce:transition-none"
      />
    </SwitchPrimitive.Root>
  );
}
