// Conjuntos de datos: contenido, periodo y estado; filas apiladas en móvil (FE-90).
import { Badge } from "../../components/ui/Badge";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { DATASET_TONE, showDay, type Dataset } from "./model";

const COLUMNS = ["od.col.title", "od.col.kind", "od.col.period", "od.col.state"] as const;
const CELL = "whitespace-normal! max-md:h-auto max-md:p-0";

export function DatasetList({
  items,
  selected,
  onOpen,
}: {
  items: Dataset[];
  selected?: string;
  onOpen: (datasetId: string) => void;
}) {
  return (
    <Table className="max-md:block">
      <TableHeader className="max-md:sr-only">
        <TableRow>
          {COLUMNS.map((c) => (
            <TableHead key={c} scope="col">
              {t(c)}
            </TableHead>
          ))}
        </TableRow>
      </TableHeader>
      <TableBody className="max-md:block">
        {items.map((d) => (
          <TableRow
            key={d.dataset_id}
            data-state={selected === d.dataset_id ? "selected" : undefined}
            className="max-md:flex max-md:flex-wrap max-md:items-center max-md:gap-x-3 max-md:py-1.5"
          >
            <TableCell className="min-w-48 whitespace-normal! max-md:h-auto max-md:w-full max-md:max-w-full max-md:p-0">
              <button
                type="button"
                aria-current={selected === d.dataset_id || undefined}
                onClick={() => onOpen(d.dataset_id ?? "")}
                className="line-clamp-2 min-h-6 max-w-full rounded-control text-left font-medium break-words underline-offset-2 hover:underline"
              >
                {d.title}
              </button>
              <span className="block truncate text-xs text-fg-2">
                {t(d.space_ids.length === 1 ? "od.spacesCountOne" : "od.spacesCount", { count: d.space_ids.length })}
              </span>
            </TableCell>
            <TableCell className={`text-fg-2 ${CELL}`}>
              {`${t(`od.kind.${d.kind}`)} · ${t(`od.granularity.${d.granularity}`)}`}
            </TableCell>
            <TableCell className={`num text-fg-2 ${CELL}`}>
              {d.to
                ? t("od.period.closed", { from: showDay(d.from), to: showDay(d.to) })
                : t("od.period.open", { from: showDay(d.from) })}
            </TableCell>
            <TableCell className={CELL}>
              <Badge tone={DATASET_TONE[d.status ?? "draft"]}>{t(`od.state.${d.status ?? "draft"}`)}</Badge>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
