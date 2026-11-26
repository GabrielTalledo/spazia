// Vista del Panel (SD-01, FE-39, FE-42, FE-45; SPEC-008 R3 a R12): condiciones, gráfico del día, ocupación e historial del espacio activo.
// Variable activa y rango viven en la URL (`var`, `range`); el espacio lo resuelve SpaceGate.
import { useQueries } from "@tanstack/react-query";
import { lazy, Suspense } from "react";
import { useSearchParams } from "react-router";
import { keys, seriesClass } from "../api/queries";
import { alignedWindow } from "../api/window";
import { getSeries } from "../api/endpoints";
import { useActiveSpace } from "../app/useSpaces";
import { Button } from "../components/ui/Button";
import { EmptyState } from "../components/ui/EmptyState";
import { Skeleton } from "../components/ui/Skeleton";
import { t } from "../i18n";
import { AboutModule } from "./panel/AboutModule";
import { ConditionCell } from "./panel/ConditionCell";
import { DayChartModule } from "./panel/DayChartModule";
import {
  RANGOS,
  type RangeId,
  HORA_MS,
  useCurrent,
  useOccupancySeries,
  useSpaceDetail,
  useVariables,
} from "./panel/hooks/usePanelData";
import { useGridNow, useNow } from "./panel/hooks/useNow";
import { formatAge } from "./panel/lib/format";
import { OccupancyModule } from "./panel/OccupancyModule";
import { TriangleAlert } from "lucide-react";

// El historial se pide aparte (su código y su tabla no cuentan en el paquete inicial de /panel).
const HistoryModule = lazy(() => import("./panel/HistoryModule").then((m) => ({ default: m.HistoryModule })));

export function PanelView() {
  const espacio = useActiveSpace();
  const [params, setParams] = useSearchParams();
  const now = useNow();
  const rejilla = useGridNow();
  const variables = useVariables(espacio.space_id);
  const actual = useCurrent(espacio.space_id);
  const detalle = useSpaceDetail(espacio.space_id);
  const perfil = useOccupancySeries(espacio.space_id, "1d");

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
    return (
      <div role="status" className="flex flex-col gap-(--gap)">
        <h1 className="sr-only">{espacio.name}</h1>
        <Skeleton className="h-8 w-64" />
        <div className="grid grid-cols-1 gap-(--gap) sm:grid-cols-3 lg:grid-cols-5">
          {Array.from({ length: 5 }, (_, i) => (
            <Skeleton key={i} className="h-11 sm:h-(--tile-h)" />
          ))}
        </div>
        <Skeleton className="h-64" />
        <Skeleton className="h-60" />
        <span className="sr-only">{t("state.loading")}</span>
      </div>
    );
  }
  if (variables.isError || actual.isError) {
    return (
      <>
        <h1 className="sr-only">{espacio.name}</h1>
        <EmptyState
          icon={TriangleAlert}
          title={t("state.errorTitle")}
          hint={t("state.errorHint")}
          action={
            <Button
              onClick={() => {
                void variables.refetch();
                void actual.refetch();
              }}
            >
              {t("state.retry")}
            </Button>
          }
        />
      </>
    );
  }

  const fetchedAt = actual.dataUpdatedAt;
  const edad = Math.max(0, (now - fetchedAt) / 1000);
  const espacioFull = detalle.data;
  return (
    <div className="flex flex-col gap-(--gap) lg:grid lg:h-full lg:grid-rows-[auto_auto_minmax(15rem,1fr)_minmax(15rem,1fr)]">
      <div className="flex min-h-8 flex-wrap items-baseline gap-x-3">
        <h1 className="text-title text-fg">{espacio.name}</h1>
        <span className="num text-sm text-fg-2">{t("panel.updated", { age: formatAge(edad) })}</span>
      </div>
      {habilitadas.length === 0 ? (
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
      <div className="contents min-h-0 gap-(--gap) lg:grid lg:grid-cols-[minmax(0,7fr)_minmax(0,3fr)]">
        <div className="order-2 lg:contents">
          <DayChartModule
            spaceId={espacio.space_id}
            variable={activa}
            occupancy={perfil.data}
            low={espacioFull?.occupancy_low}
            high={espacioFull?.occupancy_high}
            now={now}
          />
        </div>
        <div className="order-5 lg:contents">
          <AboutModule spaceId={espacio.space_id} />
        </div>
      </div>
      <div className="contents min-h-0 gap-(--gap) lg:grid lg:grid-cols-[minmax(0,4fr)_minmax(0,6fr)]">
        <div className="order-1 lg:contents">
          <OccupancyModule
            estado={actual.data?.occupancy}
            now={now}
            capacity={espacioFull?.capacity}
            perfil={perfil.data}
          />
        </div>
        <div className="order-3 lg:contents">
          <Suspense fallback={<Skeleton className="min-h-60" />}>
            <HistoryModule spaceId={espacio.space_id} range={rango} onRange={(r) => cambiar("range", r)} />
          </Suspense>
        </div>
      </div>
    </div>
  );
}
