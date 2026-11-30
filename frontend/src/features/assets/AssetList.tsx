// Inventario de un espacio: tabla desde tableta y tarjetas en el teléfono, sin desplazamiento horizontal (FE-26).
// Base: `UsersTable` del prototipo (filas con nombre que abre la ficha y estado en palabras).
import { ChevronRight } from "lucide-react";
import { Table, TableBody, TableCaption, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { Tag } from "../bookings/parts";
import type { Asset } from "./api";
import { formatDay, KIND_KEY, STATUS } from "./model";

interface Props {
  assets: readonly Asset[];
  /** Activo cuya ficha se está mostrando. */
  selected?: string | null;
  onOpen: (assetId: string) => void;
}

const NAME =
  "cursor-pointer rounded-control text-left font-medium text-fg underline-offset-2 outline-none hover:underline focus-visible:ring-2 focus-visible:ring-(--ring)";

/** La fecha de instalación solo cabe cuando la tabla es ancha; la ficha la muestra siempre. */
const WIDE = "@max-2xl:hidden";

const StatusTag = ({ asset }: { asset: Asset }) => (
  <Tag tone={STATUS[asset.status].tone}>{t(STATUS[asset.status].key)}</Tag>
);

function Cards({ assets, selected, onOpen }: Props) {
  return (
    <ul className="grid gap-2 md:hidden" aria-label={t("assets.list")}>
      {assets.map((a) => (
        <li key={a.asset_id} className="datum-flash">
          <button
            type="button"
            data-asset={a.asset_id}
            aria-current={selected === a.asset_id || undefined}
            onClick={() => onOpen(a.asset_id as string)}
            className="flex w-full cursor-pointer items-center gap-2 rounded-card border border-border bg-surface p-(--pad-card) text-left outline-none transition-transform duration-(--dur-fast) ease-spazia hover:bg-hover focus-visible:ring-2 focus-visible:ring-(--ring) active:scale-[0.99] motion-reduce:transition-none"
          >
            <span className="grid min-w-0 flex-1 gap-1">
              <span className="text-base font-medium break-words text-fg">{a.name}</span>
              <span className="text-xs break-words text-fg-2">
                {t("assets.itemMeta", {
                  kind: t(KIND_KEY[a.kind]),
                  location: a.location_note || t("assets.noLocation"),
                })}
              </span>
              <span>
                <StatusTag asset={a} />
              </span>
            </span>
            <ChevronRight size={16} aria-hidden="true" className="shrink-0 text-fg-3" />
          </button>
        </li>
      ))}
    </ul>
  );
}

export function AssetList({ assets, selected, onOpen }: Props) {
  return (
    <>
      <Cards assets={assets} selected={selected} onOpen={onOpen} />
      <div className="@container hidden rounded-card border border-border bg-surface md:block">
        <Table>
          <TableCaption className="sr-only">{t("assets.list")}</TableCaption>
          <TableHeader>
            <TableRow>
              <TableHead scope="col">{t("assets.col.name")}</TableHead>
              <TableHead scope="col">{t("assets.col.kind")}</TableHead>
              <TableHead scope="col">{t("assets.col.status")}</TableHead>
              <TableHead scope="col">{t("assets.col.location")}</TableHead>
              <TableHead scope="col" className={WIDE}>
                {t("assets.col.installed")}
              </TableHead>
            </TableRow>
          </TableHeader>
          <TableBody>
            {assets.map((a) => (
              <TableRow
                key={a.asset_id}
                data-state={selected === a.asset_id ? "selected" : undefined}
                className="datum-flash"
              >
                <TableCell className="max-w-80 whitespace-normal">
                  <button
                    type="button"
                    data-asset={a.asset_id}
                    aria-current={selected === a.asset_id || undefined}
                    onClick={() => onOpen(a.asset_id as string)}
                    className={NAME}
                  >
                    {a.name}
                  </button>
                </TableCell>
                <TableCell>{t(KIND_KEY[a.kind])}</TableCell>
                <TableCell>
                  <StatusTag asset={a} />
                </TableCell>
                <TableCell className="min-w-36 whitespace-normal text-fg-2">
                  {a.location_note || t("assets.noLocation")}
                </TableCell>
                <TableCell className={`text-fg-2 ${WIDE}`}>
                  {a.installed_on ? formatDay(a.installed_on) : t("assets.noDate")}
                </TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </>
  );
}
