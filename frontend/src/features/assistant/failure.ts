// Modelo único de fallo de una pregunta (FE-74, FE-85): convierte el código estable del problema, antes o durante el
// flujo, en un texto del catálogo y dice si conviene reintentar. El detalle del servidor nunca llega a la pantalla.
import type { MessageKey } from "../../i18n";

export interface Failure {
  message: MessageKey;
  retryable: boolean;
  /** Instante (ms) a partir del cual se puede reintentar, si el servidor indicó una espera. */
  retryAt: number | null;
}

const BY_CODE: Record<string, [MessageKey, boolean]> = {
  ai_disabled: ["assistant.failure.aiDisabled", false],
  ai_unavailable: ["assistant.failure.aiUnavailable", false],
  provider_unavailable: ["assistant.failure.aiUnavailable", true],
  conversation_expired: ["assistant.failure.expired", false],
  quota_exhausted: ["assistant.failure.quota", false],
  budget_exhausted: ["assistant.failure.budget", false],
  space_cap_reached: ["assistant.failure.spaceCap", false],
  platform_budget_exhausted: ["assistant.failure.platformBudget", false],
  rate_limited: ["assistant.failure.rate", true],
  space_required: ["assistant.failure.space", false],
  turn_limit_reached: ["assistant.failure.turnLimit", false],
  network: ["assistant.failure.network", true],
};

export function failureOf(code: string | null | undefined, retryAfter: number | null = null, now = 0): Failure {
  const [message, retryable] = (code && Object.hasOwn(BY_CODE, code) ? BY_CODE[code] : undefined) ?? [
    "assistant.failure.generic" as const,
    true,
  ];
  return { message, retryable, retryAt: retryAfter === null ? null : now + retryAfter * 1000 };
}
