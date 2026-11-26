// Lienzo del mapa (ADR-0012, D-15, FE-50, FE-104): Web Mercator propio con base ráster opcional y respaldo plano,
// polígonos teñidos por tramo con su texto visible, nodo y edición por puntero y teclado. Sin dependencias: va en un fragmento diferido.
import { Minus, Plus, Radio, Scan } from "lucide-react";
import { useEffect, useMemo, useRef, useState, type KeyboardEvent, type PointerEvent } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import {
  centroid,
  fitZoom,
  insertAfter,
  moveVertex,
  nudge,
  project,
  removeVertex,
  unproject,
  type LonLat,
} from "./geo";
import { shouldFallback, tileTemplate, tileUrl } from "./tiles";

/** Las teselas son fondo decorativo: texto alternativo vacío (WCAG 1.1.1); el mapa ya lleva su rótulo. */
const SIN_TEXTO = "";
export interface Shape {
  id: string;
  ring: LonLat[];
  stroke: string;
  fill: string | null;
  label: string;
  selected?: boolean;
}

interface Props {
  shapes: Shape[];
  fitTo: LonLat[];
  ariaLabel: string;
  node?: { pos: LonLat; label: string; online?: boolean } | null;
  edit?: { ring: LonLat[]; onChange: (r: LonLat[]) => void } | null;
  nodeEdit?: { onChange: (p: LonLat) => void } | null;
  onShape?: (id: string) => void;
  compact?: boolean;
  className?: string;
}

function useSize() {
  const ref = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState({ w: 0, h: 0 });
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const ro = new ResizeObserver(([e]) => setSize({ w: e.contentRect.width, h: e.contentRect.height }));
    ro.observe(el);
    return () => ro.disconnect();
  }, []);
  return { ref, ...size };
}

/** Teselas visibles a zoom entero, escaladas al zoom fraccionario. */
function Tiles({
  z,
  cx,
  cy,
  w,
  h,
  onFail,
}: {
  z: number;
  cx: number;
  cy: number;
  w: number;
  h: number;
  onFail: () => void;
}) {
  const plantilla = tileTemplate();
  const cuenta = useRef({ errors: 0, loaded: 0 });
  if (!plantilla) return null;
  const zi = Math.max(0, Math.min(19, Math.round(z)));
  const escala = 2 ** (z - zi);
  const lado = 256 * escala;
  const [ox, oy] = [cx - w / 2, cy - h / 2];
  const [x0, y0] = [Math.floor(ox / lado), Math.floor(oy / lado)];
  const [x1, y1] = [Math.floor((ox + w) / lado), Math.floor((oy + h) / lado)];
  const teselas = [];
  for (let x = x0; x <= x1; x++)
    for (let y = Math.max(0, y0); y <= Math.min(2 ** zi - 1, y1); y++) teselas.push([x, y]);
  return (
    <div aria-hidden="true" className="absolute inset-0 overflow-hidden">
      {teselas.map(([x, y]) => (
        <img
          key={`${zi}/${x}/${y}`}
          alt={SIN_TEXTO}
          src={tileUrl(plantilla, zi, x, y)}
          width={lado}
          height={lado}
          draggable={false}
          onLoad={() => cuenta.current.loaded++}
          onError={() => {
            cuenta.current.errors++;
            if (shouldFallback(cuenta.current)) onFail();
          }}
          className="absolute max-w-none select-none"
          style={{ left: x * lado - ox, top: y * lado - oy, width: lado, height: lado }}
        />
      ))}
    </div>
  );
}

const HANDLE =
  "absolute grid size-6 -translate-x-1/2 -translate-y-1/2 place-items-center rounded-full border-2 bg-surface text-fg shadow-overlay transition-transform duration-(--dur-fast) ease-spazia hover:scale-110 focus-visible:scale-110 motion-reduce:transition-none touch-none";

export function MapCanvas({ shapes, fitTo, ariaLabel, node, edit, nodeEdit, onShape, compact, className }: Props) {
  const { ref, w, h } = useSize();
  const [zoomDelta, setZoomDelta] = useState(0);
  const [pan, setPan] = useState<[number, number]>([0, 0]);
  const [raster, setRaster] = useState(true);
  const arrastre = useRef<{ kind: "vertex" | "node" | "pan"; index: number; x: number; y: number } | null>(null);

  const clave = fitTo.map((p) => p.join(",")).join(";");
  const base = useMemo(() => {
    const pts = fitTo.length ? fitTo : [[-77.03, -12.05] as LonLat];
    const z0 = fitTo.length ? fitZoom(pts, w || 400, h || 300, compact ? 16 : 40) : 15;
    const proy = pts.map((p) => project(p, 0));
    const xs = proy.map((p) => p[0]);
    const ys = proy.map((p) => p[1]);
    return { z0, c0: [(Math.min(...xs) + Math.max(...xs)) / 2, (Math.min(...ys) + Math.max(...ys)) / 2] as const };
    // La vista se reencuadra solo si cambia el conjunto a encuadrar o el tamaño, no durante la edición.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [clave, w, h, compact]);

  const z = Math.max(2, Math.min(21, base.z0 + zoomDelta));
  const k = 2 ** z;
  const cx = base.c0[0] * k - pan[0];
  const cy = base.c0[1] * k - pan[1];
  const aPantalla = (p: LonLat): [number, number] => {
    const [x, y] = project(p, z);
    return [x - cx + w / 2, y - cy + h / 2];
  };
  const aMapa = (sx: number, sy: number): LonLat => unproject([sx + cx - w / 2, sy + cy - h / 2], z);

  const local = (e: PointerEvent) => {
    const r = ref.current?.getBoundingClientRect();
    return r ? [e.clientX - r.left, e.clientY - r.top] : [0, 0];
  };
  const empezar = (e: PointerEvent<HTMLElement>, kind: "vertex" | "node" | "pan", index = -1) => {
    if (e.button !== 0) return;
    e.stopPropagation();
    e.currentTarget.setPointerCapture(e.pointerId);
    arrastre.current = { kind, index, x: e.clientX, y: e.clientY };
  };
  const mover = (e: PointerEvent<HTMLElement>) => {
    const a = arrastre.current;
    if (!a) return;
    if (a.kind === "pan") {
      setPan(([px, py]) => [px + e.clientX - a.x, py + e.clientY - a.y]);
      arrastre.current = { ...a, x: e.clientX, y: e.clientY };
      return;
    }
    const [sx, sy] = local(e);
    if (a.kind === "vertex" && edit) edit.onChange(moveVertex(edit.ring, a.index, aMapa(sx, sy)));
    if (a.kind === "node" && nodeEdit) nodeEdit.onChange(aMapa(sx, sy));
  };
  const soltar = () => (arrastre.current = null);

  const teclaPunto = (e: KeyboardEvent, p: LonLat, aplicar: (q: LonLat) => void) => {
    const paso = e.shiftKey ? 5 : 1;
    const d: Record<string, [number, number]> = {
      ArrowUp: [paso, 0],
      ArrowDown: [-paso, 0],
      ArrowLeft: [0, -paso],
      ArrowRight: [0, paso],
    };
    if (!d[e.key]) return false;
    e.preventDefault();
    aplicar(nudge(p, d[e.key][0], d[e.key][1]));
    return true;
  };

  const ruta = (ring: LonLat[]) =>
    ring.length
      ? `M${ring
          .map((p) =>
            aPantalla(p)
              .map((n) => n.toFixed(1))
              .join(" "),
          )
          .join("L")}Z`
      : "";

  const listo = w > 0 && h > 0;
  return (
    <div
      ref={ref}
      role="group"
      aria-label={ariaLabel}
      className={cn("relative min-h-0 overflow-hidden rounded-inner border border-border bg-bg select-none", className)}
      onPointerDown={(e) => empezar(e, "pan")}
      onPointerMove={mover}
      onPointerUp={soltar}
      onPointerCancel={soltar}
    >
      {listo && raster ? <Tiles z={z} cx={cx} cy={cy} w={w} h={h} onFail={() => setRaster(false)} /> : null}
      {listo && (!tileTemplate() || !raster) ? (
        <svg aria-hidden="true" className="absolute inset-0 size-full">
          <defs>
            <pattern id="map-plain" width="24" height="24" patternUnits="userSpaceOnUse">
              <path d="M24 0H0V24" fill="none" stroke="var(--grid)" strokeWidth="1" />
            </pattern>
          </defs>
          <rect width="100%" height="100%" fill="url(#map-plain)" />
        </svg>
      ) : null}
      {listo ? (
        <svg aria-hidden="true" className="absolute inset-0 size-full">
          {shapes.map((s) => (
            <path
              key={s.id}
              d={ruta(edit && s.selected ? edit.ring : s.ring)}
              fill={s.fill ?? "var(--nodata-bg)"}
              fillOpacity={s.fill ? 0.45 : 0.6}
              stroke={s.stroke}
              strokeWidth={s.selected ? 2.5 : 1.5}
              strokeDasharray={s.fill ? undefined : "4 3"}
              className={onShape ? "cursor-pointer" : undefined}
              onPointerDown={onShape ? (e) => e.stopPropagation() : undefined}
              onClick={onShape ? () => onShape(s.id) : undefined}
            />
          ))}
        </svg>
      ) : null}
      {listo
        ? shapes
            .filter((s) => s.label && !(edit && s.selected))
            .map((s) => {
              const c = centroid(s.ring);
              if (!c) return null;
              const [x, y] = aPantalla(c);
              return (
                <span
                  key={s.id}
                  className="pointer-events-none absolute max-w-48 -translate-x-1/2 -translate-y-1/2 truncate rounded-chip border border-border bg-surface/95 px-2 py-0.5 text-xs font-medium text-fg shadow-overlay"
                  style={{ left: x, top: y }}
                >
                  {s.label}
                </span>
              );
            })
        : null}
      {listo && node && !nodeEdit ? (
        <span
          className="pointer-events-none absolute grid size-6 -translate-x-1/2 -translate-y-1/2 place-items-center rounded-full border-2 border-accent bg-surface text-accent"
          style={{ left: aPantalla(node.pos)[0], top: aPantalla(node.pos)[1] + (shapes.length ? 18 : 0) }}
          title={node.label}
        >
          <Radio size={12} aria-hidden="true" />
          <span className="sr-only">{node.label}</span>
        </span>
      ) : null}
      {listo && edit
        ? edit.ring.map((p, i) => {
            const [x, y] = aPantalla(p);
            const [nx, ny] = aPantalla(edit.ring[(i + 1) % edit.ring.length]);
            return (
              <span key={i} className="contents">
                <button
                  type="button"
                  aria-label={t("map.edit.vertex", { n: i + 1, total: edit.ring.length })}
                  className={cn(HANDLE, "border-accent")}
                  style={{ left: x, top: y }}
                  onPointerDown={(e) => empezar(e, "vertex", i)}
                  onKeyDown={(e) => {
                    if (teclaPunto(e, p, (q) => edit.onChange(moveVertex(edit.ring, i, q)))) return;
                    if (e.key === "Delete" || e.key === "Backspace") edit.onChange(removeVertex(edit.ring, i));
                    if (e.key === "+" || e.key === "Insert") edit.onChange(insertAfter(edit.ring, i));
                  }}
                >
                  <span aria-hidden="true" className="num text-[0.625rem] font-semibold">
                    {i + 1}
                  </span>
                </button>
                <button
                  type="button"
                  aria-label={t("map.edit.addBetween", { a: i + 1, b: ((i + 1) % edit.ring.length) + 1 })}
                  className={cn(
                    HANDLE,
                    "border-border-strong text-fg-2 opacity-70 hover:opacity-100 focus-visible:opacity-100",
                  )}
                  style={{ left: (x + nx) / 2, top: (y + ny) / 2 }}
                  onPointerDown={(e) => e.stopPropagation()}
                  onClick={() => edit.onChange(insertAfter(edit.ring, i))}
                >
                  <Plus size={12} aria-hidden="true" />
                </button>
              </span>
            );
          })
        : null}
      {listo && node && nodeEdit ? (
        <button
          type="button"
          aria-label={t("map.node.handle")}
          className={cn(HANDLE, "size-8 border-accent text-accent")}
          style={{ left: aPantalla(node.pos)[0], top: aPantalla(node.pos)[1] }}
          onPointerDown={(e) => empezar(e, "node")}
          onKeyDown={(e) => teclaPunto(e, node.pos, nodeEdit.onChange)}
        >
          <Radio size={14} aria-hidden="true" />
        </button>
      ) : null}
      {compact ? null : (
        <div
          className="absolute top-2 right-2 flex flex-col overflow-hidden rounded-control border border-border bg-surface shadow-overlay"
          onPointerDown={(e) => e.stopPropagation()}
        >
          {[
            { icon: Plus, label: t("map.zoomIn"), run: () => setZoomDelta((d) => d + 1) },
            { icon: Minus, label: t("map.zoomOut"), run: () => setZoomDelta((d) => d - 1) },
            {
              icon: Scan,
              label: t("map.zoomFit"),
              run: () => {
                setZoomDelta(0);
                setPan([0, 0]);
              },
            },
          ].map(({ icon: Icono, label, run }) => (
            <button
              key={label}
              type="button"
              aria-label={label}
              title={label}
              onClick={run}
              className="grid size-8 place-items-center text-fg-2 hover:bg-hover hover:text-fg"
            >
              <Icono size={14} aria-hidden="true" />
            </button>
          ))}
        </div>
      )}
      {!raster ? (
        <p role="status" className="absolute bottom-2 left-2 rounded-chip bg-surface/95 px-2 py-0.5 text-xs text-fg-2">
          {t("map.tilesFallback")}
        </p>
      ) : null}
    </div>
  );
}
