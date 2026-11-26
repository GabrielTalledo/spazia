// Selector nativo con tokens (IUI-F1-17): estructura de `@shadcn/native-select` (envoltura, select sin apariencia y chevrón),
// adaptada a los tokens de Spazia. Vive aquí porque components/ui no es de este lote; conviene moverlo allí.
import { ChevronDown } from "lucide-react";
import type { ComponentProps } from "react";
import { cn } from "../../lib/cn";

export function NativeSelect({ className, ...props }: ComponentProps<"select">) {
  return (
    <div className={cn("group/native-select relative min-w-0", className)}>
      <select
        {...props}
        className="peer h-(--control-h) w-full min-w-0 appearance-none truncate rounded-control border border-border-strong bg-surface py-0 pr-8 pl-2.5 text-base text-fg transition-colors duration-(--dur-fast) ease-spazia outline-none hover:bg-hover focus-visible:border-accent focus-visible:ring-2 focus-visible:ring-(--ring) disabled:cursor-not-allowed disabled:opacity-60 aria-invalid:border-critical motion-reduce:transition-none"
      />
      <ChevronDown
        size={16}
        aria-hidden="true"
        className="pointer-events-none absolute top-1/2 right-2.5 -translate-y-1/2 text-fg-2 peer-disabled:opacity-60"
      />
    </div>
  );
}
