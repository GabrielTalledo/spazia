// Ayuda emergente de shadcn/ui importada del MVP (`shared/ui/tooltip.tsx`): aparece con el foco del teclado y con el puntero,
// se cierra con Escape y se mantiene al pasar el puntero sobre ella (WCAG 1.4.13); nunca lleva la única copia de un dato.
import * as TooltipPrimitive from "@radix-ui/react-tooltip";
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";
import { POP_IN } from "./overlay";

/** Un proveedor por vista; 300 ms de espera evitan destellos al recorrer una tabla con el puntero. */
export function TooltipProvider({ delayDuration = 300, ...props }: ComponentProps<typeof TooltipPrimitive.Provider>) {
  return <TooltipPrimitive.Provider delayDuration={delayDuration} {...props} />;
}

export const Tooltip = (props: ComponentProps<typeof TooltipPrimitive.Root>) => <TooltipPrimitive.Root {...props} />;
export const TooltipTrigger = (props: ComponentProps<typeof TooltipPrimitive.Trigger>) => (
  <TooltipPrimitive.Trigger data-slot="tooltip-trigger" {...props} />
);

export function TooltipContent({
  className,
  sideOffset = 4,
  children,
  ...props
}: ComponentProps<typeof TooltipPrimitive.Content>) {
  return (
    <TooltipPrimitive.Portal>
      <TooltipPrimitive.Content
        data-slot="tooltip-content"
        sideOffset={sideOffset}
        className={cn(
          POP_IN,
          "z-50 w-fit max-w-xs origin-(--radix-tooltip-content-transform-origin) rounded-inner bg-fg px-2 py-1 text-xs text-balance text-bg",
          className,
        )}
        {...props}
      >
        {children}
        <TooltipPrimitive.Arrow className="fill-fg" width={10} height={5} />
      </TooltipPrimitive.Content>
    </TooltipPrimitive.Portal>
  );
}
