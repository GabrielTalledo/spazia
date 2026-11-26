// Campo del código de seis cifras (D-09): teclado numérico en el móvil, autocompletado de un solo uso y error asociado.
// Sirve también para un código de recuperación, que tiene el mismo formato.
import { useId } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import "./registerMessages";

interface Props {
  value: string;
  onChange: (codigo: string) => void;
  error?: string;
  autoFocus?: boolean;
  disabled?: boolean;
}

export const CODE_LENGTH = 6;
export const isCompleteCode = (codigo: string) => new RegExp(`^\\d{${CODE_LENGTH}}$`).test(codigo);

export function CodeField({ value, onChange, error, autoFocus, disabled }: Props) {
  const id = useId();
  const ayudaId = useId();
  const errorId = useId();
  return (
    <div className="grid gap-1">
      <label htmlFor={id} className="text-sm font-medium text-fg">
        {t("totp.codeLabel")}
      </label>
      <input
        id={id}
        value={value}
        onChange={(e) => onChange(e.target.value.replace(/\D/g, "").slice(0, CODE_LENGTH))}
        inputMode="numeric"
        autoComplete="one-time-code"
        pattern="[0-9]*"
        maxLength={CODE_LENGTH}
        autoFocus={autoFocus}
        disabled={disabled}
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? `${ayudaId} ${errorId}` : ayudaId}
        className={cn(
          "num h-10 w-full rounded-control border bg-surface px-3 text-center text-title tracking-[0.4em] text-fg",
          "transition-colors duration-(--dur-fast) ease-spazia placeholder:text-placeholder hover:border-fg-3 disabled:opacity-50",
          error ? "border-critical" : "border-border-strong",
        )}
        placeholder={t("totp.codePlaceholder")}
      />
      <p id={ayudaId} className="text-xs text-fg-3">
        {t("totp.codeHint")}
      </p>
      {error ? (
        <p id={errorId} role="alert" className="text-sm text-critical-fg">
          {error}
        </p>
      ) : null}
    </div>
  );
}
