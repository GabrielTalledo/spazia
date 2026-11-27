// Consumo diario de correo del administrador (D-17, DAT-02, CP-37): enviados frente al tope y avisos en espera por presupuesto.
import { Gauge } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useEmailBudget } from "./hooks";
import { budgetView } from "./model";
import { Module, Toast } from "./parts";

const BARRA = { ok: "bg-ok", warn: "bg-warn", critical: "bg-critical" } as const;

export function BudgetCard() {
  const q = useEmailBudget(true);
  return (
    <Module title={t("notif.budget.title")} hint={t("notif.budget.hint")} icon={Gauge}>
      {q.status === "pending" ? (
        <Skeleton className="h-10" />
      ) : q.status === "error" ? (
        <Toast text={t("notif.budget.error")} error />
      ) : (
        (() => {
          const v = budgetView(q.data);
          const tono = v.tone === "critical" || v.tone === "warn" ? v.tone : "ok";
          return (
            <div className="grid gap-2">
              <div className="flex items-center justify-between gap-2">
                <span className="num text-sm font-medium text-fg">
                  {t("notif.budget.used", { used: q.data.used, limit: q.data.daily_limit })}
                </span>
                <Badge tone={v.tone}>{t(v.left === 0 ? "notif.budget.full" : v.status.key)}</Badge>
              </div>
              <div
                role="meter"
                aria-label={t("notif.budget.meter")}
                aria-valuemin={0}
                aria-valuemax={q.data.daily_limit}
                aria-valuenow={Math.min(q.data.used, q.data.daily_limit)}
                className="h-1.5 overflow-hidden rounded-full bg-sunken"
              >
                <div
                  className={cn(
                    "h-full w-full origin-left rounded-full transition-transform duration-(--dur-base) ease-spazia motion-reduce:transition-none",
                    BARRA[tono],
                  )}
                  style={{ transform: `scaleX(${v.pct / 100})` }}
                />
              </div>
              <div className="num flex justify-between gap-2 text-xs text-fg-2">
                <span>{t("notif.budget.left", { n: v.left })}</span>
                <span>
                  {q.data.pending_budget_count
                    ? t("notif.budget.pending", { n: q.data.pending_budget_count })
                    : t("notif.budget.pendingNone")}
                </span>
              </div>
              {v.left === 0 ? <p className="text-xs text-critical-fg">{t(v.status.key)}</p> : null}
            </div>
          );
        })()
      )}
    </Module>
  );
}
