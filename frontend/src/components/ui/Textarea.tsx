// Área de texto de shadcn/ui importada del MVP (`shared/ui/textarea.tsx`): crece con su contenido, comparte borde, foco y
// estado de error con los demás campos; se usa dentro de `Field`, que la enlaza con su rótulo y sus notas.
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";
import { CONTROL } from "./overlay";

export function Textarea({ className, ...props }: ComponentProps<"textarea">) {
  return (
    <textarea
      data-slot="textarea"
      className={cn(
        CONTROL,
        "field-sizing-content block min-h-16 w-full px-3 py-2 placeholder:text-placeholder",
        className,
      )}
      {...props}
    />
  );
}
