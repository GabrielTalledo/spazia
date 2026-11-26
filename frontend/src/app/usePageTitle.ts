// Título del documento por vista (IUI-F0-09): «Vista · Spazia»; la vista «no encontrada» lleva el mismo para toda ruta no permitida.
import { useEffect } from "react";
import { t } from "../i18n";

export function usePageTitle(vista: string) {
  useEffect(() => {
    document.title = t("app.titleFormat", { page: vista });
  }, [vista]);
}
