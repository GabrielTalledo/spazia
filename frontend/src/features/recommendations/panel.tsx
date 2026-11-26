// Sección de los consejos y del índice de condición en el panel, para todos los roles. El módulo se descarga aparte para no
// sumar al paquete inicial.
import { lazy, Suspense } from "react";

const RecommendationsModule = lazy(() => import("./RecommendationsModule"));

export function RecommendationsPanel() {
  return (
    <Suspense fallback={null}>
      <RecommendationsModule />
    </Suspense>
  );
}
