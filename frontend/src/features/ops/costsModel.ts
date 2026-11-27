// Lógica pura del panel de costos (FE-93, RNF-11): proyección al cierre, uso del presupuesto y nombre legible del servicio.
// El servidor entrega nombres de servicio de la nube; aquí se traducen al catálogo y nunca se muestran tal cual.
import type { BadgeTone } from "../../components/ui/Badge";
import type { Key } from "../../i18n";
import type { CostSummary } from "./api";

type Servicio = CostSummary["items"][number];

const SERVICIOS: [RegExp, Key][] = [
  [/rds|relational|aurora|database/i, "costs.service.database"],
  [/lambda|function/i, "costs.service.functions"],
  [/s3|storage/i, "costs.service.storage"],
  [/cloudfront|cdn/i, "costs.service.web"],
  [/iot/i, "costs.service.nodes"],
  [/bedrock|\bai\b|assistant/i, "costs.service.assistant"],
  [/ecs|fargate|ec2|compute|app ?runner/i, "costs.service.platform"],
  [/\bses\b|email|mail/i, "costs.service.mail"],
  [/cloudwatch|logs?\b|monitor/i, "costs.service.observability"],
  [/route ?53|dns/i, "costs.service.domain"],
  [/transfer|network|vpc|nat\b/i, "costs.service.network"],
];

export const serviceKey = (servicio: string): Key =>
  SERVICIOS.find(([patron]) => patron.test(servicio))?.[1] ?? "costs.service.other";

const usd = new Intl.NumberFormat("es-PE", { style: "currency", currency: "USD", maximumFractionDigits: 2 });
export const money = (n: number | null | undefined) => (n === null || n === undefined ? null : usd.format(n));

/** Mes de hoy en el formato del contrato (AAAA-MM). */
export const currentMonth = (hoy = new Date()) => `${hoy.getFullYear()}-${String(hoy.getMonth() + 1).padStart(2, "0")}`;

export const MONTH_FORMAT = /^\d{4}-(0[1-9]|1[0-2])$/;

/** Proyección lineal al cierre del mes en curso (CALCULADO); un mes ya cerrado proyecta su propio total. */
export function projection(resumen: CostSummary, hoy = new Date()): number | null {
  if (resumen.total_usd === null) return null;
  if (resumen.month !== currentMonth(hoy)) return resumen.total_usd;
  const diasDelMes = new Date(hoy.getFullYear(), hoy.getMonth() + 1, 0).getDate();
  return (resumen.total_usd / Math.max(1, hoy.getDate())) * diasDelMes;
}

/** Fracción consumida del presupuesto; nula si no hay total o el presupuesto es cero. */
export const budgetUse = (valor: number | null, presupuesto: number): number | null =>
  valor === null || presupuesto <= 0 ? null : valor / presupuesto;

type Tono = Extract<BadgeTone, "ok" | "warn" | "critical" | "nodata">;

export function budgetTone(uso: number | null): Tono {
  if (uso === null) return "nodata";
  if (uso >= 1) return "critical";
  return uso >= 0.8 ? "warn" : "ok";
}

export const BUDGET_VERDICT: Record<Tono, Key> = {
  ok: "costs.budget.ok",
  warn: "costs.budget.warn",
  critical: "costs.budget.critical",
  nodata: "costs.budget.nodata",
};

/** Servicios de mayor a menor gasto; los que no tienen cifra van al final. */
export const byAmount = (items: Servicio[]): Servicio[] =>
  [...items].sort((a, b) => (b.amount_usd ?? -1) - (a.amount_usd ?? -1));
