// Sección de las alertas en el panel (FE-44): solo para operador y administrador, que son quienes las atienden; la persona usuaria
// ve el índice de condición y los consejos. El módulo se descarga aparte para no sumar al paquete inicial.
import { lazy, Suspense } from "react";
import { useMe } from "../../app/useSession";

const PanelAlerts = lazy(() => import("./PanelAlerts"));

export function AlertsPanel() {
  const { role } = useMe();
  if (role === "user") return null;
  return (
    <Suspense fallback={null}>
      <PanelAlerts />
    </Suspense>
  );
}
