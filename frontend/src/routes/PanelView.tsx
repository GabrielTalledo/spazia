// Vista del Panel (SD-01, FE-39, FE-42, FE-45, FE-50; SPEC-008 R3 a R12; 06 §8 crit. 1): condiciones, gráfico del día, ocupación,
// historial, mapa y ranuras de alertas y recomendaciones del espacio activo. Variable y rango viven en la URL; el espacio, en SpaceGate.
// Desde 1600 px la columna lateral se abre en dos (IUI-F1-05); cada módulo muestra su propio error (IUI-F1-07).
import { useQueries } from "@tanstack/react-query";
import { TriangleAlert } from "lucide-react";
import { lazy, Suspense, useState } from "react";
import type { DayBands } from "../features/map/ChartBands";
import { useSearchParams } from "react-router";
import { getSeries } from "../api/endpoints";
import { ApiError } from "../api/http";
import { keys, seriesClass } from "../api/queries";
import { alignedWindow } from "../api/window";
import { useActiveSpace } from "../app/useSpaces";
import { Button } from "../components/ui/Button";
import { EmptyState } from "../components/ui/EmptyState";
import { Skeleton } from "../components/ui/Skeleton";
import { spacesShellMessages } from "../features/spaces/shellMessages";
import { registerMessages, t } from "../i18n";
import { ConditionCell } from "./panel/ConditionCell";
import { DayChartModule } from "./panel/DayChartModule";
import { useGridNow, useNow } from "./panel/hooks/useNow";
import {
  HORA_MS,
  RANGOS,
  type RangeId,
  useCurrent,
  useOccupancySeries,
  useSpaceDetail,
  useVariables,
} from "./panel/hooks/usePanelData";
import { formatAge } from "./panel/lib/format";
import { ModuleNote } from "./panel/Module";
import { OccupancyModule } from "./panel/OccupancyModule";

registerMessages(spacesShellMessages);

// El historial, el mapa y las ranuras se piden aparte (su código no cuenta en el paquete inicial de /panel).
const HistoryModule = lazy(() => import("./panel/HistoryModule").then((m) => ({ default: m.HistoryModule })));
const ChartBands = lazy(() => import("../features/map/ChartBands"));
const PanelSide = lazy(() => import("./panel/PanelSide"));

const REJILLA =
  "flex flex-col gap-(--gap) lg:grid lg:h-full lg:grid-cols-[minmax(0,7fr)_minmax(0,3fr)] lg:grid-rows-[auto_auto_minmax(15rem,1fr)_auto] min-[1600px]:grid-cols-[minmax(0,6fr)_minmax(0,5fr)]";

/** Texto del error según su causa: el servidor respondió mal o no hubo red (IUI-F1-07). */
const errorText = (e: unknown) => t(e instanceof ApiError ? "spaces.panel.errorServer" : "spaces.panel.errorNetwork");

/** Esqueleto con la rejilla del panel y tantas celdas como variables conocidas (IUI-F1-08). */
function PanelLoading({ name, cells }: { name: string; cells: number }) {
  return (
    <div role="status" className={REJILLA}>
      <h1 className="sr-only">{name}</h1>
      <Skeleton className="h-8 w-64 lg:col-span-2" />
      <div className="grid grid-cols-1 gap-(--gap) sm:grid-cols-[repeat(auto-fit,minmax(180px,1fr))] lg:col-span-2">
        {Array.from({ length: Math.max(1, cells) }, (_, i) => (
          <Skeleton key={i} className="h-11 sm:h-(--tile-h)" />
        ))}
      </div>
      <Skeleton className="h-64 lg:h-auto" />
      <Skeleton className="h-60 lg:row-span-2 lg:h-auto" />
      <Skeleton className="h-60" />
      <span className="sr-only">{t("state.loading")}</span>
    </div>
  );
}

export function PanelView() {
  const espacio = useActiveSpace();
  const [params, setParams] = useSearchParams();
  const now = useNow();
  const rejilla = useGridNow();
  const variables = useVariables(espacio.space_id);
  const actual = useCurrent(espacio.space_id);
  const detalle = useSpaceDetail(espacio.space_id);
  const perfil = useOccupancySeries(espacio.space_id, "1d");
  // Los rangos del mapa sombrean el gráfico del día; los lee ChartBands, que solo se carga si hay contorno.
  const [bandas, setBandas] = useState<DayBands>();

  const habilitadas = (variables.data ?? []).filter((v) => v.enabled);
  const activa = habilitadas.find((v) => v.code === params.get("var")) ?? habilitadas[0];
  const rangoUrl = params.get("range");
  const rango: RangeId = rangoUrl && rangoUrl in RANGOS ? (rangoUrl as RangeId) : "1d";

  // Una serie de 24 h por variable alimenta el mini gráfico de su celda (misma clave que el gráfico del día).
  const ventana = alignedWindow(rejilla, 24 * HORA_MS);
  const tendencias = useQueries({
    queries: habilitadas.map((v) => ({
      queryKey: keys.series(espacio.space_id, v.code, ventana.from, ventana.to),
      queryFn: ({ signal }: { signal: AbortSignal }) => getSeries(espacio.space_id, v.code, ventana, { signal }),
      ...seriesClass,
    })),
  });

  const cambiar = (clave: string, valor: string) =>
    setParams(
      (previo) => {
        const siguiente = new URLSearchParams(previo);
        siguiente.set(clave, valor);
        return siguiente;
      },
      { replace: true },
    );

  if (variables.isPending || actual.isPending) {
    return <PanelLoading name={espacio.name} cells={habilitadas.length || 5} />;
  }
  if (variables.isError) {
    return (
      <>
        <h1 className="sr-only">{espacio.name}</h1>
        <EmptyState
          icon={TriangleAlert}
          title={t("state.errorTitle")}
          hint={errorText(variables.error)}
          action={<Button onClick={() => void variables.refetch()}>{t("state.retry")}</Button>}
        />
      </>
    );
  }

  const fetchedAt = actual.dataUpdatedAt;
  const edad = Math.max(0, (now - fetchedAt) / 1000);
  const espacioFull = detalle.data;
  return (
    <div className={REJILLA}>
      <div className="flex min-h-8 flex-wrap items-baseline gap-x-3 lg:col-span-2">
        <h1 className="text-title text-fg">{espacio.name}</h1>
        {actual.data ? (
          <span className="num text-sm text-fg-2">{t("panel.updated", { age: formatAge(edad) })}</span>
        ) : null}
      </div>
      <div className="lg:col-span-2">
        {actual.isError && !actual.data ? (
          <div className="rounded-card border border-border bg-surface px-(--pad-card)">
            <ModuleNote
              title={t("spaces.panel.conditionsError")}
              hint={errorText(actual.error)}
              action={
                <Button variant="outline" onClick={() => void actual.refetch()}>
                  {t("state.retry")}
                </Button>
              }
            />
          </div>
        ) : habilitadas.length === 0 ? (
          <EmptyState icon={TriangleAlert} title={t("panel.emptyConditions")} hint={t("panel.emptyConditionsHint")} />
        ) : (
          <ul
            aria-label={t("panel.conditions")}
            className="grid grid-cols-1 gap-(--gap) sm:grid-cols-[repeat(auto-fit,minmax(180px,1fr))]"
          >
            {habilitadas.map((v, i) => (
              <li key={v.code} className="contents">
                <ConditionCell
                  variable={v}
                  estado={actual.data?.variables.find((e) => e.code === v.code)}
                  fetchedAt={fetchedAt}
                  now={now}
                  points={tendencias[i]?.data?.points}
                  selected={v.code === activa?.code}
                  onSelect={() => cambiar("var", v.code)}
                />
              </li>
            ))}
          </ul>
        )}
      </div>
      <div className="order-2 lg:order-none lg:col-start-1 lg:row-start-3 lg:flex lg:min-h-0 lg:flex-col">
        {espacioFull?.boundary_geojson ? (
          <Suspense fallback={null}>
            <ChartBands
              spaceId={espacio.space_id}
              boundary={espacioFull.boundary_geojson}
              code={activa?.code}
              onChange={setBandas}
            />
          </Suspense>
        ) : null}
        <DayChartModule
          spaceId={espacio.space_id}
          variable={activa}
          occupancy={perfil.data}
          low={espacioFull?.occupancy_low}
          high={espacioFull?.occupancy_high}
          now={now}
          bands={bandas}
        />
      </div>
      <div className="contents gap-(--gap) lg:col-start-1 lg:row-start-4 lg:grid lg:min-h-0 lg:grid-cols-[minmax(0,4fr)_minmax(0,6fr)]">
        <div className="order-1 lg:order-none lg:contents">
          <OccupancyModule
            estado={actual.data?.occupancy}
            now={now}
            capacity={espacioFull?.capacity}
            perfil={perfil.data}
            nodeOnline={actual.data?.node_online}
          />
        </div>
        <div className="order-3 lg:order-none lg:contents">
          <Suspense fallback={<Skeleton className="min-h-60" />}>
            <HistoryModule spaceId={espacio.space_id} range={rango} onRange={(r) => cambiar("range", r)} />
          </Suspense>
        </div>
      </div>
      {/* La lateral se posiciona dentro de su celda: no fija la altura de las filas y se desplaza por dentro. */}
      <div className="order-4 lg:relative lg:order-none lg:col-start-2 lg:row-span-2 lg:row-start-3 lg:min-h-0">
        <div className="flex flex-col gap-(--gap) lg:absolute lg:inset-0 lg:overflow-y-auto lg:overscroll-contain min-[1600px]:grid min-[1600px]:grid-cols-2 min-[1600px]:content-start min-[1600px]:items-start">
          <Suspense fallback={<Skeleton className="h-60" />}>
            <PanelSide spaceId={espacio.space_id} slug={espacio.slug} />
          </Suspense>
        </div>
      </div>
    </div>
  );
}
