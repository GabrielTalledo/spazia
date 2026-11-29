// Mensajes de la conversación (FE-74, SPEC-019 R15): la pregunta de la persona y la respuesta del asistente, siempre
// rotulada como contenido generado y con los datos que la respaldan. Adaptado del MVP (asistente/Messages, DLT-029).
import { Check, Copy, Sparkles } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t, type MessageKey } from "../../i18n";
import type { ChartSpec, Done, ToolResult } from "./api";
import { ChartView } from "./ChartView";
import type { Lookup } from "./present";
import { LiveProposal } from "./proposals/LiveProposal";
import { ResultCard } from "./ResultCard";
import { proposalOf } from "./results";
import { toBlocks } from "./text";

const REFUSAL: Record<NonNullable<Done["refusal"]>, MessageKey> = {
  out_of_scope: "assistant.refusal.outOfScope",
  unsafe: "assistant.refusal.unsafe",
  unauthorized: "assistant.refusal.unauthorized",
};

export function Question({ text }: { text: string }) {
  return (
    <li className="motion-fade flex justify-end">
      <div className="max-w-[85%] rounded-card bg-accent-soft px-3 py-2 text-base whitespace-pre-wrap text-fg">
        <span className="sr-only">{`${t("assistant.chat.you")}: `}</span>
        {text}
      </div>
    </li>
  );
}

export function AnswerText({ text }: { text: string }) {
  return (
    <div className="grid max-w-prose gap-2 text-base leading-relaxed text-fg">
      {toBlocks(text).map((block, i) =>
        block.kind === "p" ? (
          <p key={i}>{block.text}</p>
        ) : (
          <ul key={i} className="grid list-disc gap-1 pl-5">
            {block.items.map((item, j) => (
              <li key={j}>{item}</li>
            ))}
          </ul>
        ),
      )}
    </div>
  );
}

function CopyButton({ text }: { text: string }) {
  const [copied, setCopied] = useState(false);
  const Icon = copied ? Check : Copy;
  return (
    <Button
      variant="ghost"
      size="icon"
      aria-label={t(copied ? "assistant.chat.copied" : "assistant.chat.copy")}
      onClick={() => void navigator.clipboard?.writeText(text).then(() => setCopied(true))}
    >
      <Icon size={14} aria-hidden="true" />
    </Button>
  );
}

interface AnswerProps {
  text: string;
  results: ToolResult[];
  charts?: ChartSpec[];
  done?: Done | null;
  lookup: Lookup;
}

export function Answer({ text, results, charts = [], done, lookup }: AnswerProps) {
  // En el historial el gráfico llega como un resultado más; en vivo, como evento propio.
  const drawn = charts.length
    ? charts
    : results.filter((r) => r.tool === "render_chart").map((r) => r.data as unknown as ChartSpec);
  const proposals = results.map(proposalOf).filter((id): id is string => id !== null);
  const data = results.filter((r) => r.tool !== "render_chart" && proposalOf(r) === null);
  return (
    <li className="motion-fade grid min-w-0 gap-2">
      <div className="flex flex-wrap items-center gap-2">
        <span className="inline-flex size-6 items-center justify-center rounded-control bg-accent-soft text-accent">
          <Sparkles size={14} aria-hidden="true" />
        </span>
        <span className="text-sm font-medium text-fg">{t("assistant.chat.bot")}</span>
        <Badge tone="outline" dot={false}>
          {t("assistant.generated")}
        </Badge>
        {text ? (
          <span className="ml-auto">
            <CopyButton text={text} />
          </span>
        ) : null}
      </div>
      <AnswerText text={text} />
      {done?.refusal ? <p className="text-sm text-warn-fg">{t(REFUSAL[done.refusal])}</p> : null}
      {done?.omitted_figures ? <p className="text-sm text-warn-fg">{t("assistant.chat.omitted")}</p> : null}
      {drawn.map((spec, i) => (
        <ChartView key={i} spec={spec} />
      ))}
      {proposals.map((id) => (
        <LiveProposal key={id} actionId={id} />
      ))}
      {data.length ? (
        <div className="grid min-w-0 gap-1">
          <h3 className="text-xs font-medium text-fg-3">{t("assistant.data.title")}</h3>
          {data.map((result) => (
            <ResultCard key={result.result_id} result={result} lookup={lookup} />
          ))}
        </div>
      ) : null}
    </li>
  );
}
