// Formas del mapa (FE-50, FE-98): color propio de cada espacio, relleno por nivel de la capa y lectura vigente con su edad.
// Base: el tinte por nivel del mapa del MVP (feat/panel-moderno, features/mapa/lib/tint.ts), con colores de los tokens.
import { useNow } from "../../routes/panel/hooks/useNow";
import { useQueries } from "@tanstack/react-query";
import { getSpace, type SpaceSummary } from "../../api/endpoints";
import { catalogClass } from "../../api/queries";
import { useSpaces } from "../../app/useSpaces";
import { t } from "../../i18n";
import { formatAge } from "../../routes/panel/lib/format";
import { listMapLayers } from "./api";
import { ringOf, type LonLat } from "./geo";
import { mapKeys, useSpaceConditions } from "./hooks";
import { formatLayerValue, layerName, levelName } from "./LayerControls";
import { bandFor, layerReading, levelFill, type LayerId, type LayerReading, type MapBand } from "./layers";
import type { Shape } from "./MapCanvas";

/** Color del espacio: el del catálogo o una serie de la paleta por su posición. */
export const spaceColor = (e: Pick<SpaceSummary, "color">, i: number) => e.color || `var(--series-${(i % 6) + 1})`;

export function useAllSpacesShapes(layer: LayerId) {
  const { espacios } = useSpaces();
  const ids = espacios.map((e) => e.space_id);
  const detalles = useQueries({
    queries: ids.map((id) => ({
      queryKey: ["catalog", "space", id],
      queryFn: ({ signal }: { signal: AbortSignal }) => getSpace(id, { signal }),
      ...catalogClass,
    })),
  });
  const anillos = detalles.map((d) => ringOf(d.data?.boundary_geojson));
  const capas = useQueries({
    queries: ids.map((id, i) => ({
      queryKey: mapKeys.layers(id),
      queryFn: ({ signal }: { signal: AbortSignal }) => listMapLayers(id, { signal }),
      enabled: anillos[i].length >= 3,
      ...catalogClass,
    })),
  });
  const estados = useSpaceConditions(ids);
  const shapes: Shape[] = [];
  const leyenda: { id: string; slug: string; name: string; color: string; label: string }[] = [];
  espacios.forEach((e, i) => {
    const color = spaceColor(e, i);
    const lectura = layerReading(
      layer,
      estados.data?.items.find((c) => c.space_id === e.space_id),
      detalles[i].data?.capacity,
    );
    const datos = capas[i].data?.layers.find((l) => l.layer === layer);
    const banda = datos ? bandFor(lectura.value, datos.bands) : null;
    const label =
      banda && lectura.value !== null
        ? t("map.label", {
            name: e.name,
            value: formatLayerValue(layer, lectura.value, datos?.unit),
            level: levelName(banda.level),
          })
        : t("map.labelNoData", { name: e.name });
    leyenda.push({ id: e.space_id, slug: e.slug, name: e.name, color, label: label.replace(`${e.name} · `, "") });
    if (anillos[i].length >= 3)
      shapes.push({
        id: e.space_id,
        ring: anillos[i],
        stroke: color,
        fill: banda ? levelFill(layer, banda.level) : null,
        label,
      });
  });
  const puntos: LonLat[] = anillos.flat();
  return { shapes, puntos, leyenda, cargando: detalles.some((d) => d.isPending) };
}

/** Lectura vigente de la capa en texto: valor, nivel y edad; «sin dato vigente» si venció. */
export function LayerReadout({
  layer,
  reading,
  band,
  unit,
}: {
  layer: LayerId;
  reading: LayerReading;
  band: MapBand | null;
  unit?: string;
}) {
  const ahora = useNow();
  const edad = reading.ts ? Math.max(0, (ahora - Date.parse(reading.ts)) / 1000) : null;
  return (
    <p className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm text-fg" aria-live="polite">
      {band && reading.value !== null ? (
        <>
          <span className="inline-flex items-center gap-1.5">
            <span
              aria-hidden="true"
              className="size-3 rounded-full"
              style={{ background: levelFill(layer, band.level) }}
            />
            {t("map.reading", {
              layer: layerName(layer),
              value: formatLayerValue(layer, reading.value, unit),
              level: levelName(band.level).toLowerCase(),
            })}
          </span>
        </>
      ) : (
        <span className="text-fg-2">{t("map.readingNoData", { layer: layerName(layer) })}</span>
      )}
      {edad !== null ? (
        <span className="num text-xs text-fg-2">{t("map.readingAge", { age: formatAge(edad) })}</span>
      ) : null}
    </p>
  );
}
