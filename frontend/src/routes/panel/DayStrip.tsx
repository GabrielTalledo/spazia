// Franja del día (elemento memorable de SPEC-004 §2.10): una casilla por hora teñida con el nivel de ocupación y el marcador de «ahora».
// Los rótulos de hora quedan a 4 px del contorno de «ahora» (IUI-F1-15). El color nunca va solo: cada casilla lleva su texto para lectores y su ayuda al pasar el cursor.
import type { OccupancySeries } from "../../api/endpoints";
import { t } from "../../i18n";
import { formatHourOfDay, prefersHour12 } from "../../lib/datetime";

interface Props {
  occupancy: OccupancySeries | undefined;
  low: number | undefined;
  high: number | undefined;
  now: number;
}

type Nivel = "low" | "medium" | "high";
const CLASE: Record<Nivel, string> = { low: "bg-ok", medium: "bg-warn", high: "bg-critical" };

function nivelDe(media: number, low: number, high: number): Nivel {
  return media >= high ? "high" : media >= low ? "medium" : "low";
}

/** Agrupa los puntos por hora del día (0 a 23) con el máximo de la media de cada hora. */
function porHora(occupancy: OccupancySeries): Map<number, number> {
  const horas = new Map<number, number>();
  for (const p of occupancy.points) {
    if (p.mean === null || (p.n_valid ?? 1) === 0) continue;
    const h = new Date(p.ts).getHours();
    horas.set(h, Math.max(horas.get(h) ?? 0, p.mean));
  }
  return horas;
}

/** Rótulo de una hora: en 24 h manda el texto del catálogo («6 h»); en 12 h, el formateador («6 a. m.»). */
const rotulo = (hour: number) =>
  prefersHour12() ? formatHourOfDay(hour, { compact: true }) : t("day.stripHour", { hour });

function celda(hour: number, level: string | null) {
  if (prefersHour12()) return `${rotulo(hour)} · ${level ?? t("panel.noData")}`;
  return level === null ? t("day.stripNoData", { hour }) : t("day.stripCell", { hour, level });
}

export function DayStrip({ occupancy, low, high, now }: Props) {
  if (!occupancy || low === undefined || high === undefined) return null;
  const horas = porHora(occupancy);
  const ahora = new Date(now).getHours();
  return (
    <div className="flex flex-col">
      <p className="mb-1 text-xs text-fg-2">{t("day.strip")}</p>
      <ol className="flex h-(--strip-h) gap-px" aria-label={t("day.strip")}>
        {Array.from({ length: 24 }, (_, h) => {
          const media = horas.get(h);
          const texto = celda(h, media === undefined ? null : t(`occ.level.${nivelDe(media, low, high)}`));
          return (
            <li
              key={h}
              title={texto}
              className={`relative flex-1 rounded-inner ${media === undefined ? "border border-dashed border-nodata" : CLASE[nivelDe(media, low, high)]} ${h === ahora ? "outline-2 outline-offset-1 outline-fg" : ""}`}
            >
              <span className="sr-only">{texto}</span>
              {h === ahora ? <span className="sr-only">{t("day.stripNow")}</span> : null}
            </li>
          );
        })}
      </ol>
      <div aria-hidden="true" className="num relative mt-1 h-4 text-xs text-fg-3">
        {[0, 6, 12, 18].map((h) => (
          <span key={h} className="absolute" style={{ left: `${(h / 24) * 100}%` }}>
            {rotulo(h)}
          </span>
        ))}
      </div>
    </div>
  );
}
