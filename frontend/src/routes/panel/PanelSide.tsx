// Columna lateral del panel (06 §8, IUI-F1-05): alertas, mapa, reservas de hoy, ficha y recomendaciones. Se carga aparte del paquete inicial;
// desde 1280 px se abre en dos columnas. Las ranuras de alertas y recomendaciones las llenan sus lotes (F2-05).
import { lazy, Suspense } from "react";
import { Skeleton } from "../../components/ui/Skeleton";
import { AlertsPanel } from "../../features/alerts/panel";
import { BookingsPanel } from "../../features/bookings/panel";
import { RecommendationsPanel } from "../../features/recommendations/panel";
import { AboutModule } from "./AboutModule";

const MapPanel = lazy(() => import("../../features/map/panel").then((m) => ({ default: m.MapPanel })));

// Sin «min-h-0»: dentro de la lateral con desplazamiento, una columna encogible desbordaba sobre la siguiente.
const COLUMNA = "flex w-full min-w-0 shrink-0 flex-col gap-(--gap)";

export default function PanelSide({ spaceId, slug }: { spaceId: string; slug: string }) {
  return (
    <>
      <div className={COLUMNA}>
        <AlertsPanel />
        <Suspense fallback={<Skeleton className="h-28" />}>
          <MapPanel spaceId={spaceId} slug={slug} />
        </Suspense>
        <BookingsPanel />
        <AboutModule spaceId={spaceId} />
      </div>
      <div className={COLUMNA}>
        <RecommendationsPanel />
      </div>
    </>
  );
}
