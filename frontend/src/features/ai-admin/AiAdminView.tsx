// Vista «Inteligencia artificial» (/admin/ai, FE-116, R9): uso, costo, caché, bloqueos y estado del proveedor, más cuotas e
// interruptores. Solo el administrador; nunca muestra el texto de preguntas ni respuestas.
// Base: panel «IA generativa» del MVP (features/ia), adaptado a los tipos generados, al catálogo y a los tokens.
import { RefreshCw, ShieldAlert, TriangleAlert } from "lucide-react";
import { useMemo, useState } from "react";
import { t } from "../../i18n";
import { ApiError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { cn } from "../../lib/cn";
import type { GroupBy } from "./api";
import { BlocksSection, CallsSection } from "./CallsSection";
import { ControlsSection } from "./ControlsSection";
import { useUsage } from "./hooks";
import { RANGE_DAYS, rangeOf } from "./model";
import { Segmented } from "./Segmented";
import { UsageSection, UsageSkeleton } from "./UsageSection";

export default function AiAdminView() {
  const [days, setDays] = useState<(typeof RANGE_DAYS)[number]>(14);
  const [by, setBy] = useState<GroupBy>("day");
  const range = useMemo(() => rangeOf(days), [days]);
  const usage = useUsage(range.from, range.to, by);
  const vetada = usage.error instanceof ApiError && (usage.error.status === 403 || usage.error.status === 404);
  const listRange = { from: range.fromAt, to: range.toAt };

  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-x-2 gap-y-1">
        <div className="min-w-0 basis-full sm:basis-0 sm:flex-1">
          <h1 className="text-title font-semibold text-fg">{t("aiAdmin.title")}</h1>
          <p className="text-sm text-fg-2">{t("aiAdmin.hint")}</p>
        </div>
        {vetada ? null : (
          <>
            <Segmented
              label={t("aiAdmin.range.label")}
              value={days}
              onChange={setDays}
              options={RANGE_DAYS.map((n) => ({ value: n, label: t("aiAdmin.range.days", { n }) }))}
            />
            <Button variant="outline" onClick={() => void usage.refetch()} disabled={usage.isFetching}>
              <RefreshCw
                size={14}
                aria-hidden="true"
                className={cn(usage.isFetching && "animate-spin motion-reduce:animate-none")}
              />
              {t("aiAdmin.refresh")}
            </Button>
          </>
        )}
      </header>
      {vetada ? (
        <EmptyState icon={ShieldAlert} title={t("aiAdmin.forbidden.title")} hint={t("aiAdmin.forbidden.hint")} />
      ) : (
        <>
          {usage.status === "pending" ? <UsageSkeleton /> : null}
          {usage.status === "error" ? (
            <EmptyState
              icon={TriangleAlert}
              title={t("aiAdmin.error.title")}
              hint={t("aiAdmin.error.hint")}
              action={<Button onClick={() => void usage.refetch()}>{t("aiAdmin.retry")}</Button>}
            />
          ) : null}
          {usage.data ? <UsageSection data={usage.data} by={by} onBy={setBy} /> : null}
          <CallsSection range={listRange} />
          <BlocksSection range={listRange} />
          <ControlsSection />
        </>
      )}
    </section>
  );
}
