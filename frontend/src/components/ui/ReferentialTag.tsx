// Rótulo de todo valor estimado (pronóstico, predicción, índice derivado), importado del MVP (`shared/ui/OrientativoTag.tsx`):
// dice «Referencial, no confiable» (FE-77) y explica por qué en texto accesible, no solo en un `title` que el teclado no alcanza.
import { Info } from "lucide-react";
import { useId } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";

interface Props {
  className?: string;
}

export function ReferentialTag({ className }: Props) {
  const id = useId();
  return (
    <span
      data-slot="referential-tag"
      aria-describedby={id}
      className={cn(
        "inline-flex shrink-0 items-center gap-1 rounded-full border border-border px-2 py-0.5 text-xs leading-none font-medium whitespace-nowrap text-fg-2",
        className,
      )}
    >
      <Info aria-hidden="true" className="size-3" />
      {t("ui.referential")}
      <span id={id} className="sr-only">
        {t("ui.referentialHint")}
      </span>
    </span>
  );
}
