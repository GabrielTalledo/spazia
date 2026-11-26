// Gráfico de líneas con uPlot (ADR-0008, R11): se carga por import() diferido, lee los tokens con getComputedStyle,
// se repinta al cambiar las preferencias y deja los huecos como huecos (INV-03). Envoltorio único: sustituible.
import { useEffect, useRef, useState } from "react";
import type uPlot from "uplot";
import { usePrefs } from "../theme/usePrefs";
import { timeAxisValues } from "./axes";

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
}

const token = (nombre: string) => getComputedStyle(document.documentElement).getPropertyValue(nombre).trim();

export default function Chart({ times, series, height, ariaLabel, formatValue, formatTime, step = false }: Props) {
  const caja = useRef<HTMLDivElement>(null);
  const grafico = useRef<uPlot | null>(null);
  const [lectura, setLectura] = useState("");
  const prefs = usePrefs();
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
        cursor: { drag: { x: false, y: false }, points: { size: 6 } },
        scales: { x: { time: true } },
        axes: [
          { ...eje, size: 28, values: timeAxisValues },
          { ...eje, size: 44 },
        ],
        series: [
          {},
          ...series.map((s) => ({
            label: s.label,
            stroke: token(s.token),
            width: 1.5,
            spanGaps: false,
            paths: step ? U.paths.stepped?.({ align: 1 }) : undefined,
            points: { show: false },
          })),
        ],
        hooks: {
          setCursor: [
            (u) => {
              const i = u.cursor.idx;
              if (typeof i !== "number") return setLectura("");
              const partes = series.map((s) => {
                const v = s.values[i];
                return typeof v === "number" ? formatos.current.formatValue(v) : null;
              });
              const texto = partes.filter(Boolean).join(" · ");
              setLectura(`${formatos.current.formatTime(times[i])} · ${texto || ""}`);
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
  }, [times, series, height, step, prefs]);

  /** Flechas: mueven el cursor punto a punto, como alternativa al puntero. */
  const alTeclear = (e: React.KeyboardEvent) => {
    const u = grafico.current;
    if (!u || (e.key !== "ArrowLeft" && e.key !== "ArrowRight")) return;
    e.preventDefault();
    const actual = u.cursor.idx ?? (e.key === "ArrowRight" ? -1 : times.length);
    const i = Math.min(times.length - 1, Math.max(0, actual + (e.key === "ArrowRight" ? 1 : -1)));
    u.setCursor({ left: u.valToPos(times[i], "x"), top: 10 });
  };

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      <div
        role="img"
        aria-label={ariaLabel}
        tabIndex={0}
        onKeyDown={alTeclear}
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
