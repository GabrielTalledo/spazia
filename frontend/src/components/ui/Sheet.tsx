// Hoja lateral de shadcn/ui importada del MVP (`shared/ui/sheet.tsx`) para detalles y formularios largos: entra deslizándose
// desde su borde (solo transform y opacity) y en móvil ocupa casi todo el ancho, sin desplazamiento horizontal.
import * as SheetPrimitive from "@radix-ui/react-dialog";
import { XIcon } from "lucide-react";
import type { ComponentProps } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { CLOSE_BUTTON, SCRIM } from "./overlay";

export const Sheet = (props: ComponentProps<typeof SheetPrimitive.Root>) => <SheetPrimitive.Root {...props} />;
export const SheetTrigger = (props: ComponentProps<typeof SheetPrimitive.Trigger>) => (
  <SheetPrimitive.Trigger data-slot="sheet-trigger" {...props} />
);
export const SheetClose = (props: ComponentProps<typeof SheetPrimitive.Close>) => (
  <SheetPrimitive.Close data-slot="sheet-close" {...props} />
);

type Side = "top" | "right" | "bottom" | "left";

const SIDE: Record<Side, string> = {
  right: "inset-y-0 right-0 h-full w-[min(92vw,28rem)] border-l starting:translate-x-full",
  left: "inset-y-0 left-0 h-full w-[min(92vw,28rem)] border-r starting:-translate-x-full",
  top: "inset-x-0 top-0 max-h-[85dvh] border-b starting:-translate-y-full",
  bottom: "inset-x-0 bottom-0 max-h-[85dvh] border-t starting:translate-y-full",
};

export function SheetContent({
  className,
  children,
  side = "right",
  showCloseButton = true,
  ...props
}: ComponentProps<typeof SheetPrimitive.Content> & { side?: Side; showCloseButton?: boolean }) {
  return (
    <SheetPrimitive.Portal>
      <SheetPrimitive.Overlay data-slot="sheet-overlay" className={SCRIM} />
      <SheetPrimitive.Content
        data-slot="sheet-content"
        data-side={side}
        className={cn(
          "fixed z-50 flex flex-col gap-4 overflow-y-auto border-border bg-raised text-fg shadow-overlay",
          "transition-[translate,opacity] duration-(--dur-slow) ease-spazia starting:opacity-0 motion-reduce:transition-none",
          SIDE[side],
          className,
        )}
        {...props}
      >
        {children}
        {showCloseButton ? (
          <SheetPrimitive.Close data-slot="sheet-close" className={CLOSE_BUTTON}>
            <XIcon aria-hidden="true" className="size-4" />
            <span className="sr-only">{t("ui.close")}</span>
          </SheetPrimitive.Close>
        ) : null}
      </SheetPrimitive.Content>
    </SheetPrimitive.Portal>
  );
}

export function SheetHeader({ className, ...props }: ComponentProps<"div">) {
  return (
    <div
      data-slot="sheet-header"
      className={cn("flex flex-col gap-1 p-(--pad-card) pr-12 pb-0", className)}
      {...props}
    />
  );
}

export function SheetFooter({ className, ...props }: ComponentProps<"div">) {
  return (
    <div
      data-slot="sheet-footer"
      className={cn("mt-auto flex flex-col gap-2 p-(--pad-card) pt-0", className)}
      {...props}
    />
  );
}

export function SheetTitle({ className, ...props }: ComponentProps<typeof SheetPrimitive.Title>) {
  return (
    <SheetPrimitive.Title
      data-slot="sheet-title"
      className={cn("font-display text-base font-semibold text-fg", className)}
      {...props}
    />
  );
}

export function SheetDescription({ className, ...props }: ComponentProps<typeof SheetPrimitive.Description>) {
  return (
    <SheetPrimitive.Description
      data-slot="sheet-description"
      className={cn("text-sm text-fg-2", className)}
      {...props}
    />
  );
}
