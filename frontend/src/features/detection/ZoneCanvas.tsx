// Lienzo del editor de zonas (FE-66): la imagen de configuración, si la hay, se pinta desde memoria y encima se editan
// los polígonos en píxeles; ratón, toque y teclado. Base: operaciones del editor de polígonos del mapa del MVP (DLT-029).
import { useRef, useState, type KeyboardEvent, type PointerEvent } from "react";
import { addPoint, clampPx, movePoint, removePoint, type Px } from "./polygon";
import type { ZoneDraft } from "./model";
import { tx } from "./text";

const PASO = 1;
const PASO_LARGO = 10;

export function ZoneCanvas({
  imageUrl,
  width,
  height,
  zones,
  selected,
  onChange,
}: {
  imageUrl: string | null;
  width: number;
  height: number;
  zones: ZoneDraft[];
  selected: number;
  onChange: (index: number, points: Px[]) => void;
}) {
  const svg = useRef<SVGSVGElement>(null);
  const [arrastre, setArrastre] = useState<number | null>(null);
  const zona = zones[selected];

  const aPx = (e: PointerEvent): Px => {
    const caja = svg.current?.getBoundingClientRect();
    if (!caja || caja.width === 0) return [0, 0];
    return clampPx(
      [((e.clientX - caja.left) / caja.width) * width, ((e.clientY - caja.top) / caja.height) * height],
      width,
      height,
    );
  };

  const alPulsar = (e: PointerEvent<SVGSVGElement>) => {
    if (!zona || e.target !== e.currentTarget) return;
    onChange(selected, addPoint(zona.points, aPx(e)));
  };

  const alMover = (e: PointerEvent<SVGSVGElement>) => {
    if (arrastre === null || !zona) return;
    onChange(selected, movePoint(zona.points, arrastre, aPx(e)));
  };

  const teclado = (e: KeyboardEvent<SVGCircleElement>, i: number) => {
    if (!zona) return;
    const p = zona.points[i]!;
    const d = e.shiftKey ? PASO_LARGO : PASO;
    const mov: Record<string, Px> = {
      ArrowLeft: [p[0] - d, p[1]],
      ArrowRight: [p[0] + d, p[1]],
      ArrowUp: [p[0], p[1] - d],
      ArrowDown: [p[0], p[1] + d],
    };
    if (mov[e.key]) {
      e.preventDefault();
      onChange(selected, movePoint(zona.points, i, clampPx(mov[e.key]!, width, height)));
    } else if (e.key === "Delete" || e.key === "Backspace") {
      e.preventDefault();
      onChange(selected, removePoint(zona.points, i));
    }
  };

  return (
    <div
      className="relative w-full overflow-hidden rounded-card border border-border bg-sunken select-none"
      style={{ aspectRatio: `${width} / ${height}` }}
      onContextMenu={(e) => e.preventDefault()}
    >
      {imageUrl ? (
        <img
          src={imageUrl}
          alt={tx("detection.zones.imageAlt")}
          draggable={false}
          className="pointer-events-none absolute inset-0 size-full"
        />
      ) : (
        <div
          aria-hidden="true"
          className="absolute inset-0 opacity-60 [background-image:linear-gradient(var(--border)_1px,transparent_1px),linear-gradient(90deg,var(--border)_1px,transparent_1px)] [background-size:10%_12.5%]"
        />
      )}
      <svg
        ref={svg}
        role="group"
        aria-label={tx("detection.zones.canvas", { name: zona?.name || "—" })}
        viewBox={`0 0 ${width} ${height}`}
        className="absolute inset-0 size-full cursor-crosshair touch-none"
        onPointerDown={alPulsar}
        onPointerMove={alMover}
        onPointerUp={() => setArrastre(null)}
        onPointerLeave={() => setArrastre(null)}
      >
        {zones.map((z, zi) =>
          z.points.length > 1 ? (
            <polygon
              key={z.key}
              points={z.points.map((p) => p.join(",")).join(" ")}
              className={
                zi === selected
                  ? "pointer-events-none fill-accent/25 stroke-accent"
                  : "pointer-events-none fill-fg/10 stroke-fg-2"
              }
              strokeWidth={zi === selected ? 2 : 1}
              strokeDasharray={z.active ? undefined : "4 3"}
              vectorEffect="non-scaling-stroke"
            />
          ) : null,
        )}
        {zona?.points.map((p, i) => (
          <circle
            key={i}
            cx={p[0]}
            cy={p[1]}
            r={Math.max(3, width / 64)}
            tabIndex={0}
            role="button"
            aria-label={tx("detection.zones.point", { n: i + 1, name: zona.name || "—", x: p[0], y: p[1] })}
            className="cursor-grab fill-surface stroke-accent outline-none focus-visible:fill-accent active:cursor-grabbing"
            strokeWidth={2}
            vectorEffect="non-scaling-stroke"
            onPointerDown={(e) => {
              e.stopPropagation();
              svg.current?.setPointerCapture(e.pointerId);
              setArrastre(i);
            }}
            onKeyDown={(e) => teclado(e, i)}
          />
        ))}
      </svg>
    </div>
  );
}
