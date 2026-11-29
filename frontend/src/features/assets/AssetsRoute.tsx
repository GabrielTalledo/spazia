// Entrada compartida de activos y plantillas de espacio: carga solo la vista de la ruta abierta (FE-26, FE-81).
import { lazy, Suspense } from "react";
import { useLocation } from "react-router";

const Assets = lazy(() => import("./AssetsView"));
const Templates = lazy(() => import("../spaces/TemplatesView"));

export default function AssetsRoute() {
  const View = useLocation().pathname.startsWith("/admin/space-templates") ? Templates : Assets;
  return (
    <Suspense fallback={null}>
      <View />
    </Suspense>
  );
}
