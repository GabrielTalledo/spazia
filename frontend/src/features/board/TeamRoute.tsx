// Entrada compartida del tablero y las incidencias: carga solo la vista de la ruta abierta.
import { lazy, Suspense } from "react";
import { useLocation } from "react-router";

const Board = lazy(() => import("./BoardView"));
const Incidents = lazy(() => import("../incidents/IncidentsView"));

export default function TeamRoute() {
  const View = useLocation().pathname.startsWith("/ops/incidents") ? Incidents : Board;
  return (
    <Suspense fallback={null}>
      <View />
    </Suspense>
  );
}
