// Caja de la pregunta (FE-74): Enter envía, Mayús+Enter salta de línea, contador cerca del máximo del contrato y
// botón para detener la respuesta. Importado del MVP (asistente/Composer, DLT-029) sin sus dependencias.
import { SendHorizontal, Square } from "lucide-react";
import { useId, type KeyboardEvent } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";

export const MAX_QUESTION = 2000;

interface Props {
  value: string;
  onChange: (value: string) => void;
  onSend: () => void;
  onStop: () => void;
  busy: boolean;
}

export function Composer({ value, onChange, onSend, onStop, busy }: Props) {
  const id = useId();
  const canSend = !busy && value.trim().length > 0;

  const keyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.key !== "Enter" || event.shiftKey || event.nativeEvent.isComposing) return;
    event.preventDefault();
    if (canSend) onSend();
  };

  return (
    <form
      className="grid gap-1"
      onSubmit={(event) => {
        event.preventDefault();
        if (canSend) onSend();
      }}
    >
      <label htmlFor={id} className="sr-only">
        {t("assistant.composer.label")}
      </label>
      <div className="flex items-end gap-2 rounded-card border border-border-strong bg-surface p-1.5 transition-colors duration-(--dur-fast) focus-within:border-accent focus-within:ring-2 focus-within:ring-(--ring)">
        <textarea
          id={id}
          rows={2}
          maxLength={MAX_QUESTION}
          value={value}
          placeholder={t("assistant.composer.example")}
          aria-describedby={`${id}-keys`}
          onChange={(event) => onChange(event.target.value)}
          onKeyDown={keyDown}
          className="max-h-40 min-h-12 flex-1 resize-y bg-transparent px-1.5 py-1 text-base text-fg outline-none placeholder:text-fg-3"
        />
        {busy ? (
          <Button type="button" variant="outline" onClick={onStop}>
            <Square size={14} aria-hidden="true" />
            {t("assistant.composer.stop")}
          </Button>
        ) : (
          <Button type="submit" disabled={!canSend}>
            <SendHorizontal size={14} aria-hidden="true" />
            {t("assistant.composer.send")}
          </Button>
        )}
      </div>
      <p id={`${id}-keys`} className="flex justify-between gap-2 text-xs text-fg-3">
        <span>{t("assistant.composer.keys")}</span>
        {value.length > MAX_QUESTION * 0.8 ? (
          <span className="num">{t("assistant.composer.count", { n: value.length, max: MAX_QUESTION })}</span>
        ) : null}
      </p>
    </form>
  );
}
