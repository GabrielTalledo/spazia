// Mapa de varios espacios (FE-98, CAMBIO-016): formas con el color de cada espacio, leyenda con la lectura de la capa y una ficha
// del espacio elegido con sus últimas lecturas y el paso a su panel. Las lecturas completas se piden solo al abrir la ficha.
import { X } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../../routes/panel/Module";
import { useAllSpacesShapes } from "./MapShapes";
import { MapCanvas } from "./MapCanvas";
import { SpaceReadings } from "./SpaceReadings";
import type { LayerId } from "./layers";

export function AllSpaces({ layer, onOpen }: { layer: LayerId; onOpen: (slug: string) => void }) {
  const { shapes, puntos, leyenda, cargando } = useAllSpacesShapes(layer);
  const [elegido, setElegido] = useState<string | null>(null);
  if (cargando) return <Skeleton className="h-[32rem]" />;
  const ficha = leyenda.find((e) => e.id === elegido);
  const alternar = (id: string) => setElegido((previo) => (previo === id ? null : id));
  return (
    <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1fr)_20rem]">
      <MapCanvas
        shapes={shapes.map((s) => ({ ...s, selected: s.id === elegido }))}
        fitTo={puntos}
        ariaLabel={t("map.ariaAll")}
        onShape={alternar}
        className="h-[min(36rem,70vh)] min-h-80"
      />
      <div className="flex min-w-0 flex-col gap-(--gap)">
        <Module title={t("map.multi.legend")}>
          <ul className="flex flex-col gap-1">
            {leyenda.map((e) => (
              <li key={e.id}>
                <button
                  type="button"
                  onClick={() => alternar(e.id)}
                  aria-expanded={e.id === elegido}
                  className={cn(
                    "motion-fade flex w-full items-center gap-2 rounded-control px-2 py-1.5 text-left text-sm text-fg hover:bg-hover",
                    e.id === elegido && "bg-accent-soft",
                  )}
                >
                  <span aria-hidden="true" className="size-3 shrink-0 rounded-full" style={{ background: e.color }} />
                  <span className="min-w-0 flex-1 truncate font-medium">{e.name}</span>
                  <span className="num shrink-0 text-xs text-fg-2">{e.label}</span>
                </button>
              </li>
            ))}
          </ul>
        </Module>
        {ficha ? (
          <Module
            title={ficha.name}
            className="motion-fade"
            actions={
              <Button variant="ghost" size="icon" aria-label={t("ui.close")} onClick={() => setElegido(null)}>
                <X size={16} aria-hidden="true" />
              </Button>
            }
          >
            <SpaceReadings spaceId={ficha.id} slug={ficha.slug} name={ficha.name} />
            <Button variant="outline" onClick={() => onOpen(ficha.slug)}>
              {t("map.multi.only")}
            </Button>
          </Module>
        ) : null}
      </div>
    </div>
  );
}
