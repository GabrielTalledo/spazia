// Comparación de un indicador entre los espacios visibles para la sesión (FE-46, 03 D-11): barras con el valor del periodo
// y tabla accesible; el espacio activo va resaltado. Con un solo espacio se explica por qué no hay comparación.
// Base: Comparacion del MVP (tabla de indicadores lado a lado), de semana anterior a espacio contra espacio.
import { BarList } from "../../charts/BarList";
import { t } from "../../i18n";
import { Module, ModuleNote } from "../../routes/panel/Module";
import type { IndicatorDefinition, Range } from "./api";
import { useComparison } from "./hooks";
import { formatValue } from "./model";
import { LoadError, RowsSkeleton } from "./parts";

interface Props {
  def: IndicatorDefinition;
  spaceId: string;
  range: Range;
  spaces: { id: string; name: string }[];
}

export function Comparison({ def, spaceId, range, spaces }: Props) {
  const varios = spaces.length > 1;
  const q = useComparison(
    def.indicator_code,
    spaces.map((s) => s.id),
    range,
    varios,
  );

  let cuerpo;
  if (!varios) cuerpo = <ModuleNote title={t("stats.cmp.one")} />;
  else if (q.status === "pending") cuerpo = <RowsSkeleton rows={Math.min(spaces.length, 5)} />;
  else if (q.status === "error") cuerpo = <LoadError onRetry={() => void q.refetch()} />;
  else {
    const filas = [...q.data.spaces].sort((a, b) => (b.value ?? -Infinity) - (a.value ?? -Infinity));
    cuerpo = (
      <BarList
        ariaLabel={t("stats.cmp.title")}
        items={filas.map((s) => ({
          key: s.space_id,
          label: s.space_name,
          value: s.value,
          display: formatValue(s.value, def.unit) ?? t("stats.noData"),
          highlight: s.space_id === spaceId,
        }))}
      />
    );
  }
  return <Module title={t("stats.cmp.title")}>{cuerpo}</Module>;
}
