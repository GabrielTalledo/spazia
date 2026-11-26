// Alternativa tabular de un gráfico (R11, SPEC-004 §2.9): «Ver datos» despliega una tabla con las mismas filas del gráfico.
// Importado del prototipo y adaptado a tokens y al catálogo; los huecos salen como «Sin dato», nunca como 0 (INV-03).
import { ChevronRight } from "lucide-react";
import { t } from "../i18n";

export interface ChartDataColumn<TRow> {
  key: keyof TRow & string;
  label: string;
  format?: (value: TRow[keyof TRow], row: TRow) => string;
}

interface Props<TRow extends object> {
  caption: string;
  columns: ChartDataColumn<TRow>[];
  rows: TRow[];
  limit?: number;
}

export function ChartDataTable<TRow extends object>({ caption, columns, rows, limit = 500 }: Props<TRow>) {
  const shown = rows.slice(0, limit);
  return (
    <details className="group text-sm">
      <summary className="inline-flex min-h-6 cursor-pointer items-center gap-1 rounded-chip text-xs font-medium text-accent underline underline-offset-2 select-none">
        <ChevronRight size={14} aria-hidden="true" className="motion-fade transition-transform group-open:rotate-90" />
        {t("chart.viewData")}
      </summary>
      <div
        role="region"
        aria-label={t("chart.table", { name: caption })}
        tabIndex={0}
        className="mt-1 max-h-60 overflow-auto rounded-card border border-border"
      >
        <table className="w-full border-collapse text-left">
          <caption className="sr-only">{caption}</caption>
          <thead className="sticky top-0 bg-sunken text-fg-2">
            <tr>
              {columns.map((c) => (
                <th key={c.key} scope="col" className="px-2 py-1 font-medium">
                  {c.label}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {shown.map((fila, i) => (
              <tr key={i} className="border-t border-border">
                {columns.map((c) => (
                  <td key={c.key} className="num px-2 py-1">
                    {c.format ? c.format(fila[c.key], fila) : String(fila[c.key] ?? t("panel.noData"))}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {rows.length > shown.length ? (
        <p className="num mt-1 text-xs text-fg-3">{t("chart.rows", { shown: shown.length, total: rows.length })}</p>
      ) : null}
    </details>
  );
}
