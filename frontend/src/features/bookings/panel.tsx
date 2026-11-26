// Sección de las reservas en el panel: franjas libres de hoy del espacio activo. Se carga bajo demanda para no
// sumar el catálogo de reservas al paquete inicial; mientras carga no dibuja nada.
import { lazy, Suspense } from "react";

const FreeToday = lazy(() => import("./FreeToday"));

export function BookingsPanel() {
  return (
    <Suspense fallback={null}>
      <FreeToday />
    </Suspense>
  );
}
