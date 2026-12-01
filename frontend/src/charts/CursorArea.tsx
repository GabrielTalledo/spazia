// Cursor compartido de los gráficos SVG de un grupo: puntero, toque y flechas eligen un índice que todos marcan; el
// detalle propio va en una línea fija bajo cada gráfico, así nunca se sale de la pantalla ni se encima (CAMBIO-022).
import { useState, type ReactNode } from "react";

export interface CursorProps {
  /** Índice marcado en el grupo; nulo si no hay ninguno. */
  active?: number | null;
  onActive?: (index: number | null) => void;
  /** Texto del punto marcado (o la indicación para usarlo). */
  detail?: string;
}

interface Props extends CursorProps {
  n: number;
  /** Ancho del lienzo y márgenes laterales del área de datos, en sus unidades. */
  width: number;
  left: number;
  right: number;
  label: string;
  children: ReactNode;
}

export function CursorArea({ n, width, left, right, label, active = null, onActive, detail, children }: Props) {
  const [focused, setFocused] = useState(false);
  if (!onActive) return <>{children}</>;

  const point = (e: React.PointerEvent<HTMLDivElement>) => {
    const box = e.currentTarget.getBoundingClientRect();
    const x = ((e.clientX - box.left) / box.width) * width;
    onActive(Math.min(n - 1, Math.max(0, Math.floor((x - left) / ((width - left - right) / n)))));
  };
  const keys = (e: React.KeyboardEvent) => {
    if (e.key === "Escape") return onActive(null);
    if (e.key !== "ArrowLeft" && e.key !== "ArrowRight") return;
    e.preventDefault();
    const step = e.key === "ArrowRight" ? 1 : -1;
    const from = active ?? (step === 1 ? -1 : n);
    onActive(Math.min(n - 1, Math.max(0, from + step)));
  };

  return (
    <div>
      <div
        role="group"
        aria-label={label}
        tabIndex={0}
        onKeyDown={keys}
        onFocus={() => setFocused(true)}
        onBlur={() => {
          setFocused(false);
          onActive(null);
        }}
        onPointerMove={point}
        onPointerDown={point}
        // Con ratón, salir limpia; con el dedo la marca queda hasta tocar fuera.
        onPointerLeave={(e) => e.pointerType === "mouse" && onActive(null)}
        className="touch-pan-y rounded-inner"
      >
        {children}
      </div>
      <p className="num min-h-8 text-xs leading-4 text-fg-2" aria-live={focused ? "polite" : "off"}>
        {detail}
      </p>
    </div>
  );
}
