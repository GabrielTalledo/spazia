// Capa modal del detalle (panel lateral) y del formulario (centrada) sobre <dialog> nativo, como el diálogo de identidad:
// el navegador atrapa el foco y lo devuelve a quien la abrió, sin estilos insertados en la página, que la política de
// contenido (`style-src 'self'`) bloquea. Entra solo con translate y opacity, con las duraciones de los tokens.
import { X } from "lucide-react";
import { useId, useLayoutEffect, useRef, type ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";

interface Props {
  variant: "side" | "center";
  title: string;
  description: ReactNode;
  /** Clases de la descripción (cifras, mayúscula inicial). */
  descriptionClass?: string;
  children?: ReactNode;
  onClose: () => void;
}

const VARIANT = {
  side: "mr-0 ml-auto h-dvh max-h-dvh w-[min(92vw,28rem)] border-l starting:open:translate-x-full",
  center:
    "m-auto max-h-[calc(100dvh-2rem)] w-[calc(100%-2rem)] max-w-lg rounded-overlay border starting:open:translate-y-1",
};

/** Se monta abierta y se desmonta al cerrar. El elemento con `data-autofocus` recibe el foco; si no, el botón de cerrar. */
export function Overlay({ variant, title, description, descriptionClass, children, onClose }: Props) {
  const ref = useRef<HTMLDialogElement>(null);
  const tituloId = useId();
  const descId = useId();

  useLayoutEffect(() => {
    const d = ref.current;
    if (!d) return;
    d.showModal();
    d.querySelector<HTMLElement>("[data-autofocus]")?.focus();
    // Cerrar antes de retirar el elemento devuelve el foco a quien abrió la capa.
    return () => d.close();
  }, []);

  return (
    <dialog
      ref={ref}
      aria-labelledby={tituloId}
      aria-describedby={descId}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      onClose={() => {
        if (!ref.current?.open) onClose();
      }}
      // El velo pertenece al propio <dialog>: un clic fuera del contenido llega con el elemento como destino.
      onClick={(e) => {
        if (e.target === e.currentTarget && variant === "side") onClose();
      }}
      className={cn(
        "overflow-hidden border-border bg-raised p-0 text-fg shadow-overlay backdrop:bg-scrim open:flex open:flex-col",
        "transition-[translate,opacity] duration-(--dur-base) ease-spazia starting:open:opacity-0 motion-reduce:transition-none",
        VARIANT[variant],
      )}
    >
      <div className="flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto overscroll-contain p-(--pad-card)">
        <div className="flex items-start gap-2">
          <div className="flex min-w-0 flex-1 flex-col gap-1">
            <h2 id={tituloId} className="font-display text-base font-semibold break-words text-fg">
              {title}
            </h2>
            <p id={descId} className={cn("text-sm text-fg-2", descriptionClass)}>
              {description}
            </p>
          </div>
          <Button type="button" variant="ghost" size="icon" onClick={onClose} aria-label={t("ui.close")}>
            <X size={16} aria-hidden="true" />
          </Button>
        </div>
        {children}
      </div>
    </dialog>
  );
}
