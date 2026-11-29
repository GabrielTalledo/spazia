// Datos de la propuesta en lenguaje de persona: espacio por su nombre, fecha local, personas, motivo y consecuencias.
// Nunca identificadores, códigos ni parámetros de la herramienta (FE-203, constitución 10).
import { t } from "../../../i18n";
import type { ProposedAction } from "./api";
import { whenLabel } from "./model";

export function ProposalDetails({ action }: { action: ProposedAction }) {
  const { when, people, reason, consequences } = action.summary;
  const facts: [string, string | null][] = [
    [t("assistant.action.space"), action.space.name],
    [t("assistant.action.when"), when ? whenLabel(when) : null],
    [t("assistant.action.people"), people === null ? null : String(people)],
    [t("assistant.action.reason"), reason],
  ];
  return (
    <div className="grid gap-2">
      <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-3 gap-y-0.5 text-sm">
        {facts.map(([label, text]) =>
          text ? (
            <div key={label} className="contents">
              <dt className="text-fg-2">{label}</dt>
              <dd className="num break-words text-fg">{text}</dd>
            </div>
          ) : null,
        )}
      </dl>
      {consequences.length ? (
        <div className="grid gap-0.5">
          <p className="text-xs font-medium text-fg-2">{t("assistant.action.consequences")}</p>
          <ul className="grid list-disc gap-0.5 pl-4 text-sm text-fg">
            {consequences.map((line, i) => (
              <li key={i}>{line}</li>
            ))}
          </ul>
        </div>
      ) : null}
    </div>
  );
}
