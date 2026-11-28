// Tarjeta de un resultado de herramienta (FE-74, FE-110): lo que respalda la respuesta, con la hora de consulta y la
// completitud. Se pliega para no tapar la conversación; la evidencia sigue a un clic («no inventa cifras»).
import { ChevronRight, Database } from "lucide-react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import type { ToolResult } from "./api";
import { clock, count, type Lookup, type ResultModel } from "./present";
import { describeResult, toolTitle } from "./results";

function Body({ model }: { model: ResultModel }) {
  return (
    <div className="grid min-w-0 gap-2">
      {model.facts ? (
        <dl className="grid grid-cols-[minmax(0,1fr)_auto] gap-x-3 gap-y-1 text-sm">
          {model.facts.map((f, i) => (
            <div key={i} className="contents">
              <dt className="text-fg-2">{f.label}</dt>
              <dd className="num text-right text-fg">{f.value}</dd>
            </div>
          ))}
        </dl>
      ) : null}
      {model.table ? (
        <div
          role="region"
          aria-label={t("assistant.data.title")}
          tabIndex={0}
          className="max-h-64 overflow-auto rounded-inner border border-border"
        >
          <table className="w-full border-collapse text-left text-sm">
            <thead className="sticky top-0 bg-sunken text-fg-2">
              <tr>
                {model.table.columns.map((c) => (
                  <th key={c} scope="col" className="px-2 py-1 font-medium">
                    {c}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {model.table.rows.map((row, i) => (
                <tr key={i} className="border-t border-border">
                  {row.map((cell, j) => (
                    <td key={j} className="num px-2 py-1 align-top text-fg">
                      {cell}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : null}
      {model.notes?.map((note, i) => (
        <p key={i} className="text-sm text-fg-2">
          {note}
        </p>
      ))}
    </div>
  );
}

export function ResultCard({ result, lookup, open }: { result: ToolResult; lookup: Lookup; open?: boolean }) {
  const model = describeResult(result, lookup);
  const completeness = result.completeness;
  return (
    <details className="group min-w-0 rounded-card border border-border bg-surface" open={open}>
      <summary className="flex min-h-8 cursor-pointer items-center gap-2 rounded-card px-2.5 py-1 text-sm text-fg select-none hover:bg-hover">
        <ChevronRight
          size={14}
          aria-hidden="true"
          className={cn("motion-fade shrink-0 text-fg-3 transition-transform group-open:rotate-90")}
        />
        <Database size={14} aria-hidden="true" className="shrink-0 text-accent" />
        <span className="min-w-0 flex-1 font-medium">{t(toolTitle(result.tool))}</span>
        <span className="num shrink-0 text-xs text-fg-3">
          {t("assistant.data.at", { time: clock(result.generated_at) })}
        </span>
      </summary>
      <div className="grid gap-2 border-t border-border p-2.5">
        {model ? <Body model={model} /> : <p className="text-sm text-fg-2">{t("assistant.data.unreadable")}</p>}
        {completeness === null || completeness === undefined ? null : (
          <p className="num text-xs text-fg-3">
            {t("assistant.data.completeness", { pct: count(completeness * 100, 0) })}
          </p>
        )}
      </div>
    </details>
  );
}
