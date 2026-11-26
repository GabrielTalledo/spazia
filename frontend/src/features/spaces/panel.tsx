// Panel de varios espacios (FE-98, 06 §8): una tarjeta por espacio con su color, condición, conteo y nodo, más el mapa conjunto.
// Una sola lectura siembra el estado actual de cada espacio; el flujo lo mantiene al día dentro del alcance de la sesión.
// Base: las tarjetas de condición del panel (ConditionCell) y la vista de varias canchas del MVP (feat/panel-moderno).
import { useNow } from "../../routes/panel/hooks/useNow";
import { useQueries, useQueryClient } from "@tanstack/react-query";
import { ArrowRight, WifiOff } from "lucide-react";
import { useEffect } from "react";
import { Link } from "react-router";
import { getCurrent, getSpace } from "../../api/endpoints";
import { catalogClass, currentClass, keys } from "../../api/queries";
import { useSpaces } from "../../app/useSpaces";
import { registerMessages, t } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatAge } from "../../routes/panel/lib/format";
import { Module } from "../../routes/panel/Module";
import { useSpaceConditions } from "../map/hooks";
import { MapCanvas } from "../map/MapCanvas";
import { spaceColor, useAllSpacesShapes } from "../map/MapShapes";
import { levelFill } from "../map/layers";
import { mapMessages } from "../map/messages";
import { spacesMessages } from "./messages";

registerMessages(spacesMessages);
registerMessages(mapMessages);

const LEVEL_KEY = {
  low: "spaces.level.low",
  moderate: "spaces.level.moderate",
  high: "spaces.level.high",
  very_high: "spaces.level.veryHigh",
  extreme: "spaces.level.extreme",
} as const;

export function SpacesPanel() {
  const { espacios } = useSpaces();
  const qc = useQueryClient();
  const ids = espacios.map((e) => e.space_id);
  const conjunto = useSpaceConditions(ids);
  useEffect(() => {
    for (const c of conjunto.data?.items ?? []) qc.setQueryData(keys.current(c.space_id), c);
  }, [conjunto.data, qc]);
  const actuales = useQueries({
    queries: ids.map((id) => ({
      queryKey: keys.current(id),
      queryFn: ({ signal }: { signal: AbortSignal }) => getCurrent(id, { signal }),
      enabled: false,
      ...currentClass,
    })),
  });
  const detalles = useQueries({
    queries: ids.map((id) => ({
      queryKey: ["catalog", "space", id],
      queryFn: ({ signal }: { signal: AbortSignal }) => getSpace(id, { signal }),
      ...catalogClass,
    })),
  });
  const { shapes, puntos, leyenda } = useAllSpacesShapes("occupancy");
  const ahora = useNow();

  return (
    <div className="flex flex-col gap-(--gap) lg:grid lg:h-full lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)] lg:grid-rows-[auto_minmax(0,1fr)]">
      <div className="flex min-h-8 flex-wrap items-baseline gap-x-3 lg:col-span-2">
        <h1 className="text-title text-fg">{t("spaces.multi.title")}</h1>
        <span className="num text-sm text-fg-2">{t("spaces.multi.count", { n: espacios.length })}</span>
      </div>
      <ul
        aria-label={t("spaces.multi.list")}
        className="grid content-start gap-(--gap) sm:grid-cols-2 lg:min-h-0 lg:overflow-y-auto"
      >
        {espacios.map((e, i) => {
          const c = actuales[i]?.data;
          const nivel = c?.condition_index?.level ?? null;
          const capacidad = detalles[i]?.data?.capacity;
          const n = c?.occupancy.count ?? null;
          const edad = c?.occupancy.ts ? (ahora - Date.parse(c.occupancy.ts)) / 1000 : null;
          return (
            <li key={e.space_id}>
              <Link
                to={`/panel?space=${encodeURIComponent(e.slug)}`}
                aria-label={t("spaces.multi.open", { name: e.name })}
                className="group flex h-full flex-col gap-2 rounded-card border border-border bg-surface p-(--pad-card) transition-[transform,opacity] duration-(--dur-fast) ease-spazia hover:-translate-y-0.5 focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none motion-reduce:transition-none motion-reduce:hover:translate-y-0"
              >
                <span className="flex items-center gap-2">
                  <span
                    aria-hidden="true"
                    className="size-3 shrink-0 rounded-full"
                    style={{ background: spaceColor(e, i) }}
                  />
                  <span className="min-w-0 flex-1 truncate font-semibold text-fg">{e.name}</span>
                  <ArrowRight
                    size={16}
                    aria-hidden="true"
                    className="text-fg-2 transition-transform duration-(--dur-fast) group-hover:translate-x-0.5 motion-reduce:transition-none"
                  />
                </span>
                {conjunto.isPending && !c ? (
                  <span className="h-10 animate-pulse rounded-inner bg-nodata-bg motion-reduce:animate-none" />
                ) : (
                  <>
                    <span className="flex flex-wrap items-baseline gap-x-2">
                      <span className="num text-figure text-fg">{n === null ? t("panel.noData") : n}</span>
                      <span className="text-sm text-fg-2">
                        {n === null ? t("spaces.multi.noCount") : capacidad ? `/ ${capacidad}` : ""}
                      </span>
                    </span>
                    <span className="flex flex-wrap items-center gap-2 text-xs">
                      <span
                        className={cn(
                          "inline-flex items-center gap-1 rounded-chip border border-border px-1.5 py-0.5",
                          !nivel && "text-fg-2",
                        )}
                      >
                        {nivel ? (
                          <span
                            aria-hidden="true"
                            className="size-2 rounded-full"
                            style={{ background: levelFill("uv", nivel) }}
                          />
                        ) : null}
                        {nivel
                          ? t("spaces.multi.level", {
                              level: t(LEVEL_KEY[nivel]),
                            })
                          : t("spaces.multi.levelNone")}
                      </span>
                      {c?.node_online === false ? (
                        <span className="inline-flex items-center gap-1 rounded-chip bg-warn-bg px-1.5 py-0.5 text-warn-fg">
                          <WifiOff size={12} aria-hidden="true" />
                          {t("spaces.multi.nodeOffline")}
                        </span>
                      ) : null}
                      {edad !== null ? (
                        <span className="num text-fg-2">
                          {t("panel.lastData", { age: formatAge(Math.max(0, edad)) })}
                        </span>
                      ) : null}
                    </span>
                  </>
                )}
              </Link>
            </li>
          );
        })}
      </ul>
      {conjunto.isError ? (
        <p role="alert" className="text-sm text-critical-fg lg:col-start-1">
          {t("spaces.panel.conditionsError")}
        </p>
      ) : null}
      {shapes.length ? (
        <Module title={t("map.multi.legend")} className="min-h-80 lg:col-start-2 lg:row-start-2 lg:min-h-0">
          <MapCanvas shapes={shapes} fitTo={puntos} ariaLabel={t("map.ariaAll")} className="min-h-64 flex-1" />
          <ul className="flex flex-wrap gap-x-3 gap-y-1 text-xs">
            {leyenda.map((l) => (
              <li key={l.id} className="flex items-center gap-1.5 text-fg">
                <span aria-hidden="true" className="size-2.5 rounded-full" style={{ background: l.color }} />
                {l.name}
              </li>
            ))}
          </ul>
        </Module>
      ) : null}
    </div>
  );
}
