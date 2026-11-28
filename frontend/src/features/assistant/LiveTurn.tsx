// Turno en curso (FE-74): pasos de consulta con nombres legibles, texto que llega en flujo, detención y fallo con
// reintento cuando conviene. Adaptado del MVP (asistente/LiveTurn y FailureNotice, DLT-029).
import { LoaderCircle, RotateCcw, TriangleAlert } from "lucide-react";
import { useEffect, useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import type { Failure } from "./failure";
import { Answer, Question } from "./Messages";
import type { Lookup } from "./present";
import { toolTitle } from "./results";
import type { Turn } from "./turn";

function useSecondsLeft(until: number | null): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (until === null) return;
    const timer = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(timer);
  }, [until]);
  return until === null ? 0 : Math.max(0, Math.ceil((until - now) / 1000));
}

function FailureNotice({ failure, onRetry }: { failure: Failure; onRetry: () => void }) {
  const wait = useSecondsLeft(failure.retryAt);
  return (
    <li role="alert" className="motion-fade grid gap-2 rounded-card border border-critical bg-critical-bg p-2.5">
      <p className="flex items-center gap-2 text-sm font-semibold text-critical-fg">
        <TriangleAlert size={14} aria-hidden="true" />
        {t("assistant.failure.title")}
      </p>
      <p className="text-sm text-fg">{t(failure.message)}</p>
      {wait > 0 ? <p className="num text-xs text-fg-2">{t("assistant.failure.wait", { n: wait })}</p> : null}
      {failure.retryable ? (
        <Button variant="outline" className="justify-self-start" disabled={wait > 0} onClick={onRetry}>
          <RotateCcw size={14} aria-hidden="true" />
          {t("assistant.failure.retry")}
        </Button>
      ) : null}
    </li>
  );
}

export function LiveTurn({ turn, lookup, onRetry }: { turn: Turn; lookup: Lookup; onRetry: () => void }) {
  const streaming = turn.status === "streaming";
  return (
    <>
      <Question text={turn.question} />
      {streaming ? (
        <li role="status" className="motion-fade grid gap-1 text-sm text-fg-2">
          <span className="flex items-center gap-2">
            <LoaderCircle size={14} aria-hidden="true" className="text-accent motion-safe:animate-spin" />
            {t(turn.text ? "assistant.step.writing" : "assistant.step.label")}
          </span>
          {turn.tools.map((tool, i) => (
            <span key={i} className="datum-flash pl-6 text-xs text-fg-3">
              {t(toolTitle(tool))}
            </span>
          ))}
        </li>
      ) : null}
      {turn.text || turn.results.length || turn.charts.length ? (
        <Answer text={turn.text} results={turn.results} charts={turn.charts} done={turn.done} lookup={lookup} />
      ) : null}
      {turn.status === "stopped" ? <li className="text-sm text-fg-3">{t("assistant.chat.stopped")}</li> : null}
      {turn.failure ? <FailureNotice failure={turn.failure} onRetry={onRetry} /> : null}
    </>
  );
}
