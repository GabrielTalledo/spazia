// Selector de capa y leyenda del mapa (FE-50, SD-02): segmentado como el del historial y rangos con color y texto, nunca solo color.
// Base: el selector de rango de HistoryModule y la leyenda de capas del mapa del MVP (feat/panel-moderno, features/mapa).
import { useId } from "react";
import { formatNumber } from "../../routes/panel/lib/format";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { LAYERS, levelFill, type LayerId, type MapBand, type MapLayer } from "./layers";

export const layerName = (l: LayerId) => t(`map.layer.${l}`);
const LEVEL_KEY = {
  low: "map.level.low",
  moderate: "map.level.moderate",
  high: "map.level.high",
  very_high: "map.level.veryHigh",
  extreme: "map.level.extreme",
} as const;
export const levelName = (l: MapBand["level"]) => t(LEVEL_KEY[l]);

/** Valor en la unidad de la capa: la ocupación (fracción del aforo) se muestra en porcentaje. */
export function formatLayerValue(layer: LayerId, value: number, unit = ""): string {
  if (layer === "occupancy") return `${formatNumber(value * 100, 0)} %`;
  const digitos = layer === "temperature" ? 1 : 0;
  return `${formatNumber(value, digitos)}${unit ? (unit === "%" ? " %" : ` ${unit}`) : ""}`;
}

/** Sin contorno las capas no tienen dónde verse: se deshabilitan con el motivo en texto visible y enlazado (CAMBIO-016). */
export function LayerSelector({
  value,
  onChange,
  disabledReason,
}: {
  value: LayerId;
  onChange: (l: LayerId) => void;
  disabledReason?: string;
}) {
  const motivoId = useId();
  const apagado = Boolean(disabledReason);
  return (
    <div className="flex flex-col gap-1">
      <div
        role="group"
        aria-label={t("map.layer.group")}
        aria-describedby={apagado ? motivoId : undefined}
        className="flex flex-wrap gap-1"
      >
        {LAYERS.map((l) => (
          <button
            key={l}
            type="button"
            aria-pressed={!apagado && l === value}
            disabled={apagado}
            aria-describedby={apagado ? motivoId : undefined}
            onClick={() => onChange(l)}
            className={cn(
              "h-(--control-h) rounded-control border px-2.5 text-sm font-medium transition-colors duration-(--dur-fast) ease-spazia motion-reduce:transition-none disabled:cursor-not-allowed disabled:border-dashed disabled:text-fg-3",
              !apagado && l === value
                ? "border-accent bg-accent-soft text-fg"
                : "border-border text-fg-2 enabled:hover:bg-hover enabled:hover:text-fg",
            )}
          >
            {layerName(l)}
          </button>
        ))}
      </div>
      {apagado ? (
        <p id={motivoId} className="text-xs text-fg-2">
          {disabledReason}
        </p>
      ) : null}
    </div>
  );
}

function bandText(layer: LayerId, b: MapBand, unit: string): string {
  const f = (v: number) => formatLayerValue(layer, v, unit);
  if (b.from === undefined && b.to !== undefined) return t("map.band.below", { to: f(b.to) });
  if (b.to === undefined && b.from !== undefined) return t("map.band.above", { from: f(b.from) });
  if (b.from !== undefined && b.to !== undefined) return t("map.band.between", { from: f(b.from), to: f(b.to) });
  return "";
}

export function Legend({ layer, data, className }: { layer: LayerId; data?: MapLayer; className?: string }) {
  if (!data) return null;
  return (
    <figure className={cn("flex flex-col gap-1", className)}>
      <figcaption className="text-xs text-fg-2">
        {data.source === "custom"
          ? t("map.legend.custom")
          : data.reference
            ? t("map.legend.default", { reference: data.reference })
            : t("map.legend.defaultPlain")}
      </figcaption>
      <ul aria-label={t("map.legend", { layer: layerName(layer) })} className="flex flex-wrap gap-x-3 gap-y-1">
        {data.bands.map((b) => (
          <li key={b.level} className="flex items-center gap-1.5 text-xs text-fg">
            <span
              aria-hidden="true"
              className="size-3 rounded-[3px] border border-border"
              style={{ background: levelFill(layer, b.level) }}
            />
            <span className="font-medium">{levelName(b.level)}</span>
            <span className="num text-fg-2">{bandText(layer, b, data.unit)}</span>
          </li>
        ))}
      </ul>
    </figure>
  );
}
