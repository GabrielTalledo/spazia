// Piezas comunes de la vista «API y webhooks»: secreto que se muestra una sola vez, confirmación de acciones sin vuelta
// atrás y grupo de casillas con su error. Base: códigos de recuperación de TotpStep y ConfirmDialog de modelos.
import { Check, Copy } from "lucide-react";
import { useId, useState, type ReactNode } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Dialog } from "../identity/Dialog";

function CopyButton({ text }: { text: string }) {
  const [copiado, setCopiado] = useState(false);
  const copiar = async () => {
    try {
      await navigator.clipboard.writeText(text);
      setCopiado(true);
      setTimeout(() => setCopiado(false), 1600);
    } catch {
      setCopiado(false);
    }
  };
  const Icono = copiado ? Check : Copy;
  return (
    <Button type="button" variant="outline" onClick={() => void copiar()}>
      <Icono size={14} aria-hidden="true" />
      <span aria-live="polite">{copiado ? t("apiadm.copied") : t("apiadm.copy")}</span>
    </Button>
  );
}

/** Muestra una clave o un secreto una sola vez; no se cierra hasta confirmar que se guardó (prevención de errores). */
export function RevealDialog({
  value,
  kind,
  onDone,
}: {
  value: string | null;
  kind: "key" | "secret";
  onDone: () => void;
}) {
  const [guardado, setGuardado] = useState(false);
  const id = useId();
  const clave = kind === "key";
  const terminar = () => {
    if (!guardado) return;
    setGuardado(false);
    onDone();
  };
  return (
    <Dialog
      open={value !== null}
      size="md"
      title={t(clave ? "apiadm.reveal.keyTitle" : "apiadm.reveal.secretTitle")}
      description={t(clave ? "apiadm.reveal.keyHint" : "apiadm.reveal.secretHint")}
      onClose={terminar}
      footer={
        <Button type="button" disabled={!guardado} onClick={terminar}>
          {t("apiadm.reveal.done")}
        </Button>
      }
    >
      <div className="grid gap-3">
        <div className="grid gap-1">
          <label htmlFor={id} className="text-xs font-medium text-fg-2">
            {t(clave ? "apiadm.reveal.keyLabel" : "apiadm.reveal.secretLabel")}
          </label>
          <div className="flex flex-wrap items-center gap-2">
            <input
              id={id}
              readOnly
              value={value ?? ""}
              spellCheck={false}
              autoComplete="off"
              onFocus={(e) => e.currentTarget.select()}
              className="h-(--control-h) min-w-0 flex-1 basis-60 rounded-control border border-border-strong bg-sunken px-2 font-mono text-sm text-fg"
            />
            <CopyButton text={value ?? ""} />
          </div>
        </div>
        <label className="flex items-start gap-2 text-sm text-fg">
          <input
            type="checkbox"
            checked={guardado}
            onChange={(e) => setGuardado(e.target.checked)}
            className="mt-0.5 size-4 accent-(--accent)"
          />
          {t(clave ? "apiadm.reveal.saved" : "apiadm.reveal.savedSecret")}
        </label>
      </div>
    </Dialog>
  );
}

export function ConfirmDialog({
  open,
  title,
  hint,
  confirm,
  onConfirm,
  onClose,
}: {
  open: boolean;
  title: string;
  hint: string;
  confirm: string;
  onConfirm: () => void;
  onClose: () => void;
}) {
  return (
    <Dialog
      open={open}
      title={title}
      description={hint}
      onClose={onClose}
      footer={
        <>
          <Button type="button" variant="outline" onClick={onClose}>
            {t("apiadm.cancel")}
          </Button>
          <Button
            type="button"
            onClick={() => {
              onClose();
              onConfirm();
            }}
          >
            {confirm}
          </Button>
        </>
      }
    />
  );
}

/** Grupo de casillas con leyenda y error (estructura de `@shadcn/checkbox` sobre la casilla nativa y los tokens). */
export function CheckGroup<T extends string>({
  legend,
  options,
  value,
  onChange,
  error,
  columns,
}: {
  legend: string;
  options: { value: T; label: string; hint?: string }[];
  value: T[];
  onChange: (v: T[]) => void;
  error?: string;
  columns?: boolean;
}) {
  const errId = useId();
  return (
    <fieldset
      aria-invalid={Boolean(error)}
      aria-describedby={error ? errId : undefined}
      className="grid min-w-0 gap-1.5"
    >
      <legend className="mb-1 text-xs font-medium text-fg-2">{legend}</legend>
      <div className={cn("grid gap-1", columns && "sm:grid-cols-2")}>
        {options.map((o) => (
          <label
            key={o.value}
            className="flex min-h-8 cursor-pointer items-start gap-2 rounded-control px-1.5 py-1 text-sm text-fg transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none"
          >
            <input
              type="checkbox"
              checked={value.includes(o.value)}
              onChange={(e) => onChange(e.target.checked ? [...value, o.value] : value.filter((v) => v !== o.value))}
              className="mt-0.5 size-4 shrink-0 accent-(--accent)"
            />
            <span className="min-w-0">
              {o.label}
              {o.hint ? <span className="block text-xs text-fg-3">{o.hint}</span> : null}
            </span>
          </label>
        ))}
      </div>
      {error ? (
        <p id={errId} role="alert" className="text-xs text-critical-fg">
          {error}
        </p>
      ) : null}
    </fieldset>
  );
}

/** Par rótulo y valor de una ficha. */
export function Fact({ label, children, className = "" }: { label: string; children: ReactNode; className?: string }) {
  return (
    <div className={`grid min-w-0 gap-0.5 ${className}`}>
      <dt className="text-xs text-fg-3">{label}</dt>
      <dd className="min-w-0 text-sm text-fg">{children}</dd>
    </div>
  );
}
