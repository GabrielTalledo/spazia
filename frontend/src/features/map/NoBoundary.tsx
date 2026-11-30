// Mapa de un espacio sin contorno (FE-50, CAMBIO-016): aviso compacto con la ubicación aproximada si el nodo ya está ubicado
// (respaldo plano del lienzo, sin dependencias), lecturas actuales y la ficha y las fotos repartiendo el alto restante.
import { MapPinned } from "lucide-react";
import type { ReactNode } from "react";
import { t } from "../../i18n";
import { Module } from "../../routes/panel/Module";
import { squareAround, type LonLat } from "./geo";
import { MapCanvas } from "./MapCanvas";
import { SpaceReadings } from "./SpaceReadings";

interface Props {
  space: { space_id: string; slug: string; name: string };
  editor: boolean;
  /** Posición del nodo del espacio, si se conoce: es la mejor ubicación aproximada sin contorno. */
  nodePos: LonLat | null;
  tools: ReactNode;
  sheet: ReactNode;
  photos: ReactNode;
  zones: ReactNode;
}

export function NoBoundary({ space, editor, nodePos, tools, sheet, photos, zones }: Props) {
  return (
    <div className="flex flex-col gap-(--gap) lg:flex-1">
      {tools}
      <div className="grid gap-(--gap) lg:flex-1 lg:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
        <div className="flex min-w-0 flex-col gap-(--gap)">
          <section
            aria-label={t("map.noBoundary.title")}
            className="flex flex-col gap-2 rounded-card border border-dashed border-border-strong bg-surface px-(--pad-card) py-3"
          >
            <div className="flex items-start gap-3">
              <MapPinned size={18} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-3" />
              <div className="min-w-0">
                <p className="text-base font-medium text-fg">{t("map.noBoundary.title")}</p>
                <p className="text-sm text-fg-2">
                  {editor ? t("map.noBoundary.hintEditor") : t("map.noBoundary.hintUser")}
                </p>
              </div>
            </div>
            {nodePos ? (
              <>
                <p className="text-xs font-medium text-fg-2">{t("map.fallback.title")}</p>
                <MapCanvas
                  compact
                  shapes={[]}
                  fitTo={squareAround(nodePos, 400)}
                  node={{ pos: nodePos, label: t("map.fallback.marker", { name: space.name }) }}
                  ariaLabel={t("map.fallback.aria", { name: space.name })}
                  className="h-40"
                />
              </>
            ) : null}
          </section>
          <Module title={t("map.readings.title")}>
            <SpaceReadings spaceId={space.space_id} slug={space.slug} name={space.name} />
          </Module>
          <div className="flex flex-col lg:flex-1 lg:[&>section]:flex-1">{sheet}</div>
        </div>
        <div className="flex min-w-0 flex-col gap-(--gap)">
          <div className="flex flex-col lg:flex-1 lg:[&>section]:flex-1">{photos}</div>
          {zones}
        </div>
      </div>
    </div>
  );
}
