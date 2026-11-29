// Columnas por hora en SVG ligero: una hora sin dato queda como hueco, nunca como cero (FE-77, INV-03). La tabla
// equivalente la pone quien lo usa. Base: los mini perfiles de `analisis/components/PerfilHorario` del MVP.
import { hourLabel } from "./model";

interface Props {
  values: (number | null)[];
  hours: number[];
  token: string;
  ariaLabel: string;
}

const W = 240;
const H = 100;
const STEP = W / 24;

/** El dibujo se estira a lo ancho con alto fijo; las horas van en texto aparte para no escalar con él. */
export function HourColumns({ values, hours, token, ariaLabel }: Props) {
  const max = Math.max(1, ...values.filter((v): v is number => v !== null));
  return (
    <div className="grid gap-0.5">
      <svg
        viewBox={`0 0 ${W} ${H}`}
        preserveAspectRatio="none"
        role="img"
        aria-label={ariaLabel}
        className="h-16 w-full border-b border-border"
      >
        {values.map((v, i) => {
          if (v === null) return null;
          const alto = Math.max(1, (v / max) * H);
          return (
            <rect
              key={hours[i]}
              x={hours[i]! * STEP + 1}
              y={H - alto}
              width={STEP - 2}
              height={alto}
              fill={`var(${token})`}
            />
          );
        })}
      </svg>
      <div aria-hidden="true" className="num grid grid-cols-4 text-xs text-fg-3">
        {[0, 6, 12, 18].map((h) => (
          <span key={h}>{hourLabel(h)}</span>
        ))}
      </div>
    </div>
  );
}
