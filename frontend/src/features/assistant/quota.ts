// Lectura pura del cupo y del modo del asistente (FE-84, FE-85, SPEC-019 R6, R7, R9, R15): si se puede preguntar,
// por qué no, y qué medidores mostrar a cada rol. El aviso de tope cercano usa el 80 % de FE-85.
import type { MessageKey } from "../../i18n";
import type { Quota, QuotaReason } from "./api";

export const NEAR_LIMIT = 0.8;

const BLOCKED: ReadonlySet<QuotaReason> = new Set([
  "quota_exhausted",
  "budget_exhausted",
  "space_cap_reached",
  "platform_budget_exhausted",
]);

const REASON: Record<QuotaReason, MessageKey> = {
  ai_disabled: "assistant.reason.aiDisabled",
  provider_unavailable: "assistant.reason.providerUnavailable",
  quota_exhausted: "assistant.reason.quotaExhausted",
  budget_exhausted: "assistant.reason.budgetExhausted",
  space_cap_reached: "assistant.reason.spaceCap",
  platform_budget_exhausted: "assistant.reason.platformBudget",
};

export interface Mode {
  canAsk: boolean;
  /** Verdadero cuando el motivo es un tope de uso y no una indisponibilidad. */
  capped: boolean;
  reason: MessageKey | null;
}

export function modeOf(quota: Quota): Mode {
  const outOfQuestions = quota.role === "user" && quota.questions_remaining <= 0;
  const reason: QuotaReason | null = quota.reason ?? (outOfQuestions ? "quota_exhausted" : null);
  const canAsk = quota.mode === "ai" && !outOfQuestions;
  if (canAsk) return { canAsk, capped: false, reason: null };
  return {
    canAsk,
    capped: reason !== null && BLOCKED.has(reason),
    reason: reason ? REASON[reason] : "assistant.reason.other",
  };
}

export interface Meter {
  label: MessageKey;
  /** Fracción usada, entre 0 y 1. */
  used: number;
  spent: number;
  total: number | null;
  near: boolean;
}

function meter(label: MessageKey, spent: number | null | undefined, total: number | null | undefined): Meter | null {
  if (spent === null || spent === undefined || total === null || total === undefined) return null;
  const used = total > 0 ? Math.min(1, spent / total) : 1;
  return { label, used, spent, total, near: used >= NEAR_LIMIT };
}

/** Medidores de presupuesto de operador y administrador; el rol `user` no recibe importes. */
export function budgetMeters(quota: Quota): Meter[] {
  if (quota.role === "user") return [];
  const pct = quota.space_cap_used_pct;
  const space =
    pct === null || pct === undefined
      ? null
      : {
          label: "assistant.budget.space" as const,
          used: Math.min(1, pct / 100),
          spent: pct,
          total: null,
          near: pct >= 80,
        };
  return [
    meter("assistant.budget.day", quota.daily_spent_usd, quota.daily_budget_usd),
    meter("assistant.budget.month", quota.monthly_spent_usd, quota.monthly_budget_usd),
    space,
  ].filter((m): m is Meter => m !== null);
}

const MONEY = new Intl.NumberFormat("es-PE", { minimumFractionDigits: 2, maximumFractionDigits: 4 });
export const money = (value: number) => MONEY.format(value);

const WHEN = new Intl.DateTimeFormat("es-PE", {
  weekday: "short",
  day: "numeric",
  month: "short",
  hour: "2-digit",
  minute: "2-digit",
  hour12: false,
});
export const formatWhen = (iso: string) => WHEN.format(new Date(iso));
