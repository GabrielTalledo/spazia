// Resultados de la comparación por versión: exactitud con su intervalo dibujado, error medio y cobertura (FE-71,
// SPEC-028). Sin vista equivalente en el MVP; sigue la tabla densa de las versiones de esta misma sección.
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { formatNumber } from "../../routes/panel/lib/format";
import { Callout } from "../stats/parts";
import type { ModelComparison } from "../analysis/api";

type Row = ModelComparison["rows"][number];
const percent = (v: number) => `${formatNumber(v * 100, 1)} %`;

/** Barra de 0 a 100 %: banda del intervalo y marca de la exactitud; las cifras van escritas al lado. */
function Interval({ row }: { row: Row }) {
  return (
    <svg viewBox="0 0 100 8" preserveAspectRatio="none" aria-hidden="true" className="h-2 w-28">
      <rect x={0} y={3} width={100} height={2} fill="var(--grid)" />
      <rect
        x={row.ci_low * 100}
        y={1}
        width={Math.max(1, (row.ci_high - row.ci_low) * 100)}
        height={6}
        fill="var(--series-1)"
        fillOpacity={0.3}
      />
      <rect x={Math.min(99, row.accuracy * 100)} y={0} width={1} height={8} fill="var(--series-1)" />
    </svg>
  );
}

function Cells({ row }: { row: Row }) {
  const range = t("analysis.compare.range", { low: percent(row.ci_low), high: percent(row.ci_high) });
  const plain = [row.campaigns, row.sessions, row.n, row.hits];
  return (
    <TableRow>
      <TableHead scope="row" className="font-medium text-fg">
        {row.model_version.replace("@", " ")}
      </TableHead>
      <TableCell className="font-semibold">{percent(row.accuracy)}</TableCell>
      <TableCell>
        <span className="flex flex-col gap-0.5">
          <Interval row={row} />
          <span className="text-xs text-fg-2">{range}</span>
        </span>
      </TableCell>
      <TableCell>{row.mae === null ? t("analysis.noData") : formatNumber(row.mae, 2)}</TableCell>
      <TableCell>{percent(row.coverage)}</TableCell>
      {plain.map((v, i) => (
        <TableCell key={i}>{v}</TableCell>
      ))}
    </TableRow>
  );
}

const COLUMNS = [
  "version",
  "accuracy",
  "interval",
  "error",
  "coverage",
  "campaignCount",
  "sessionCount",
  "samples",
  "hits",
] as const;

export function ComparisonResult({ data }: { data: ModelComparison }) {
  return (
    <div className="datum-flash grid min-w-0 gap-2">
      {data.comparable ? null : <Callout kind="warn">{t("analysis.compare.notComparable")}</Callout>}
      <Table
        containerProps={{
          className: "w-full overflow-auto",
          role: "region",
          "aria-label": t("analysis.compare.table"),
          tabIndex: 0,
        }}
      >
        <TableHeader>
          <TableRow>
            {COLUMNS.map((c) => (
              <TableHead key={c} scope="col">
                {t(`analysis.compare.${c}`, { confidence: `${Math.round(data.confidence * 100)} %` })}
              </TableHead>
            ))}
          </TableRow>
        </TableHeader>
        <TableBody>
          {data.rows.map((row) => (
            <Cells key={row.model_version} row={row} />
          ))}
        </TableBody>
      </Table>
    </div>
  );
}
