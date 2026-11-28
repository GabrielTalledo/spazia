// Plazos de conservación por tipo de dato (FE-94, RNF-14): lista de solo lectura en lenguaje de persona, con carga, error y vacío.
// Sin equivalente en el MVP; base: las tarjetas de ProfileView y el patrón de filas de una línea de la auditoría.
import { useQuery } from "@tanstack/react-query";
import { Clock, Hourglass } from "lucide-react";
import { Button } from "../../../components/ui/Button";
import { EmptyState } from "../../../components/ui/EmptyState";
import { Skeleton } from "../../../components/ui/Skeleton";
import { registerMessages, t, type Key } from "../../../i18n";
import { getRetention, type RetentionEntry } from "./api";
import { privacyMessages } from "./messages";

registerMessages(privacyMessages);

const COLUMNAS = "md:grid-cols-[1.4fr_0.8fr_1.4fr]";
const MECANISMOS: Record<string, Key> = {
  account_deletion: "privacy.retention.how.account_deletion",
  scheduled_purge: "privacy.retention.how.scheduled_purge",
  partition_drop: "privacy.retention.how.partition_drop",
};

/** Plazo legible: nulo dura mientras la cuenta esté activa; cero, hasta que la sesión venza. */
export function termLabel(dias: number | null): string {
  if (dias === null) return t("privacy.retention.whileActive");
  if (dias === 0) return t("privacy.retention.onExpiry");
  return t("privacy.retention.days", { n: new Intl.NumberFormat("es-PE").format(dias) });
}

export const mechanismLabel = (m: string) => t(MECANISMOS[m] ?? "privacy.retention.how.other");

function Fila({ item }: { item: RetentionEntry }) {
  return (
    <li className={`grid gap-0.5 border-b border-border py-2 last:border-b-0 md:items-center md:gap-3 ${COLUMNAS}`}>
      <span className="min-w-0 text-sm font-medium text-fg">{item.description}</span>
      <span className="text-sm text-fg tabular-nums">{termLabel(item.retention_days)}</span>
      <span className="min-w-0 text-xs text-fg-3 md:text-sm">{mechanismLabel(item.mechanism)}</span>
    </li>
  );
}

export function RetentionPanel() {
  const consulta = useQuery({ queryKey: ["privacy", "retention"], queryFn: getRetention });
  const items = consulta.data ?? [];
  return (
    <section
      aria-labelledby="retention-title"
      className="grid gap-3 rounded-card border border-border bg-surface p-(--pad-card) shadow-card"
    >
      <div className="flex items-start gap-2">
        <span className="inline-flex size-8 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
          <Clock size={16} aria-hidden="true" />
        </span>
        <div className="min-w-0 flex-1">
          <h2 id="retention-title" className="text-base font-semibold text-fg">
            {t("privacy.retention.title")}
          </h2>
          <p className="text-xs text-fg-3">{t("privacy.retention.hint")}</p>
        </div>
      </div>
      {consulta.isPending ? (
        <div className="grid gap-2" role="status" aria-label={t("state.loading")}>
          <Skeleton className="h-8" />
          <Skeleton className="h-8" />
          <Skeleton className="h-8" />
        </div>
      ) : consulta.isError ? (
        <div role="alert" className="flex flex-wrap items-center gap-3 text-sm text-critical-fg">
          {t("privacy.retention.error")}
          <Button variant="outline" onClick={() => void consulta.refetch()}>
            {t("privacy.retention.retry")}
          </Button>
        </div>
      ) : items.length === 0 ? (
        <EmptyState icon={Hourglass} title={t("privacy.retention.empty")} />
      ) : (
        <div>
          <div
            aria-hidden="true"
            className={`hidden gap-3 border-b border-border pb-1 text-xs font-medium text-fg-3 md:grid ${COLUMNAS}`}
          >
            <span>{t("privacy.retention.col.data")}</span>
            <span>{t("privacy.retention.col.term")}</span>
            <span>{t("privacy.retention.col.how")}</span>
          </div>
          <ul aria-label={t("privacy.retention.list")}>
            {items.map((item) => (
              <Fila key={item.data_type} item={item} />
            ))}
          </ul>
        </div>
      )}
    </section>
  );
}
