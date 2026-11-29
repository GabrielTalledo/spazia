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

const MES = new Intl.DateTimeFormat("es-PE", { month: "long", year: "numeric", timeZone: "UTC" });

/** «Noviembre de 2026» a partir de «2026-11», con el formato del Perú y no el del navegador. */
export function monthLabel(month: string): string {
  if (!MONTH_FORMAT.test(month)) return month;
  const [y, m] = month.split("-").map(Number) as [number, number];
  const texto = MES.format(new Date(Date.UTC(y, m - 1, 1)));
  return texto.charAt(0).toUpperCase() + texto.slice(1);
}

/** Mes desplazado `delta` meses («2026-01», -1 → «2025-12»). */
export function shiftMonth(month: string, delta: number): string {
  const [y, m] = month.split("-").map(Number) as [number, number];
  const d = new Date(Date.UTC(y, m - 1 + delta, 1));
  return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, "0")}`;
}

/** Los `count` meses que terminan en `last`, del más reciente al más antiguo. */
export const monthsBack = (last: string, count: number) =>
  Array.from({ length: count }, (_, i) => shiftMonth(last, -i));

/** Lee «2026-09» o el nombre de un mes sugerido («septiembre de 2026»); `null` si no es un mes. */
export function parseMonth(text: string, options: readonly string[]): string | null {
  const limpio = text.trim();
  if (MONTH_FORMAT.test(limpio)) return limpio;
  // En el Perú se escribe «setiembre»; también se acepta «septiembre».
  const buscado = limpio.toLocaleLowerCase("es-PE").replace("septiembre", "setiembre");
  return options.find((m) => monthLabel(m).toLocaleLowerCase("es-PE") === buscado) ?? null;
}

/** Proyección lineal al cierre del mes en curso (CALCULADO); un mes ya cerrado proyecta su propio total. */
export function projection(resumen: CostSummary, hoy = new Date()): number | null {
  if (resumen.total_usd === null) return null;
  if (resumen.month !== currentMonth(hoy)) return resumen.total_usd;
  const diasDelMes = new Date(hoy.getFullYear(), hoy.getMonth() + 1, 0).getDate();
  return (resumen.total_usd / Math.max(1, hoy.getDate())) * diasDelMes;
}

/** Cierre del mes que informa el servidor (lineal, CALCULADO); si aún no lo envía, se calcula aquí con el mismo método. */
export const closing = (resumen: CostSummary, hoy = new Date()): number | null =>
  resumen.projected_total_usd ?? projection(resumen, hoy);

/** Fecha de actualización del dato (Lima): la facturación llega con hasta un día de retraso. */
export const asOf = (iso: string | null | undefined): string | null =>
  iso
    ? new Intl.DateTimeFormat("es-PE", { dateStyle: "medium", timeZone: "America/Lima" }).format(new Date(iso))
    : null;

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

const sum = (a: number | null | undefined, b: number | null | undefined): number | null =>
  (a ?? null) === null && (b ?? null) === null ? null : (a ?? 0) + (b ?? 0);

/** Una fila por nombre visible: varios servicios de la nube comparten rótulo (p. ej. «Otros servicios»). */
export function byService(items: Servicio[]): (Servicio & { label: Key })[] {
  const rows = new Map<Key, Servicio & { label: Key }>();
  for (const item of items) {
    const label = serviceKey(item.service);
    const row = rows.get(label);
    rows.set(
      label,
      row
        ? {
            ...row,
            amount_usd: sum(row.amount_usd, item.amount_usd),
            projected_usd: sum(row.projected_usd, item.projected_usd),
            basis: row.basis === "estimated" ? "estimated" : item.basis,
          }
        : { ...item, label },
    );
  }
  return byAmount([...rows.values()]) as (Servicio & { label: Key })[];
}
