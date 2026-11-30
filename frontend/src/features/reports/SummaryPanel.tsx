// Resumen en prosa de un reporte (FE-115, DLT-019, RF-14): se genera, cada cifra se comprueba contra los datos y solo se
// publica si todas coinciden. La cifra que no coincide se marca y bloquea la publicación; el texto no se edita, se regenera.
import { CircleAlert, CircleCheck, Sparkles, X } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Module, Toast } from "../notifications/parts";
import { formatLima } from "../tasks/format";
import type { Report, ReportSummary } from "./api";
import { useRuleInsights, useSummary, useSummaryActions } from "./hooks";
import { Insights } from "./Insights";
import { periodOf } from "./ReportList";
import { canPublish, pieces, STATUS, summaryError } from "./summaryModel";
import { localizeTimes } from "../../lib/datetime";

function Paragraph({ text, figures }: ReportSummary["paragraphs"][number]) {
  return (
    <p className="text-sm leading-relaxed text-fg">
      {pieces({ text, figures }).map((p, i) =>
        p.verified === undefined ? (
          localizeTimes(p.text)
        ) : (
          <span
            key={i}
            title={p.fact ? t("reports.summary.figure.from", { fact: p.fact }) : undefined}
            className={
              p.verified
                ? "num rounded-chip bg-ok-bg px-0.5 font-medium whitespace-nowrap text-ok-fg"
                : "num rounded-chip bg-critical-bg px-0.5 font-medium whitespace-nowrap text-critical-fg underline decoration-wavy underline-offset-2"
            }
          >
            {localizeTimes(p.text)}
            <span className="sr-only">
              {t(p.verified ? "reports.summary.figure.ok" : "reports.summary.figure.bad")}
            </span>
          </span>
        ),
      )}
    </p>
  );
}

function Notice({ summary }: { summary: ReportSummary }) {
  if (summary.status === "published")
    return (
      <p className="flex items-center gap-1.5 text-xs text-ok-fg">
        <CircleCheck size={14} aria-hidden="true" />
        {t("reports.summary.publishedNote", { date: summary.published_at ? formatLima(summary.published_at) : "" })}
      </p>
    );
  if (summary.unverified_count > 0)
    return (
      <p role="alert" className="flex items-start gap-1.5 rounded-control bg-critical-bg p-2 text-sm text-critical-fg">
        <CircleAlert size={14} aria-hidden="true" className="mt-0.5 shrink-0" />
        {t("reports.summary.blockedNote", { n: summary.unverified_count })}
      </p>
    );
  if (summary.stale)
    return (
      <p role="alert" className="flex items-start gap-1.5 rounded-control bg-warn-bg p-2 text-sm text-warn-fg">
        <CircleAlert size={14} aria-hidden="true" className="mt-0.5 shrink-0" />
        {t("reports.summary.staleNote")}
      </p>
    );
  return (
    <p className="flex items-center gap-1.5 text-xs text-ok-fg">
      <CircleCheck size={14} aria-hidden="true" />
      {t("reports.summary.verifiedOk")}
    </p>
  );
}

export function SummaryPanel({ spaceId, report, onClose }: { spaceId: string; report: Report; onClose: () => void }) {
  const q = useSummary(spaceId, report.report_id);
  const { generate, publish } = useSummaryActions(spaceId, report.report_id);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const summary = q.data ?? null;
  // Sin resumen (antes de generar, o con la IA apagada, caída o sin presupuesto) queda la lectura por reglas.
  const rules = useRuleInsights(spaceId, report.report_id, q.status === "success" && !summary);
  const busy = generate.isPending || publish.isPending;
  const fail = (e: unknown) => setAviso({ text: t(summaryError(e)), error: true });
  const run = (force: boolean) => {
    setAviso(null);
    generate.mutate(force, { onError: fail });
  };
  const status = summary ? STATUS[summary.status] : null;
  return (
    <Module
      title={t("reports.summary.title")}
      hint={t("reports.summary.for", { period: periodOf(report) })}
      icon={Sparkles}
      action={
        <Button variant="ghost" aria-label={t("reports.summary.close")} onClick={onClose}>
          <X size={14} aria-hidden="true" />
        </Button>
      }
    >
      {q.status === "pending" ? <Skeleton className="h-28" /> : null}
      {q.status === "error" ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t("reports.summary.loadError")}
        </p>
      ) : null}
      {q.status === "success" && !summary ? (
        <div className="grid gap-2">
          <p className="text-sm text-fg-2">{t("reports.summary.intro")}</p>
          <div>
            <Button disabled={busy} onClick={() => run(false)}>
              <Sparkles size={14} aria-hidden="true" />
              {t(generate.isPending ? "reports.summary.generating" : "reports.summary.generate")}
            </Button>
          </div>
          {rules.data ? (
            <div className="grid gap-2 border-t border-border pt-3">
              <div>
                <Badge tone="outline" dot={false}>
                  {t("reports.summary.insights.rules")}
                </Badge>
              </div>
              <Insights set={rules.data} />
            </div>
          ) : null}
        </div>
      ) : null}
      {summary && status ? (
        <div className="grid gap-3">
          <div className="flex flex-wrap items-center gap-2">
            <Badge tone={status.tone}>{t(status.key)}</Badge>
            <Badge tone="outline" dot={false}>
              {t("reports.summary.generated")}
            </Badge>
            {summary.cached ? <span className="text-xs text-fg-3">{t("reports.summary.cached")}</span> : null}
          </div>
          <Notice summary={summary} />
          <div className="grid gap-2 rounded-control border border-border bg-sunken p-3">
            {summary.paragraphs.map((p, i) => (
              <Paragraph key={i} {...p} />
            ))}
          </div>
          <Insights set={summary.insights} />
          {summary.status !== "published" ? (
            <div className="flex flex-wrap gap-2">
              <Button
                disabled={busy || !canPublish(summary)}
                onClick={() =>
                  publish.mutate(undefined, {
                    onSuccess: () => setAviso({ text: t("reports.summary.published.done") }),
                    onError: fail,
                  })
                }
              >
                {t(publish.isPending ? "reports.summary.publishing" : "reports.summary.publish")}
              </Button>
              <Button variant="outline" disabled={busy} onClick={() => run(true)}>
                {t(generate.isPending ? "reports.summary.generating" : "reports.summary.regenerate")}
              </Button>
            </div>
          ) : null}
        </div>
      ) : null}
      <Toast text={aviso?.text ?? null} error={aviso?.error} />
    </Module>
  );
}
