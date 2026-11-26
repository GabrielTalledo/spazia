// Diálogo modal sobre <dialog> nativo (IUI-F0-02): atrapa el foco, cierra con Escape y devuelve el foco a quien lo abrió.
// Entra con opacidad y un desplazamiento corto (solo opacity y transform, duración de los modos de movimiento).
import { X } from "lucide-react";
import { useEffect, useId, useRef, type FormEvent, type ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import "./registerMessages";

interface Props {
  open: boolean;
  title: string;
  description?: ReactNode;
  children?: ReactNode;
  footer?: ReactNode;
  onClose: () => void;
  /** Si se da, el cuerpo es un formulario y Enter lo envía. */
  onSubmit?: () => void;
  size?: "sm" | "md";
}

export function Dialog({ open, title, description, children, footer, onClose, onSubmit, size = "sm" }: Props) {
  const ref = useRef<HTMLDialogElement>(null);
  const tituloId = useId();
  const descId = useId();
  useEffect(() => {
    const dialogo = ref.current;
    if (!dialogo) return;
    if (open && !dialogo.open) dialogo.showModal();
    if (!open && dialogo.open) dialogo.close();
  }, [open]);

  const enviar = (evento: FormEvent) => {
    evento.preventDefault();
    onSubmit?.();
  };
  const Cuerpo = onSubmit ? "form" : "div";
  return (
    <dialog
      ref={ref}
      aria-labelledby={tituloId}
      aria-describedby={description ? descId : undefined}
      onClose={onClose}
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      className={cn(
        "m-auto w-[calc(100%-2*var(--gap))] rounded-overlay border border-border bg-raised p-0 text-fg shadow-overlay backdrop:bg-scrim",
        "translate-y-0 opacity-100 transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:translate-y-1 starting:opacity-0",
        size === "sm" ? "max-w-sm" : "max-w-lg",
      )}
    >
      {open ? (
        <Cuerpo
          onSubmit={onSubmit ? enviar : undefined}
          noValidate={onSubmit ? true : undefined}
          className="grid gap-3 p-(--pad-card)"
        >
          <div className="flex items-start gap-2">
            <div className="grid min-w-0 flex-1 gap-1">
              <h2 id={tituloId} className="text-base font-semibold text-fg">
                {title}
              </h2>
              {description ? (
                <div id={descId} className="text-sm text-fg-2">
                  {description}
                </div>
              ) : null}
            </div>
            <Button type="button" variant="ghost" size="icon" onClick={onClose} aria-label={t("identity.close")}>
              <X size={16} aria-hidden="true" />
            </Button>
          </div>
          {children}
          {footer ? <div className="flex flex-wrap justify-end gap-2 pt-1">{footer}</div> : null}
        </Cuerpo>
      ) : null}
    </dialog>
  );
}
