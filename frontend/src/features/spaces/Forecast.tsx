// Pronóstico por horas y alerta de lluvia de un espacio (CAMBIO-019). Sin pronóstico activo o disponible no muestra nada.
import { useQuery } from "@tanstack/react-query";
import { CloudRain } from "lucide-react";
import { t } from "../../i18n";
import { formatClock } from "../../lib/datetime";
import { useNow } from "../../routes/panel/hooks/useNow";
import { nextHours, skyOf } from "./weather";
import { getWeather, weatherKey, type SpaceWeather } from "./weatherApi";

function useWeather(spaceId: string): SpaceWeather | null {
  const q = useQuery({
    queryKey: weatherKey(spaceId),
    queryFn: ({ signal }) => getWeather(spaceId, { signal }),
    staleTime: 10 * 60_000,
    retry: false,
  });
  return q.data?.available && q.data.hours?.length ? q.data : null;
}

export function RainNotice({ spaceId, timezone }: { spaceId: string; timezone?: string }) {
  const alerta = useWeather(spaceId)?.rain_alert;
  if (!alerta) return null;
  return (
    <p role="status" className="flex items-center gap-2 rounded-card bg-warn-bg px-3 py-2 text-sm text-warn-fg">
      <CloudRain size={16} aria-hidden="true" className="shrink-0" />
      {t("weather.rainAlert", {
        time: formatClock(alerta.at, { tz: timezone }),
        percent: alerta.probability_percent,
      })}
    </p>
  );
}

const valor = (n: number | null, unidad: string) => (n === null ? "—" : `${Math.round(n)}${unidad}`);

/** `alert`: falso cuando la vista ya muestra la alerta de lluvia en otro lugar. */
export function ForecastCard({ spaceId, timezone, alert }: { spaceId: string; timezone?: string; alert: boolean }) {
  const clima = useWeather(spaceId);
  const ahora = useNow();
  if (!clima) return null;
  const horas = nextHours(clima.hours, ahora);
  if (!horas.length) return null;
  const grados = ` ${t(`weather.unit.${clima.temperature_unit}`)}`;
  const viento = ` ${t(`weather.unit.${clima.wind_unit}`)}`;
  return (
    <div className="flex flex-col gap-2">
      {alert ? <RainNotice spaceId={spaceId} timezone={timezone} /> : null}
      <div className="overflow-x-auto">
        <table className="w-full text-xs">
          <caption className="pb-1 text-left text-sm font-semibold text-fg">{t("weather.title")}</caption>
          <thead className="text-left text-fg-2">
            <tr>
              <th scope="col" className="py-1 pr-2 font-medium">
                {t("weather.col.hour")}
              </th>
              <th scope="col" className="py-1 pr-2 font-medium">
                {t("weather.col.sky")}
              </th>
              {clima.show_temperature ? (
                <th scope="col" className="py-1 pr-2 font-medium">
                  {t("weather.col.temperatureShort")}
                </th>
              ) : null}
              {clima.show_rain ? (
                <th scope="col" className="py-1 pr-2 font-medium">
                  {t("weather.col.rain")}
                </th>
              ) : null}
              {clima.show_wind ? (
                <th scope="col" className="py-1 font-medium">
                  {t("weather.col.wind")}
                </th>
              ) : null}
            </tr>
          </thead>
          <tbody className="divide-y divide-border">
            {horas.map((h) => {
              const cielo = skyOf(h.weather_code);
              return (
                <tr key={h.at}>
                  <th scope="row" className="num py-1 pr-2 text-left font-medium whitespace-nowrap text-fg">
                    {formatClock(h.at, { tz: timezone })}
                  </th>
                  <td className="py-1 pr-2 text-fg-2">{cielo ? t(cielo) : "—"}</td>
                  {clima.show_temperature ? (
                    <td className="num py-1 pr-2 whitespace-nowrap text-fg">{valor(h.temperature, grados)}</td>
                  ) : null}
                  {clima.show_rain ? (
                    <td className="num py-1 pr-2 whitespace-nowrap text-fg">
                      {valor(h.rain_probability_percent, " %")}
                    </td>
                  ) : null}
                  {clima.show_wind ? (
                    <td className="num py-1 whitespace-nowrap text-fg">{valor(h.wind_speed, viento)}</td>
                  ) : null}
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
      {clima.attribution ? <p className="text-xs text-fg-2">{clima.attribution}</p> : null}
    </div>
  );
}
