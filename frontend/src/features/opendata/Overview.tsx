// Resúmenes de la publicación calculados con los conjuntos cargados: cobertura, periodos y variables (FE-90, FE-96).
// Base: las barras y la tabla de resumen del historial del prototipo; él no publicaba datos abiertos (DLT-029).
import { useState } from "react";
import { useSpaces } from "../../app/useSpaces";
import { BarList } from "../../charts/BarList";
import { Badge } from "../../components/ui/Badge";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { variableName } from "../../routes/panel/lib/format";
import { Box } from "../comms/parts";
import { usePublicSpaces } from "./api";
import { coverageOf, periodSpans, showDay, variableUse, type Dataset } from "./model";

const HEADS = ["od.coverage.space", "od.coverage.public", "od.coverage.published", "od.coverage.drafts"] as const;

export function Coverage({ datasets }: { datasets: Dataset[] }) {
  const { espacios } = useSpaces();
  const { spaces, loading } = usePublicSpaces(espacios);
  if (!spaces.length) return null;
  return (
    <Box title={t("od.coverage.title")}>
      <Table>
        <TableHeader>
          <TableRow>
            {HEADS.map((head, i) => (
              <TableHead key={head} scope="col" className={i > 1 ? "text-right" : "whitespace-normal!"}>
                {t(head)}
              </TableHead>
            ))}
          </TableRow>
        </TableHeader>
        <TableBody>
          {spaces.map((s) => {
            const mine = coverageOf(datasets, s.space_id);
            return (
              <TableRow key={s.space_id}>
                <TableCell className="whitespace-normal!">{s.name}</TableCell>
                <TableCell>
                  {loading ? null : (
                    <Badge tone={s.open ? "ok" : "nodata"}>{t(s.open ? "od.coverage.on" : "od.coverage.off")}</Badge>
                  )}
                </TableCell>
                <TableCell className="text-right">{mine.published}</TableCell>
                <TableCell className="text-right">{mine.drafts}</TableCell>
              </TableRow>
            );
          })}
        </TableBody>
      </Table>
    </Box>
  );
}

function periodText(d: Dataset) {
  if (d.to) return t("od.period.closed", { from: showDay(d.from), to: showDay(d.to) });
  const period = t("od.period.open", { from: showDay(d.from) });
  return d.status === "withdrawn" ? period : t("od.periods.ongoing", { period });
}

export function Periods({ datasets }: { datasets: Dataset[] }) {
  const [today] = useState(() => new Date());
  const spans = periodSpans(datasets, today);
  const axis = t("od.periods.axis", { from: showDay(spans.from), to: showDay(spans.to) });
  return (
    <Box title={t("od.periods.title")} aside={<span className="num text-xs text-fg-2">{axis}</span>}>
      <ul className="grid gap-2">
        {spans.rows.map(({ dataset, offset, width }) => (
          <li key={dataset.dataset_id} className="grid gap-1">
            <div className="flex flex-wrap items-baseline justify-between gap-x-3">
              <span className="min-w-0 truncate text-sm text-fg">{dataset.title}</span>
              <span className="num text-xs text-fg-2">{periodText(dataset)}</span>
            </div>
            <span aria-hidden="true" className="relative h-2 overflow-hidden rounded-chip bg-sunken">
              <span
                className="absolute inset-0 origin-left rounded-chip bg-(--series-1) transition-transform duration-(--dur-fast) ease-spazia motion-reduce:transition-none"
                style={{ transform: `translateX(${offset * 100}%) scaleX(${width})` }}
              />
            </span>
          </li>
        ))}
      </ul>
    </Box>
  );
}

export function Variables({ datasets }: { datasets: Dataset[] }) {
  const use = variableUse(datasets);
  return (
    <Box title={t("od.variables.title")}>
      {use.length ? (
        <BarList
          ariaLabel={t("od.variables.title")}
          items={use.map(({ code, count }) => ({
            key: code,
            label: variableName(code),
            value: count,
            display: t(count === 1 ? "od.variables.countOne" : "od.variables.count", { count }),
          }))}
        />
      ) : (
        <p className="text-sm text-fg-2">{t("od.variables.none")}</p>
      )}
    </Box>
  );
}

export function Publications({ datasets, onOpen }: { datasets: Dataset[]; onOpen: (datasetId: string) => void }) {
  const published = datasets
    .filter((d) => d.status === "published")
    .sort((a, b) => (b.published_at ?? "").localeCompare(a.published_at ?? ""))
    .slice(0, 5);
  if (!published.length) return null;
  return (
    <Box title={t("od.publications.title")}>
      <ul className="grid divide-y divide-border">
        {published.map((d) => (
          <li key={d.dataset_id} className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-0.5 py-1">
            <button
              type="button"
              onClick={() => onOpen(d.dataset_id ?? "")}
              className="min-h-6 min-w-0 flex-1 basis-48 rounded-control text-left text-sm font-medium break-words text-fg underline-offset-2 hover:underline"
            >
              {d.title}
            </button>
            <span className="num text-xs text-fg-2">
              {d.published_at
                ? t("od.publications.on", { date: showDay(d.published_at.slice(0, 10)) })
                : t("od.publications.noDate")}
            </span>
            <span className="num basis-full text-xs text-fg-2">{t("od.publications.minimum", { count: d.k_min })}</span>
          </li>
        ))}
      </ul>
    </Box>
  );
}
