// Cupo restante (rol de visita) o presupuesto en US$ (operación), con aviso al 80 % (FE-85, SPEC-019 R6, R7, R15).
import { Gauge } from "lucide-react";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../notifications/parts";
import type { Quota } from "./api";
import { budgetMeters, formatWhen, money, NEAR_LIMIT } from "./quota";

function Bar({ used, near, label }: { used: number; near: boolean; label: string }) {
  return (
    <div
      role="meter"
      aria-label={label}
      aria-valuemin={0}
      aria-valuemax={100}
      aria-valuenow={Math.round(used * 100)}
      className="h-1.5 overflow-hidden rounded-chip bg-sunken"
    >
      <div
        className={cn(
          "h-full origin-left rounded-chip transition-transform duration-(--dur-base) ease-spazia motion-reduce:transition-none",
          used >= 1 ? "bg-critical" : near ? "bg-warn" : "bg-accent",
        )}
        style={{ transform: `scaleX(${used})` }}
      />
    </div>
  );
}

function Questions({ quota }: { quota: Quota }) {
  const left = Math.max(0, quota.questions_remaining);
  const limit = quota.questions_limit;
  const used = limit > 0 ? Math.min(1, quota.questions_used / limit) : 1;
  const text =
    left === 0
      ? t("assistant.quota.exhausted", { limit })
      : t(left === 1 ? "assistant.quota.remainingOne" : "assistant.quota.remaining", { n: left, limit });
  return (
    <div className="grid gap-1.5">
      <p aria-live="polite" className="num text-sm font-medium text-fg">
        {text}
      </p>
      <Bar used={used} near={used >= NEAR_LIMIT} label={t("assistant.quota.meter")} />
      <p className="text-xs text-fg-3">{t("assistant.quota.resets", { when: formatWhen(quota.resets_at) })}</p>
      <p className="text-xs text-fg-3">{t("assistant.quota.keeps")}</p>
    </div>
  );
}

function Budget({ quota }: { quota: Quota }) {
  const meters = budgetMeters(quota);
  return (
    <div className="grid gap-2">
      {meters.map((m) => (
        <div key={m.label} className="grid gap-1">
          <p className="flex justify-between gap-2 text-sm">
            <span className="text-fg-2">{t(m.label)}</span>
            <span className="num text-fg">
              {m.total === null
                ? t("assistant.budget.pct", { pct: Math.round(m.spent) })
                : t("assistant.budget.of", { spent: money(m.spent), total: money(m.total) })}
            </span>
          </p>
          <Bar used={m.used} near={m.near} label={t(m.label)} />
        </div>
      ))}
      {meters.some((m) => m.near) ? <p className="text-xs text-warn-fg">{t("assistant.budget.near")}</p> : null}
      <p className="text-xs text-fg-3">{t("assistant.quota.resets", { when: formatWhen(quota.resets_at) })}</p>
    </div>
  );
}

export function QuotaCard({ quota, error }: { quota: Quota | undefined; error: boolean }) {
  const visitor = quota?.role === "user";
  return (
    <Module icon={Gauge} title={t(quota && !visitor ? "assistant.budget.title" : "assistant.quota.title")}>
      {quota ? (
        visitor ? (
          <Questions quota={quota} />
        ) : (
          <Budget quota={quota} />
        )
      ) : error ? (
        <p className="text-sm text-critical-fg">{t("assistant.quota.unavailable")}</p>
      ) : (
        <Skeleton className="h-10" />
      )}
    </Module>
  );
}
