// Carga diferida del gráfico (R11): uPlot sale del paquete inicial y se pide solo cuando una vista lo dibuja.
import { lazy, Suspense, type ComponentProps } from "react";
import { Skeleton } from "../components/ui/Skeleton";
import { t } from "../i18n";

const Chart = lazy(() => import("./Chart"));

export function LazyChart(props: ComponentProps<typeof Chart>) {
  return (
    <Suspense
      fallback={
        <div role="status">
          <Skeleton style={{ height: props.height }} />
          <span className="sr-only">{t("chart.loading")}</span>
        </div>
      }
    >
      <Chart {...props} />
    </Suspense>
  );
}
