// Pestaña «Parte diario»: lo ocurrido ayer y lo previsto para hoy, con las cifras y su resumen redactado (FE-113).
import { ClipboardList, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatNumber } from "../../routes/panel/lib/format";
import type { DailyReport } from "./api";
import { useDailyReport, useDailyReports } from "./hooks";
import { formatInstant } from "./model";
import { Box, Rows } from "./parts";

const DAY = new Intl.DateTimeFormat("es-PE", { timeZone: "UTC", weekday: "short", day: "numeric", month: "short" });
const formatDate = (date: string) => DAY.format(new Date(`${date}T12:00:00Z`));
const limaDate = (ms: number) => new Intl.DateTimeFormat("sv-SE", { timeZone: "America/Lima" }).format(new Date(ms));

/** Rótulo y su texto, o el valor con su unidad; lo que no se midió se declara, nunca se muestra como cero. */
function Fact({ fact }: { fact: DailyReport["sections"][number]["facts"][number] }) {
  const cifra = fact.value === null ? null : `${formatNumber(fact.value)}${fact.unit ? ` ${fact.unit}` : ""}`;
  const valor = fact.text ?? cifra;
  return (
    <li className="flex flex-wrap items-baseline justify-between gap-x-3 border-b border-border py-1 text-sm last:border-0">
      <span className="text-fg-2">{fact.label}</span>
      <span className={cn("num ml-auto text-right", valor === null ? "text-fg-2" : "font-semibold text-fg")}>
        {valor ?? t("comms.delivery.noData")}
      </span>
    </li>
  );
}

function Detail({ report }: { report: DailyReport }) {
  return (
    <Box
      title={formatDate(report.report_date)}
      aside={
        <span className="num text-xs text-fg-2">
          {t("comms.daily.generated", { date: formatInstant(report.generated_at) })}
        </span>
      }
    >
      {report.narrative?.length ? (
        <div className="grid gap-1 rounded-control bg-accent-soft p-2">
          <h3 className="text-sm font-semibold text-fg">{t("comms.daily.summary")}</h3>
          {report.narrative.map((p, i) => (
            <p key={i} className="text-sm text-fg">
              {p.text}
            </p>
          ))}
          <p className="text-xs text-fg-2">{t("comms.daily.aiNote")}</p>
        </div>
      ) : (
        <p className="text-xs text-fg-2">{t("comms.daily.noNarrative")}</p>
      )}
      <div className="grid gap-x-6 gap-y-(--gap) lg:grid-cols-2">
        {report.sections.map((s) => (
          <div key={s.section} className="grid content-start gap-1">
            <h3 className="text-sm font-semibold text-fg">{s.label}</h3>
            {s.facts.length ? (
              <ul className="grid">
                {s.facts.map((f) => (
                  <Fact key={f.label} fact={f} />
                ))}
              </ul>
            ) : (
              <p className="text-sm text-fg-2">{t("comms.daily.noFacts")}</p>
            )}
          </div>
        ))}
      </div>
    </Box>
  );
}

export function DailyOpsTab({ spaceId }: { spaceId: string }) {
  const [rango] = useState(() => ({ from: limaDate(Date.now() - 30 * 86_400_000), to: limaDate(Date.now()) }));
  const lista = useDailyReports(spaceId, rango.from, rango.to);
  const partes = [...(lista.data?.items ?? [])].sort((a, b) => b.report_date.localeCompare(a.report_date));
  const [elegido, setElegido] = useState("");
  const fecha = elegido || (partes[0]?.report_date ?? "");
  const detalle = useDailyReport(spaceId, fecha);

  if (lista.status === "pending") return <Rows />;
  if (lista.status === "error" || detalle.status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("comms.daily.error")}
        hint={t("state.errorHint")}
        action={
          <Button onClick={() => void (lista.status === "error" ? lista : detalle).refetch()}>
            {t("state.retry")}
          </Button>
        }
      />
    );
  if (partes.length === 0)
    return <EmptyState icon={ClipboardList} title={t("comms.daily.empty")} hint={t("comms.daily.emptyHint")} />;
  return (
    <div className="grid gap-(--gap) max-md:items-start md:grid-cols-[15rem_minmax(0,1fr)] lg:flex-1">
      <Box title={t("comms.daily.title")}>
        <ul className="grid max-h-64 gap-1 overflow-y-auto p-0.5 md:max-h-[70vh]">
          {partes.map((p) => (
            <li key={p.report_date}>
              <button
                type="button"
                aria-current={p.report_date === fecha ? "date" : undefined}
                onClick={() => setElegido(p.report_date)}
                className={cn(
                  "flex w-full flex-wrap items-center justify-between gap-x-2 gap-y-0.5 rounded-control border px-2 py-1 text-left text-sm text-fg transition-colors duration-(--dur-fast) motion-reduce:transition-none",
                  p.report_date === fecha ? "border-accent bg-accent-soft" : "border-transparent hover:bg-hover",
                )}
              >
                <span className="num whitespace-nowrap">{formatDate(p.report_date)}</span>
                <Badge tone={p.status === "ready" ? "ok" : "warn"}>
                  {t(p.status === "ready" ? "comms.daily.ready" : "comms.daily.partial")}
                </Badge>
              </button>
            </li>
          ))}
        </ul>
      </Box>
      {detalle.data ? <Detail report={detalle.data} /> : <Rows />}
    </div>
  );
}
