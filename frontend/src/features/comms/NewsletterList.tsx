// Boletines del espacio: frecuencia, próximo envío y estado; filas apiladas en móvil (FE-31).
import { Badge } from "../../components/ui/Badge";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { formatInstant } from "./model";
import { scheduleText, type Newsletter } from "./newsletterModel";

const COLUMNS = ["news.col.title", "news.col.when", "news.col.next", "news.col.state"] as const;
const CELL = "whitespace-normal! max-md:h-auto max-md:p-0";

export function NewsletterList({
  items,
  selected,
  onOpen,
}: {
  items: Newsletter[];
  selected?: string;
  onOpen: (n: Newsletter) => void;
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
        {items.map((n) => (
          <TableRow
            key={n.newsletter_id}
            data-state={selected === n.newsletter_id ? "selected" : undefined}
            className="max-md:flex max-md:flex-wrap max-md:items-center max-md:gap-x-3 max-md:py-1.5"
          >
            <TableCell className="min-w-48 whitespace-normal! max-md:h-auto max-md:w-full max-md:max-w-full max-md:p-0">
              <button
                type="button"
                aria-current={selected === n.newsletter_id || undefined}
                onClick={() => onOpen(n)}
                className="line-clamp-2 min-h-6 max-w-full rounded-control text-left font-medium break-words underline-offset-2 hover:underline"
              >
                {n.title}
              </button>
            </TableCell>
            <TableCell className={`text-fg-2 first-letter:uppercase ${CELL}`}>{scheduleText(n.schedule)}</TableCell>
            <TableCell className={`num text-fg-2 ${CELL}`}>
              {n.status !== "cancelled" && n.next_run_at ? formatInstant(n.next_run_at) : t("news.next.none")}
            </TableCell>
            <TableCell className={CELL}>
              <Badge tone={n.status === "cancelled" ? "nodata" : "ok"}>{t(`news.state.${n.status ?? "active"}`)}</Badge>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}
