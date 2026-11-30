// Lista compacta de nodos, una línea por nodo (SPEC-009 R1, R13, R14): estado, nombre, espacio, versión, última conexión, cola y configuración.
import { ArrowDown, ArrowUp, ArrowUpDown, CircleCheck, Clock, FlaskConical, Search, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router";
import type { SpaceSummary } from "../../api/endpoints";
import { cn } from "../../lib/cn";
import { t, type Key } from "../../i18n";
import type { DeviceNode } from "./api";
import { useNow } from "./hooks";
import { QUEUE_HIGH, formatAge, linkState, sortBy, type SortDir, type SortKey } from "./model";
import { StatusDot } from "./StatusDot";

interface Props {
  nodes: DeviceNode[];
  names: Map<string, string>;
  spaces: SpaceSummary[];
  selectedId?: string;
  admin: boolean;
  /** Con la ficha abierta la lista conserva solo las columnas esenciales. */
  compact: boolean;
}

export function ConfigBadge({ node }: { node: DeviceNode }) {
  if (!node.config_sync) return <span className="text-sm text-fg-2">{t("devices.config.unknown")}</span>;
  const alDia = node.config_sync === "in_sync";
  const Icono = alDia ? CircleCheck : Clock;
  return (
    <span className={cn("inline-flex items-center gap-1 text-sm", alDia ? "text-ok-fg" : "text-fg-2")}>
      <Icono size={14} aria-hidden="true" />
      {t(alDia ? "devices.config.synced" : "devices.config.pending")}
    </span>
  );
}

export function EmulatedBadge({ compact = false }: { compact?: boolean } = {}) {
  if (compact)
    return (
      <span className="inline-flex shrink-0 text-fg-2" title={t("devices.emulated")}>
        <FlaskConical size={14} aria-hidden="true" />
        <span className="sr-only">{t("devices.emulated")}</span>
      </span>
    );
  return (
    <span className="inline-flex shrink-0 items-center rounded-chip border border-border-strong bg-sunken px-1.5 text-xs font-medium text-fg-2">
      {t("devices.emulated")}
    </span>
  );
}

type Filtro = "all" | "attention" | "online";

function SortTh({
  id,
  col,
  sort,
  onSort,
  className,
}: {
  id: SortKey;
  col: Key;
  sort: { key: SortKey; dir: SortDir };
  onSort: (k: SortKey) => void;
  className?: string;
}) {
  const activo = sort.key === id;
  const Icono = !activo ? ArrowUpDown : sort.dir === "asc" ? ArrowUp : ArrowDown;
  return (
    <th
      scope="col"
      aria-sort={activo ? (sort.dir === "asc" ? "ascending" : "descending") : undefined}
      className={cn("px-1 font-medium", className)}
    >
      <button
        type="button"
        onClick={() => onSort(id)}
        aria-label={t("devices.sort.by", { col: t(col) })}
        className={cn(
          "inline-flex min-h-6 items-center gap-1 rounded-control px-1 whitespace-nowrap transition-colors duration-(--dur-fast) hover:bg-hover hover:text-fg",
          activo && "font-semibold text-fg",
        )}
      >
        {t(col)}
        <Icono size={12} aria-hidden="true" className={activo ? "text-accent" : "text-fg-3"} />
      </button>
    </th>
  );
}

export function DevicesList({ nodes, names, spaces, selectedId, admin, compact }: Props) {
  const ahora = useNow();
  const [texto, setTexto] = useState("");
  const [filtro, setFiltro] = useState<Filtro>("all");
  const [orden, setOrden] = useState<{ key: SortKey; dir: SortDir }>({ key: "status", dir: "asc" });
  const nombresEspacio = new Map(spaces.map((s) => [s.space_id, s.name]));
  const alOrdenar = (key: SortKey) =>
    setOrden((o) => ({ key, dir: o.key === key && o.dir === "asc" ? "desc" : "asc" }));
  const visibles = sortBy(nodes, names, nombresEspacio, orden.key, orden.dir).filter((n) => {
    const estado = linkState(n);
    if (filtro === "attention" && !estado.attention) return false;
    if (filtro === "online" && estado.attention) return false;
    return (names.get(n.node_id) ?? "").toLowerCase().includes(texto.trim().toLowerCase());
  });
  const sinSenal = nodes.filter((n) => linkState(n).attention).length;
  // Columnas según el ancho de la tarjeta (consultas de contenedor), no de la ventana: en la flota la lista comparte fila
  // con otros módulos y a 1366 px no caben las siete columnas (crítica F4, bloqueante 1).
  // Si ningún nodo informa su configuración, la columna solo diría «Sin datos»: se oculta (H6 de la crítica de F6).
  const sinConfig = nodes.every((n) => !n.config_sync);
  const cfg = compact || sinConfig ? "hidden" : "hidden @lg:table-cell";
  const extra = (min: "lg" | "xl" | "2xl") =>
    compact ? "hidden" : min === "lg" ? "hidden @2xl:table-cell" : "hidden @3xl:table-cell";
  // En la lista compacta junto a la ficha, «Última conexión» cede su ancho al nombre si la columna es angosta (1366 px).
  const ultima = compact ? "hidden @sm:table-cell" : "hidden @lg:table-cell";

  return (
    <div className="@container flex min-w-0 flex-col gap-(--gap)">
      <div className="flex flex-wrap items-center gap-2">
        <label className={cn("relative min-w-40 flex-1", !compact && "sm:max-w-64")}>
          <span className="sr-only">{t("devices.search")}</span>
          <Search aria-hidden="true" size={14} className="pointer-events-none absolute top-2 left-2 text-fg-3" />
          <input
            type="search"
            value={texto}
            onChange={(e) => setTexto(e.target.value)}
            placeholder={t("devices.search")}
            className="h-(--control-h) w-full rounded-control border border-border-strong bg-surface pr-2 pl-7 text-base text-fg placeholder:text-placeholder"
          />
        </label>
        <label className="flex items-center gap-1.5 text-sm text-fg-2">
          <span>{t("devices.filter.status")}</span>
          <select
            value={filtro}
            onChange={(e) => setFiltro(e.target.value as Filtro)}
            className="h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
          >
            <option value="all">{t("devices.filter.all")}</option>
            <option value="attention">{t("devices.filter.attention")}</option>
            <option value="online">{t("devices.state.online")}</option>
          </select>
        </label>
        <p className="num ml-auto text-sm text-fg-2" aria-live="polite">
          {nodes.length === 1 ? t("devices.count.one") : t("devices.count.other", { n: nodes.length })}
          {sinSenal > 0 ? `, ${t("devices.count.offline", { n: sinSenal })}` : ""}
        </p>
      </div>

      {visibles.length === 0 ? (
        <div className="rounded-card border border-border bg-surface p-(--pad-card)">
          <h2 className="text-base font-semibold text-fg">{t("devices.noMatch.title")}</h2>
          <p className="text-sm text-fg-2">{t("devices.noMatch.hint")}</p>
        </div>
      ) : (
        <div className="overflow-x-auto rounded-card border border-border bg-surface">
          <table className="w-full border-collapse text-sm">
            <caption className="sr-only">{t("devices.list.caption")}</caption>
            <thead className="bg-sunken text-left text-xs text-fg-2">
              <tr className="h-(--row-h)">
                <SortTh id="status" col="devices.col.status" sort={orden} onSort={alOrdenar} />
                <SortTh id="name" col="devices.col.name" sort={orden} onSort={alOrdenar} />
                <SortTh id="space" col="devices.col.space" sort={orden} onSort={alOrdenar} className={extra("xl")} />
                <SortTh
                  id="version"
                  col="devices.col.version"
                  sort={orden}
                  onSort={alOrdenar}
                  className={extra("xl")}
                />
                <SortTh
                  id="lastSeen"
                  col="devices.col.lastSeen"
                  sort={orden}
                  onSort={alOrdenar}
                  className={cn(ultima, !compact && "min-w-28")}
                />
                <SortTh id="queue" col="devices.col.queue" sort={orden} onSort={alOrdenar} className={extra("lg")} />
                <SortTh id="config" col="devices.col.config" sort={orden} onSort={alOrdenar} className={cfg} />
              </tr>
            </thead>
            <tbody>
              {visibles.map((n) => {
                const nombre = names.get(n.node_id) ?? "";
                const espacio = n.space_id
                  ? (spaces.find((s) => s.space_id === n.space_id)?.name ?? "")
                  : t("devices.noSpace");
                const activo = n.node_id === selectedId;
                return (
                  <tr
                    key={n.node_id}
                    data-testid="node-row"
                    data-selected={activo || undefined}
                    className={cn(
                      "border-t border-border transition-colors duration-(--dur-fast) hover:bg-hover data-[selected]:bg-accent-soft",
                      compact ? "h-8" : "h-11 md:h-(--row-h)",
                    )}
                  >
                    <td className={cn("px-2 align-middle", compact && "w-px")}>
                      <StatusDot node={n} compact={compact} />
                      {!compact && linkState(n).key === "devices.state.offline" && n.last_seen_at ? (
                        <span className="num block text-xs text-fg-2">
                          {t("devices.state.since", { age: formatAge(n.last_seen_at, ahora) })}
                        </span>
                      ) : null}
                    </td>
                    <td className={cn("px-2 align-middle", compact ? "w-full max-w-0 truncate" : "min-w-44 py-1")}>
                      <Link
                        title={nombre}
                        to={`/ops/devices/${encodeURIComponent(n.node_id)}${window.location.search}`}
                        aria-current={activo ? "true" : undefined}
                        className={cn(
                          "inline-flex min-h-6 max-w-full items-center gap-2 font-medium text-fg underline-offset-2 hover:underline",
                          compact ? "truncate" : "whitespace-nowrap",
                        )}
                      >
                        <span className={compact ? "truncate" : undefined}>{nombre}</span>
                        {compact && admin && n.is_emulated ? <EmulatedBadge compact /> : null}
                      </Link>
                      {!compact && (espacio || (admin && n.is_emulated)) ? (
                        <span className="mt-0.5 flex flex-wrap items-center gap-x-2 gap-y-0.5 text-xs text-fg-2">
                          {admin && n.is_emulated ? <EmulatedBadge /> : null}
                          {espacio ? <span className="whitespace-nowrap @3xl:hidden">{espacio}</span> : null}
                        </span>
                      ) : null}
                      <span className={cn("num block text-xs text-fg-2 @lg:hidden", compact && "hidden")}>
                        {formatAge(n.last_seen_at, ahora)}
                      </span>
                    </td>
                    <td className={cn("px-2 align-middle whitespace-nowrap text-fg-2", extra("xl"))}>{espacio}</td>
                    <td className={cn("num px-2 align-middle text-fg-2", extra("xl"))}>{n.agent_version ?? "—"}</td>
                    <td
                      className={cn(
                        "num px-2 align-middle whitespace-nowrap text-fg-2",
                        ultima,
                        compact ? "w-px" : "min-w-28",
                      )}
                    >
                      {formatAge(n.last_seen_at, ahora)}
                    </td>
                    <td className={cn("num px-2 align-middle whitespace-nowrap text-fg-2", extra("lg"))}>
                      {typeof n.queue_depth !== "number" ? (
                        "—"
                      ) : n.queue_depth >= QUEUE_HIGH ? (
                        <span className="inline-flex items-center gap-1 font-medium text-warn-fg">
                          <TriangleAlert size={14} aria-hidden="true" />
                          {t("devices.queue.highValue", { n: n.queue_depth })}
                        </span>
                      ) : (
                        n.queue_depth
                      )}
                    </td>
                    <td className={cn("px-2 align-middle whitespace-nowrap", cfg)}>
                      <ConfigBadge node={n} />
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
