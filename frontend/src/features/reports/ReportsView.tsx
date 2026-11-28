// Vista «Reportes» (/ops/reports, FE-73, F-05): el operador y el administrador generan informes de un espacio bajo demanda,
// ven su estado y los descargan por un enlace temporal. Los programados se crean en «Tareas programadas».
// Base: patrón de tablas con panel lateral de Avisos; sin equivalente en el MVP, DLT-029.
import { FileText, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { useSearchParams } from "react-router";
import { ApiError } from "../../api/http";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { Toast } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { downloadReport, type Report, type ReportCreate } from "./api";
import { useReports, useRequestReport } from "./hooks";
import { reportsMessages } from "./messages";
import { ReportForm } from "./ReportForm";
import { ReportList } from "./ReportList";
import { SummaryPanel } from "./SummaryPanel";

registerMessages(reportsMessages);

type Aviso = { text: string; error?: boolean };

export default function ReportsView() {
  const [params, setParams] = useSearchParams();
  const { espacios, status } = useSpaces();
  const espacio = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0] ?? null;
  const spaceId = espacio?.space_id ?? "";
  const lista = useReports(spaceId);
  const pedir = useRequestReport(spaceId);
  const [aviso, setAviso] = useState<Aviso | null>(null);
  const [bajando, setBajando] = useState<string | null>(null);
  const [resumenDe, setResumenDe] = useState<string | null>(null);
  const reportes = lista.data?.pages.flatMap((p) => p.items) ?? [];
  const enProceso = reportes.some((r) => r.status === "queued" || r.status === "running");

  const solicitar = (body: ReportCreate) =>
    pedir.mutate(body, {
      onSuccess: () => setAviso({ text: t("reports.form.requested") }),
      onError: (e) =>
        setAviso({
          text: t(e instanceof ApiError && e.status === 403 ? "reports.form.denied" : "reports.form.error"),
          error: true,
        }),
    });

  const descargar = async (r: Report) => {
    setBajando(r.report_id);
    try {
      const { url } = await downloadReport(spaceId, r.report_id);
      const a = document.createElement("a");
      a.href = url;
      a.target = "_blank";
      a.rel = "noopener noreferrer";
      a.click();
      setAviso({ text: t("reports.downloadOpened") });
    } catch (e) {
      setAviso({
        text: t(e instanceof ApiError && e.status === 409 ? "reports.downloadNotReady" : "reports.downloadError"),
        error: true,
      });
    } finally {
      setBajando(null);
    }
  };

  const cuerpo = () => {
    if (status === "pending" || lista.status === "pending")
      return (
        <div aria-hidden="true" className="grid gap-1">
          {[0, 1, 2, 3].map((i) => (
            <Skeleton key={i} className="h-9" />
          ))}
        </div>
      );
    if (lista.status === "error") {
      const vetada = lista.error instanceof ApiError && lista.error.status === 403;
      return (
        <EmptyState
          icon={TriangleAlert}
          title={t(vetada ? "reports.forbidden" : "reports.error")}
          hint={t(vetada ? "reports.forbiddenHint" : "state.errorHint")}
          action={vetada ? undefined : <Button onClick={() => void lista.refetch()}>{t("state.retry")}</Button>}
        />
      );
    }
    if (reportes.length === 0)
      return <EmptyState icon={FileText} title={t("reports.empty")} hint={t("reports.emptyHint")} />;
    return (
      <>
        <ReportList
          reports={reportes}
          downloading={bajando}
          onDownload={(r) => void descargar(r)}
          openSummary={resumenDe}
          onSummary={(r) => setResumenDe((a) => (a === r.report_id ? null : r.report_id))}
        />
        {lista.hasNextPage ? (
          <Button variant="outline" disabled={lista.isFetchingNextPage} onClick={() => void lista.fetchNextPage()}>
            {t("reports.more")}
          </Button>
        ) : null}
      </>
    );
  };

  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1">
          <h1 className="text-title font-semibold text-fg">{t("reports.title")}</h1>
          <p className="text-sm text-fg-2">{t("reports.hint")}</p>
        </div>
        {espacios.length > 1 ? (
          <label className="flex items-center gap-2 text-sm text-fg-2">
            {t("reports.space.label")}
            <NativeSelect
              className="w-56"
              value={espacio?.slug ?? ""}
              onChange={(e) => {
                setAviso(null);
                setParams((p) => new URLSearchParams({ ...Object.fromEntries(p), [SPACE_PARAM]: e.target.value }), {
                  replace: true,
                });
              }}
            >
              {espacios.map((e) => (
                <option key={e.space_id} value={e.slug}>
                  {e.name}
                </option>
              ))}
            </NativeSelect>
          </label>
        ) : null}
      </header>
      {status === "success" && !espacio ? (
        <EmptyState icon={FileText} title={t("reports.space.none")} hint={t("reports.space.noneHint")} />
      ) : (
        <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(320px,400px)_minmax(0,1fr)]">
          <ReportForm key={spaceId} busy={pedir.isPending} onSubmit={solicitar} />
          <div className="grid min-w-0 gap-2 rounded-card border border-border bg-surface p-(--pad-card) shadow-card">
            <div className="flex items-center justify-between gap-2">
              <h2 className="text-base font-semibold text-fg">{t("reports.list")}</h2>
              {lista.status === "success" ? (
                <span className="num text-xs text-fg-3">{t("reports.count", { n: reportes.length })}</span>
              ) : null}
            </div>
            <Toast text={aviso?.text ?? null} error={aviso?.error} />
            {enProceso ? <p className="text-xs text-fg-3">{t("reports.working")}</p> : null}
            {cuerpo()}
          </div>
          {resumenDe && reportes.some((r) => r.report_id === resumenDe) ? (
            <div className="xl:col-start-2">
              <SummaryPanel
                key={resumenDe}
                spaceId={spaceId}
                report={reportes.find((r) => r.report_id === resumenDe) as Report}
                onClose={() => setResumenDe(null)}
              />
            </div>
          ) : null}
        </div>
      )}
    </section>
  );
}
