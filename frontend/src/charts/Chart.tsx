// Gráfico de líneas con uPlot (ADR-0008, R11): se carga por import() diferido, lee los tokens con getComputedStyle,
// se repinta al cambiar las preferencias y deja los huecos como huecos (INV-03). Envoltorio único: sustituible.
// Bandas de referencia de fondo y al menos 3 marcas en el eje Y (IUI-F1-06).
import { useEffect, useRef, useState } from "react";
import type uPlot from "uplot";
import { usePrefs } from "../theme/usePrefs";
import { timeAxisValues, ySplits } from "./axes";

export interface ChartSeries {
  label: string;
  values: (number | null)[];
  /** Token de color de serie, p. ej. `--series-1`. */
  token: string;
}

interface Props {
  /** Segundos desde 1970, ascendentes. */
  times: number[];
  series: ChartSeries[];
  /** Alto mínimo en px; el gráfico llena el alto que le dé su contenedor. */
  height: number;
  /** Texto para lectores de pantalla: el gráfico es un lienzo. */
  ariaLabel: string;
  formatValue: (valor: number) => string;
  formatTime: (segundos: number) => string;
  /** Línea de pasos para conteos. */
  step?: boolean;
  /** Tramos de nivel de fondo; `color` es `var(--token)`. Su texto va en la leyenda del módulo. */
  bands?: ChartBand[];
  /** Valores que el eje Y debe abarcar siempre (p. ej. el mínimo y el máximo del resumen). */
  include?: readonly number[];
  /** Grupo de gráficos con el mismo eje de tiempo: la marca se repite en todos. */
  syncKey?: string;
  /** Texto para el instante marcado sin dato (solo en grupo). */
  noData?: string;
}

export interface ChartBand {
  from?: number;
  to?: number;
  color: string;
}

const token = (nombre: string) => getComputedStyle(document.documentElement).getPropertyValue(nombre).trim();

export default function Chart({
  times,
  series,
  height,
  ariaLabel,
  formatValue,
  formatTime,
  step = false,
  bands,
  include,
  syncKey,
  noData = "",
}: Props) {
  const caja = useRef<HTMLDivElement>(null);
  const grafico = useRef<uPlot | null>(null);
  const [lectura, setLectura] = useState("");
  const prefs = usePrefs();
  // Clave estable de los valores a incluir: un arreglo nuevo con las mismas cifras no repinta el gráfico.
  const incluir = include?.filter(Number.isFinite).join(",") ?? "";
  const formatos = useRef({ formatValue, formatTime });
  useEffect(() => {
    formatos.current = { formatValue, formatTime };
  });

  useEffect(() => {
    const nodo = caja.current;
    if (!nodo) return;
    let vivo = true;
    let observador: ResizeObserver | undefined;
    void Promise.all([import("uplot"), import("uplot/dist/uPlot.min.css")]).then(([modulo]) => {
      if (!vivo) return;
      const U = modulo.default;
      const rejilla = { stroke: token("--grid"), width: 1 };
      const eje = { stroke: token("--fg-3"), grid: rejilla, ticks: { stroke: token("--grid"), width: 1 }, size: 36 };
      const opciones: uPlot.Options = {
        width: Math.max(nodo.clientWidth, 50),
        height: Math.max(nodo.clientHeight, height),
        legend: { show: false },
        cursor: {
          drag: { x: false, y: false },
          points: { size: 6 },
          ...(syncKey ? { sync: { key: syncKey } } : {}),
        },
        scales: {
          x: { time: true },
          // El dominio abarca los datos y los valores pedidos (mín y máx del resumen), con un margen del 5 %.
          y: {
            range: (_u, dmin, dmax) => {
              const extra = incluir ? incluir.split(",").map(Number) : [];
              const lo = Math.min(...[dmin, ...extra].filter(Number.isFinite));
              const hi = Math.max(...[dmax, ...extra].filter(Number.isFinite));
              if (!Number.isFinite(lo) || !Number.isFinite(hi)) return [0, 1];
              const pad = (hi - lo || Math.abs(hi) || 1) * 0.05;
              return [lo - pad, hi + pad];
            },
          },
        },
        axes: [
          { ...eje, size: 28, space: 80, values: timeAxisValues },
          { ...eje, size: 44, splits: (_u, _i, min, max) => ySplits(min, max) },
        ],
        series: [
          {},
          ...series.map((s) => ({
            label: s.label,
            stroke: token(s.token),
            width: 1.5,
            spanGaps: false,
            paths: step ? U.paths.stepped?.({ align: 1 }) : undefined,
            // Con pocas lecturas una línea entre huecos no se ve: se marcan los puntos (CAMBIO-017).
            points: { show: s.values.filter((v) => typeof v === "number").length < 8, size: 5, fill: token(s.token) },
          })),
        ],
        hooks: {
          drawClear: [
            (u) => {
              if (!bands?.length) return;
              const { ctx, bbox } = u;
              ctx.save();
              ctx.globalAlpha = 0.12;
              for (const b of bands) {
                const y0 = b.to === undefined ? bbox.top : Math.max(bbox.top, u.valToPos(b.to, "y", true));
                const y1 =
                  b.from === undefined
                    ? bbox.top + bbox.height
                    : Math.min(bbox.top + bbox.height, u.valToPos(b.from, "y", true));
                if (y1 <= y0) continue;
                ctx.fillStyle = token(b.color.replace(/^var\((.*)\)$/, "$1"));
                ctx.fillRect(bbox.left, y0, bbox.width, y1 - y0);
              }
              ctx.restore();
            },
          ],
          setCursor: [
            (u) => {
              const i = u.cursor.idx;
              if (typeof i !== "number") return setLectura("");
              const partes = series.map((s) => {
                const v = s.values[i];
                return typeof v === "number" ? formatos.current.formatValue(v) : null;
              });
              const texto = partes.filter(Boolean).join(" · ");
              setLectura(`${formatos.current.formatTime(times[i])} · ${texto || noData}`);
            },
          ],
        },
      };
      const u = new U(opciones, [times, ...series.map((s) => s.values)] as uPlot.AlignedData, nodo);
      grafico.current = u;
      observador = new ResizeObserver(() =>
        u.setSize({ width: Math.max(nodo.clientWidth, 50), height: Math.max(nodo.clientHeight, height) }),
      );
      observador.observe(nodo);
    });
    return () => {
      vivo = false;
      observador?.disconnect();
      grafico.current?.destroy();
      grafico.current = null;
    };
    // `prefs` fuerza el repintado con los tokens nuevos (modo, acento, densidad).
  }, [times, series, height, step, prefs, bands, incluir, syncKey, noData]);

  /** Coloca o quita el cursor desde el teclado y lo publica a los gráficos del grupo. */
  const mover = (u: uPlot, left: number) =>
    (u.setCursor as (o: { left: number; top: number }, fire: boolean, publish: boolean) => void)(
      { left, top: left < 0 ? -10 : 10 },
      true,
      Boolean(syncKey),
    );
  const limpiar = () => {
    if (syncKey && grafico.current) mover(grafico.current, -10);
  };

  /** Flechas: mueven el cursor punto a punto, como alternativa al puntero. */
  const alTeclear = (e: React.KeyboardEvent) => {
    const u = grafico.current;
    if (e.key === "Escape") return limpiar();
    if (!u || (e.key !== "ArrowLeft" && e.key !== "ArrowRight")) return;
    e.preventDefault();
    const actual = u.cursor.idx ?? (e.key === "ArrowRight" ? -1 : times.length);
    const i = Math.min(times.length - 1, Math.max(0, actual + (e.key === "ArrowRight" ? 1 : -1)));
    mover(u, u.valToPos(times[i], "x"));
  };

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div
        role="img"
        aria-label={ariaLabel}
        tabIndex={0}
        onKeyDown={alTeclear}
        onBlur={limpiar}
        style={{ minHeight: height }}
        className="relative w-full flex-1 rounded-inner"
      >
        <div ref={caja} className="absolute inset-0" />
      </div>
      <p className="num h-5 truncate text-xs text-fg-2" aria-hidden="true">
        {lectura}
      </p>
    </div>
  );
}
