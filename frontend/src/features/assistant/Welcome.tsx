// Bienvenida de una conversación vacía (FE-74, CQ-01 a CQ-12): preguntas de ejemplo según el rol, que rellenan y
// envían con un clic. Importada del MVP (asistente/Welcome, DLT-029).
import { MessageSquareText } from "lucide-react";
import { t, type MessageKey } from "../../i18n";
import type { Quota } from "./api";
import { localizeTimes } from "../../lib/datetime";

const VISITOR: MessageKey[] = [
  "assistant.suggest.now",
  "assistant.suggest.slots",
  "assistant.suggest.busy",
  "assistant.suggest.events",
];
const OPERATOR: MessageKey[] = [
  "assistant.suggest.profile",
  "assistant.suggest.alerts",
  "assistant.suggest.node",
  "assistant.suggest.plan",
];

export const suggestionsFor = (role: Quota["role"]) => (role === "user" ? VISITOR : OPERATOR);

export function Welcome({ role, onAsk }: { role: Quota["role"]; onAsk: (question: string) => void }) {
  return (
    <div className="motion-fade grid content-start gap-2 p-1">
      <h3 className="text-base font-semibold text-fg">{t("assistant.welcome.title")}</h3>
      <p className="text-sm text-fg-2">{t("assistant.welcome.hint")}</p>
      <ul className="grid gap-1.5 sm:grid-cols-2">
        {suggestionsFor(role).map((key) => (
          <li key={key} className="min-w-0">
            <button
              type="button"
              onClick={() => onAsk(localizeTimes(t(key)))}
              className="flex h-full w-full items-start gap-2 rounded-card border border-border bg-surface p-2.5 text-left text-sm text-fg transition-[colors,transform] duration-(--dur-fast) ease-spazia hover:border-accent hover:bg-hover active:scale-[0.99] motion-reduce:transition-none"
            >
              <MessageSquareText size={14} aria-hidden="true" className="mt-0.5 shrink-0 text-accent" />
              <span className="min-w-0">{localizeTimes(t(key))}</span>
            </button>
          </li>
        ))}
      </ul>
    </div>
  );
}
