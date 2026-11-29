// Vista semanal: siete columnas de lunes a domingo; el encabezado de un día abre su vista diaria. Base: WeekView del MVP.
import { TimeGrid, type TimeGridProps } from "./TimeGrid";

export function WeekView(props: TimeGridProps & { onOpenDay: (date: string) => void }) {
  return <TimeGrid {...props} />;
}
