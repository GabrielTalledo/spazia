// Vista del Panel (SD-01, FE-39): en el esqueleto muestra su estado vacío; los módulos con datos llegan con el lote del Panel.
import { LayoutDashboard } from "lucide-react";
import { EmptyState } from "../components/ui/EmptyState";
import { t } from "../i18n";

export function PanelView() {
  return (
    <section className="flex flex-col gap-(--gap)">
      <h1 className="text-title text-fg">{t("panel.title")}</h1>
      <EmptyState icon={LayoutDashboard} title={t("panel.emptyTitle")} hint={t("panel.emptyHint")} />
    </section>
  );
}
