// Módulo del mapa en el panel (FE-50, 06 §8 crit. 1): contorno compacto teñido por la capa elegida y enlace al mapa completo.
// Se carga aparte del panel; sin contorno no pide capas (evita lecturas inútiles). Base: el mini mapa del panel del MVP.
import { ArrowUpRight } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { useCurrent, useSpaceDetail } from "../../routes/panel/hooks/usePanelData";
import { Module, ModuleNote } from "../../routes/panel/Module";
import { ringOf } from "./geo";
import { useMapLayers } from "./hooks";
import { LayerSelector } from "./LayerControls";
import { MapCanvas } from "./MapCanvas";
import { LayerReadout, spaceColor } from "./MapShapes";
import { bandFor, layerReading, levelFill, type LayerId } from "./layers";
import { mapMessages } from "./messages";

registerMessages(mapMessages);

export function MapPanel({ spaceId, slug }: { spaceId: string; slug: string }) {
  const detalle = useSpaceDetail(spaceId);
  const anillo = ringOf(detalle.data?.boundary_geojson);
  const conContorno = anillo.length >= 3;
  const capas = useMapLayers(spaceId, conContorno);
  const actual = useCurrent(spaceId);
  const [capa, setCapa] = useState<LayerId>("occupancy");
  const abrir = (
    <Link
      to={`/map?space=${encodeURIComponent(slug)}&layer=${capa}`}
      className="inline-flex items-center gap-1 rounded-control text-sm font-medium text-accent underline-offset-4 hover:underline focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none"
    >
      {t("map.open")}
      <ArrowUpRight size={14} aria-hidden="true" />
    </Link>
  );
  if (detalle.isPending) return <Skeleton className="h-28" />;
  if (!detalle.data || !conContorno) {
    return (
      <Module title={t("map.panel.title")} actions={abrir}>
        <ModuleNote title={t("map.panel.noBoundary")} hint={t("map.panel.noBoundaryHint")} />
      </Module>
    );
  }
  const datos = capas.data?.layers.find((l) => l.layer === capa);
  const lectura = layerReading(capa, actual.data, detalle.data.capacity);
  const banda = datos ? bandFor(lectura.value, datos.bands) : null;
  return (
    <Module title={t("map.panel.title")} actions={abrir} className="min-h-0">
      <LayerSelector value={capa} onChange={setCapa} />
      <MapCanvas
        compact
        shapes={[
          {
            id: spaceId,
            ring: anillo,
            stroke: spaceColor(detalle.data, 0),
            fill: banda ? levelFill(capa, banda.level) : null,
            label: "",
          },
        ]}
        fitTo={anillo}
        ariaLabel={t("map.aria", { name: detalle.data.name })}
        className="h-40 min-h-32 flex-1"
      />
      <LayerReadout layer={capa} reading={lectura} band={banda} unit={datos?.unit} />
    </Module>
  );
}
