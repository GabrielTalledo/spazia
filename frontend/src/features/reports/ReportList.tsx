// Lista de reportes del espacio con su estado (FE-73): en cola, generándose, listo o con falla; los listos se descargan por
// un enlace temporal que se pide al pulsar «Descargar» y se abre en otra pestaña.
import { Download, LoaderCircle, Sparkles } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatDay, formatLima } from "../tasks/format";
import type { Report } from "./api";
import { KIND_LABEL, STATUS_LABEL } from "./model";
import { canSummarize } from "./summaryModel";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";
/** Columnas secundarias: en pantallas estrechas su dato pasa bajo el periodo, como en la lista de dispositivos. */
const WIDE = new Set(["kind", "format", "requested"]);

export const periodOf = (r: Pick<Report, "period_start" | "period_end">) =>
  r.period_start === r.period_end
    ? t("reports.period.one", { day: formatDay(r.period_start) })
    : t("reports.period.range", { from: formatDay(r.period_start), to: formatDay(r.period_end) });

export function ReportList({
  reports,
  downloading,
  onDownload,
  onSummary,
  openSummary,
}: {
  reports: Report[];
  downloading: string | null;
  onDownload: (r: Report) => void;
  onSummary: (r: Report) => void;
  openSummary: string | null;
}) {
  return (
    <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t("reports.list")}>
      <table className="w-full border-collapse">
        <caption className="sr-only">{t("reports.list")}</caption>
        <thead className="border-b border-border bg-sunken">
          <tr>
            {(["period", "kind", "format", "requested", "status"] as const).map((c) => (
              <th key={c} scope="col" className={cn(TH, WIDE.has(c) && "hidden md:table-cell")}>
                {t(`reports.col.${c}`)}
              </th>
            ))}
            <th scope="col" className={TH}>
              <span className="sr-only">{t("reports.col.actions")}</span>
            </th>
          </tr>
        </thead>
        <tbody className="divide-y divide-border">
          {reports.map((r) => {
            const estado = STATUS_LABEL[r.status];
            const formato = t(`reports.format.${r.format}`);
            const activo = r.status === "queued" || r.status === "running";
            return (
              <tr
                key={r.report_id}
                className="h-9 transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none"
              >
                <th scope="row" className={`${TD} num text-left font-medium`}>
                  {periodOf(r)}
                  <span className="block text-xs font-normal text-fg-2 md:hidden">
                    {[t(KIND_LABEL[r.kind]), formato].join(" · ")}
                  </span>
                </th>
                <td className={cn(TD, "hidden md:table-cell")}>{t(KIND_LABEL[r.kind])}</td>
                <td className={cn(TD, "hidden md:table-cell")}>{formato}</td>
                <td className={cn(TD, "num hidden text-fg-2 md:table-cell")}>
                  {r.created_at ? formatLima(r.created_at) : "—"}
                </td>
                <td className={cn(TD, "max-md:whitespace-normal")}>
                  <Badge tone={estado.tone} dot={!activo}>
                    {activo ? (
                      <LoaderCircle size={12} aria-hidden="true" className="animate-spin motion-reduce:animate-none" />
                    ) : null}
                    {t(estado.key)}
                  </Badge>
                  {r.summary_status && r.summary_status !== "none" ? (
                    <Badge
                      className="mt-1 md:mt-0 md:ml-2"
                      tone={
                        r.summary_status === "published" ? "ok" : r.summary_status === "blocked" ? "critical" : "accent"
                      }
                    >
                      {t(`reports.summary.state.${r.summary_status}`)}
                    </Badge>
                  ) : null}
                  {r.status === "failed" ? (
                    <span className="ml-2 text-xs text-fg-3">{t("reports.status.failedHint")}</span>
                  ) : null}
                </td>
                <td className={cn(TD, "flex flex-wrap items-center justify-end gap-1 max-md:whitespace-normal")}>
                  {canSummarize(r) ? (
                    <Button
                      variant="outline"
                      aria-pressed={openSummary === r.report_id}
                      aria-label={t("reports.summary.openLabel", { period: periodOf(r) })}
                      onClick={() => onSummary(r)}
                    >
                      <Sparkles size={14} aria-hidden="true" />
                      {t("reports.summary.open")}
                    </Button>
                  ) : null}
                  {r.status === "ready" ? (
                    <Button
                      variant="outline"
                      disabled={downloading === r.report_id}
                      aria-label={t("reports.downloadLabel", { period: periodOf(r), format: formato })}
                      onClick={() => onDownload(r)}
                    >
                      <Download size={14} aria-hidden="true" />
                      {t(downloading === r.report_id ? "reports.downloading" : "reports.download")}
                    </Button>
                  ) : null}
                </td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
