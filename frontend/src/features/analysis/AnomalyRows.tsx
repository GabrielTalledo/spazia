// Filas de episodios: tabla densa en escritorio y apiladas en móvil, siempre con el nombre de la variable (FE-77).
// Importado de `analisis/components/Anomalias` del MVP (DLT-029).
import { Badge } from "../../components/ui/Badge";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import type { Anomaly } from "./api";
import { moment, nameOf, value } from "./model";

const COLUMNS = ["variable", "when", "observed", "reference", "duration", "rule"] as const;
const reference = (a: Anomaly) => value(a.reference, a.reference === null ? null : a.unit);

function Wide({ items }: { items: Anomaly[] }) {
  return (
    <Table
      containerProps={{
        className: "relative hidden max-h-96 w-full overflow-auto md:block",
        role: "region",
        "aria-label": t("analysis.anomalies.table"),
        tabIndex: 0,
      }}
    >
      <TableHeader className="sticky top-0 bg-surface">
        <TableRow>
          {COLUMNS.map((c) => (
            <TableHead key={c} scope="col">
              {t(`analysis.anomalies.${c}`)}
            </TableHead>
          ))}
        </TableRow>
      </TableHeader>
      <TableBody>
        {items.map((a) => (
          <TableRow key={a.anomaly_id}>
            <TableCell className="font-medium">{nameOf(a.variable)}</TableCell>
            <TableCell>{moment(a.started_at)}</TableCell>
            <TableCell className="font-semibold">{value(a.observed, a.unit)}</TableCell>
            <TableCell>{reference(a)}</TableCell>
            <TableCell>{t("analysis.anomalies.minutes", { n: a.minutes })}</TableCell>
            <TableCell className="w-full py-1 whitespace-normal">
              <Badge tone="warn">{a.rule_label}</Badge>
              <span className="mt-0.5 block text-xs text-fg-2">{a.explanation}</span>
            </TableCell>
          </TableRow>
        ))}
      </TableBody>
    </Table>
  );
}

function Stacked({ items }: { items: Anomaly[] }) {
  return (
    <ul className="grid gap-1 md:hidden">
      {items.map((a) => (
        <li key={a.anomaly_id} className="grid gap-1 rounded-inner border border-border p-2">
          <span className="flex flex-wrap items-center justify-between gap-1">
            <span className="text-sm font-medium text-fg">{nameOf(a.variable)}</span>
            <Badge tone="warn">{a.rule_label}</Badge>
          </span>
          <span className="num text-xs text-fg-2">
            {`${moment(a.started_at)} · ${t("analysis.anomalies.minutes", { n: a.minutes })}`}
          </span>
          <span className="num text-sm text-fg">
            {`${t("analysis.anomalies.observed")} ${value(a.observed, a.unit)} · ${t("analysis.anomalies.reference")} ${reference(a)}`}
          </span>
          <span className="text-xs text-fg-2">{a.explanation}</span>
        </li>
      ))}
    </ul>
  );
}

export function AnomalyRows({ items }: { items: Anomaly[] }) {
  return (
    <>
      <Wide items={items} />
      <Stacked items={items} />
    </>
  );
}
