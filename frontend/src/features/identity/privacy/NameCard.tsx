// «Corregir mi nombre» (FE-94, SPEC-018 R5, rectificación ARCO): valida 1 a 80 caracteres, guarda con PATCH /me y refleja el nombre en la cáscara.
// Sin equivalente en el MVP; base: Field y las tarjetas del perfil. El error del servidor se traduce, nunca se muestra crudo.
import { Check, UserPen } from "lucide-react";
import { useContext, useId, useState, type FormEvent } from "react";
import { RenameContext, useMe } from "../../../app/useSession";
import { Button } from "../../../components/ui/Button";
import { Field } from "../../../components/ui/Field";
import { registerMessages, t } from "../../../i18n";
import { problemStatus } from "../http";
import { nameIssue, rectifyMe } from "./api";
import { privacyMessages } from "./messages";

registerMessages(privacyMessages);

export function NameCard() {
  const id = useId();
  const me = useMe();
  const rename = useContext(RenameContext);
  const [texto, setTexto] = useState(me.display_name);
  const [error, setError] = useState<string | undefined>();
  const [estado, setEstado] = useState<"idle" | "saving" | "saved">("idle");
  const igual = texto.trim() === me.display_name;
  const enviar = async (e: FormEvent) => {
    e.preventDefault();
    const problema = nameIssue(texto);
    if (problema) return setError(t(problema));
    setError(undefined);
    setEstado("saving");
    try {
      const nuevo = await rectifyMe(texto.trim());
      rename(nuevo.display_name);
      setTexto(nuevo.display_name);
      setEstado("saved");
    } catch (fallo) {
      setError(t(problemStatus(fallo) === 400 ? "privacy.name.invalid" : "privacy.name.error"));
      setEstado("idle");
    }
  };
  return (
    <section
      aria-labelledby="name-title"
      className="grid gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
    >
      <div className="flex items-start gap-2">
        <span className="inline-flex size-8 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
          <UserPen size={16} aria-hidden="true" />
        </span>
        <div className="min-w-0 flex-1">
          <h2 id="name-title" className="text-base font-semibold text-fg">
            {t("privacy.name.title")}
          </h2>
          <p className="text-xs text-fg-3">{t("privacy.name.hint")}</p>
        </div>
      </div>
      <form noValidate onSubmit={(e) => void enviar(e)} className="grid gap-3 sm:max-w-md">
        <Field id={id} label={t("privacy.name.label")} hint={t("privacy.name.help")} error={error}>
          <input
            id={id}
            type="text"
            value={texto}
            autoComplete="name"
            aria-invalid={error ? true : undefined}
            aria-describedby={`${id}-hint${error ? ` ${id}-err` : ""}`}
            onChange={(e) => {
              setTexto(e.target.value);
              setError(undefined);
              setEstado("idle");
            }}
            className="h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg hover:border-fg-3 aria-invalid:border-critical"
          />
        </Field>
        <div className="flex flex-wrap items-center gap-3">
          <Button type="submit" disabled={estado === "saving" || igual}>
            {t(estado === "saving" ? "privacy.name.saving" : "privacy.name.save")}
          </Button>
          <p role="status" aria-live="polite" className="inline-flex items-center gap-1 text-xs text-ok-fg">
            {estado === "saved" ? (
              <>
                <Check size={14} aria-hidden="true" />
                {t("privacy.name.saved")}
              </>
            ) : null}
          </p>
        </div>
      </form>
    </section>
  );
}
