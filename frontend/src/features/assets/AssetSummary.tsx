// Resúmenes del inventario: tipo por estado, tareas abiertas, cambios recientes y datos por completar, con lo ya
// cargado y el tablero del espacio (FE-26, FE-96). Base: las tablas de resumen del historial del prototipo (DLT-029).
import { useState } from "react";
import { Link } from "react-router";
import { BarList } from "../../charts/BarList";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "../../components/ui/Table";
import { t } from "../../i18n";
import { useBoard } from "../board/hooks";
import { isOverdue, PRIORITY, sortItems, STATUS_KEY, type BoardItem } from "../board/model";
import { Tag } from "../bookings/parts";
import { Box } from "../comms/parts";
import type { Asset } from "./api";
import {
  byLocation,
  formatDay,
  formatMoment,
  KIND_KEY,
  KINDS,
  missingData,
  recentlyChanged,
  STATUS,
  STATUSES,
} from "./model";

const LINK =
  "min-h-6 min-w-0 rounded-control text-left font-medium break-words text-fg underline-offset-2 outline-none hover:underline focus-visible:ring-2 focus-visible:ring-(--ring)";

export function AssetMatrix({ assets }: { assets: readonly Asset[] }) {
  const kinds = KINDS.filter((kind) => assets.some((a) => a.kind === kind));
  return (
    <Box title={t("assets.matrix.title")}>
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead scope="col">{t("assets.col.kind")}</TableHead>
            {STATUSES.map((s) => (
              <TableHead key={s} scope="col" className="text-right whitespace-normal!">
                {t(STATUS[s].key)}
              </TableHead>
            ))}
          </TableRow>
        </TableHeader>
        <TableBody>
          {kinds.map((kind) => (
            <TableRow key={kind}>
              <TableHead scope="row" className="text-sm whitespace-normal! text-fg">
                {t(KIND_KEY[kind])}
              </TableHead>
              {STATUSES.map((s) => {
                const count = assets.filter((a) => a.kind === kind && a.status === s).length;
                return (
                  <TableCell key={s} className={count ? "text-right" : "text-right text-fg-2!"}>
                    {count}
                  </TableCell>
                );
              })}
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </Box>
  );
}

function dueText(item: BoardItem, now: number) {
  if (!item.due_on) return t("assets.open.noDue");
  return t(isOverdue(item, now) ? "assets.open.overdue" : "assets.open.due", { date: formatDay(item.due_on) });
}

interface TasksProps {
  spaceId: string;
  spaceSlug: string;
  assets: readonly Asset[];
  onOpen: (assetId: string) => void;
}

function TaskRow({
  item,
  name,
  spaceSlug,
  onOpen,
}: { item: BoardItem; name: string } & Omit<TasksProps, "assets" | "spaceId">) {
  const [now] = useState(() => Date.now());
  const board = `/ops/board?space=${encodeURIComponent(spaceSlug)}&task=${encodeURIComponent(item.work_item_id)}`;
  return (
    <li className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1 py-1.5">
      <div className="grid min-w-0 flex-1 basis-56 justify-items-start gap-0.5">
        <Link to={board} className="min-h-6 text-sm break-words text-fg underline underline-offset-2">
          {item.title}
        </Link>
        <button type="button" onClick={() => onOpen(item.asset_id as string)} className={`${LINK} text-xs`}>
          {name}
        </button>
      </div>
      <span className={isOverdue(item, now) ? "num text-xs text-critical-fg" : "num text-xs text-fg-2"}>
        {dueText(item, now)}
      </span>
      <Tag tone={PRIORITY[item.priority].tone}>{t(PRIORITY[item.priority].key)}</Tag>
      <span className="text-xs text-fg-2">{t(STATUS_KEY[item.status])}</span>
    </li>
  );
}

export function OpenAssetTasks({ spaceId, spaceSlug, assets, onOpen }: TasksProps) {
  const board = useBoard([spaceId], {});
  const names = new Map(assets.map((a) => [a.asset_id, a.name]));
  const open = sortItems(board.items.filter((i) => i.status !== "done" && names.has(i.asset_id ?? "")));
  const count = t(open.length === 1 ? "assets.open.countOne" : "assets.open.count", { count: open.length });
  return (
    <Box
      title={t("assets.open.title")}
      aside={board.pending || board.error ? null : <span className="num text-xs text-fg-2">{count}</span>}
    >
      {board.pending ? (
        <Skeleton className="h-16" />
      ) : board.error ? (
        <div className="flex flex-wrap items-center gap-2">
          <p className="text-sm text-fg-2">{t("assets.open.error")}</p>
          <Button variant="outline" onClick={board.refetch}>
            {t("state.retry")}
          </Button>
        </div>
      ) : open.length === 0 ? (
        <p className="text-sm text-fg-2">{t("assets.open.none")}</p>
      ) : (
        <ul className="grid divide-y divide-border">
          {open.map((item) => (
            <TaskRow
              key={item.work_item_id}
              item={item}
              name={names.get(item.asset_id ?? "") ?? ""}
              spaceSlug={spaceSlug}
              onOpen={onOpen}
            />
          ))}
        </ul>
      )}
    </Box>
  );
}

export function RecentChanges({ assets, onOpen }: { assets: readonly Asset[]; onOpen: (assetId: string) => void }) {
  const recent = recentlyChanged(assets, 5);
  if (!recent.length) return null;
  return (
    <Box title={t("assets.recent.title")}>
      <ul className="grid divide-y divide-border">
        {recent.map((a) => (
          <li key={a.asset_id} className="flex flex-wrap items-center justify-between gap-x-3 gap-y-1 py-1">
            <button
              type="button"
              onClick={() => onOpen(a.asset_id as string)}
              className={`${LINK} flex-1 basis-40 text-sm`}
            >
              {a.name}
            </button>
            <time dateTime={a.updated_at ?? undefined} className="num text-xs text-fg-2">
              {formatMoment(a.updated_at as string)}
            </time>
            <Tag tone={STATUS[a.status].tone}>{t(STATUS[a.status].key)}</Tag>
          </li>
        ))}
      </ul>
    </Box>
  );
}

export function Locations({ assets }: { assets: readonly Asset[] }) {
  const places = byLocation(assets, 5);
  if (!places.length) return null;
  return (
    <Box title={t("assets.places.title")}>
      <BarList
        ariaLabel={t("assets.places.title")}
        items={places.map(({ place, count }) => ({
          key: place,
          label: place,
          value: count,
          display: t(count === 1 ? "assets.places.countOne" : "assets.places.count", { count }),
        }))}
      />
    </Box>
  );
}

const MISSING = ["location", "installed", "serial"] as const;

export function MissingData({ assets }: { assets: readonly Asset[] }) {
  const missing = missingData(assets);
  if (!MISSING.some((field) => missing[field] > 0)) return null;
  return (
    <Box title={t("assets.missing.title")}>
      <BarList
        ariaLabel={t("assets.missing.title")}
        items={MISSING.map((field) => ({
          key: field,
          label: t(`assets.missing.${field}`),
          value: missing[field],
          display: t("assets.missing.value", { count: missing[field], total: missing.total }),
        }))}
      />
    </Box>
  );
}
