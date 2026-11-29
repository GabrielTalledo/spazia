// Resultados de la comparación por versión: exactitud con su intervalo dibujado, error medio y cobertura (FE-71,
// SPEC-028). Sin vista equivalente en el MVP; sigue la tabla densa de las versiones de esta misma sección. La versión
// se rotula como en esa tabla (nombre y número) con su fecha de registro, nunca con la clave que usa el servidor.
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { formatNumber } from "../../routes/panel/lib/format";
import { Callout } from "../stats/parts";
import type { ModelComparison } from "../analysis/api";
import type { ModelVersion } from "./api";
import { formatWhen } from "./format";
import { useVersions } from "./hooks";

type Row = ModelComparison["rows"][number];
const percent = (v: number) => `${formatNumber(v * 100, 1)} %`;

/** Nombre y número de la versión; la fecha sale del registro de versiones si la persona puede verlo. */
function VersionLabel({ id, known }: { id: string; known?: ModelVersion }) {
  const at = id.lastIndexOf("@");
  const name = known?.name ?? id.slice(0, at);
  const version = known?.version ?? id.slice(at + 1);
  return (
    <span className="flex flex-col gap-0.5">
      <span>{t("analysis.compare.versionName", { name, version })}</span>
      {known?.created_at ? (
        <span className="text-xs font-normal text-fg-2">
          {t("analysis.compare.versionDate", { date: formatWhen(known.created_at) })}
        </span>
      ) : null}
    </span>
  );
}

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

function Cells({ row, known }: { row: Row; known?: ModelVersion }) {
  const range = t("analysis.compare.range", { low: percent(row.ci_low), high: percent(row.ci_high) });
  const plain = [row.campaigns, row.sessions, row.n, row.hits];
  return (
    <TableRow>
      <TableHead scope="row" className="font-medium text-fg">
        <VersionLabel id={row.model_version} known={known} />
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
  const versions = useVersions().data ?? [];
  const byKey = new Map(versions.map((v) => [`${v.name}@${v.version}`, v]));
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
            <Cells key={row.model_version} row={row} known={byKey.get(row.model_version)} />
          ))}
        </TableBody>
      </Table>
    </div>
  );
}
