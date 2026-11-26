// Rangos del mapa como fondo del gráfico del día (FE-50, IUI-F1-06): se carga aparte, solo si el espacio tiene contorno,
// para no sumar la geometría ni las consultas del mapa al paquete inicial del panel.
import { useEffect, useMemo } from "react";
import type { ChartBand } from "../../charts/Chart";
import { t } from "../../i18n";
import { ringOf } from "./geo";
import { useMapLayers } from "./hooks";
import { LAYER_VARIABLE, levelFill, type LayerId } from "./layers";

export interface DayBands {
  items: ChartBand[];
  note: string;
}

/** Código de variable → capa del mapa con rangos. */
const CAPA_DE: Record<string, LayerId> = Object.fromEntries(
  Object.entries(LAYER_VARIABLE).map(([capa, variable]) => [variable, capa as LayerId]),
);

export default function ChartBands({
  spaceId,
  boundary,
  code,
  onChange,
}: {
  spaceId: string;
  boundary: unknown;
  code?: string;
  onChange: (bands: DayBands | undefined) => void;
}) {
  const conContorno = ringOf(boundary).length >= 3;
  const capas = useMapLayers(spaceId, conContorno);
  const capa = code ? CAPA_DE[code] : undefined;
  const bandas = useMemo<DayBands | undefined>(() => {
    const datos = capa ? capas.data?.layers.find((l) => l.layer === capa) : undefined;
    if (!capa || !datos?.bands.length) return undefined;
    return {
      items: datos.bands.map((b) => ({ from: b.from, to: b.to, color: levelFill(capa, b.level) })),
      note: datos.reference ? t("spaces.chart.bands", { reference: datos.reference }) : t("spaces.chart.bandsCustom"),
    };
  }, [capa, capas.data]);
  useEffect(() => {
    onChange(bandas);
    return () => onChange(undefined);
  }, [bandas, onChange]);
  return null;
}
