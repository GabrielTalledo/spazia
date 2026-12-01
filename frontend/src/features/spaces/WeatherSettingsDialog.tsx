// Ajustes del pronóstico de un espacio (CAMBIO-019): cubierta, activación, variables, umbral de lluvia, unidades y, solo si el
// espacio no tiene contorno, su ubicación. Al elegir la cubierta se propone la activación (abiertos y semicerrados, sí).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { Checkbox } from "../../components/ui/Checkbox";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "../../components/ui/Dialog";
import { Field } from "../../components/ui/Field";
import { Skeleton } from "../../components/ui/Skeleton";
import { Switch } from "../../components/ui/Switch";
import { t } from "../../i18n";
import { ringOf } from "../map/geo";
import type { Space } from "./api";
import { NativeSelect } from "./NativeSelect";
import {
  getWeatherSettings,
  putWeatherSettings,
  weatherKey,
  weatherSettingsKey,
  type WeatherSettings,
} from "./weatherApi";

const ENCLOSURES = ["open", "semi_open", "closed"] as const;
const VARIABLES = [
  ["show_rain", "weather.col.rain"],
  ["show_temperature", "weather.col.temperature"],
  ["show_wind", "weather.col.wind"],
] as const;
const INPUT =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2.5 text-base text-fg aria-invalid:border-critical";

export function WeatherSettingsDialog({ space, onClose }: { space: Space; onClose: (msg?: string) => void }) {
  const ajustes = useQuery({
    queryKey: weatherSettingsKey(space.space_id),
    queryFn: ({ signal }) => getWeatherSettings(space.space_id, { signal }),
    staleTime: 0,
    gcTime: 0,
  });
  return (
    <Dialog open onOpenChange={(abierto) => !abierto && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("weather.settings.title", { name: space.name })}</DialogTitle>
          <DialogDescription>{t("weather.settings.hint")}</DialogDescription>
        </DialogHeader>
        {ajustes.data ? (
          <SettingsForm space={space} initial={ajustes.data} onClose={onClose} />
        ) : ajustes.isError ? (
          <p role="alert" className="text-sm text-critical-fg">
            {t("state.errorHint")}
          </p>
        ) : (
          <Skeleton className="h-40" />
        )}
      </DialogContent>
    </Dialog>
  );
}

function SettingsForm({
  space,
  initial,
  onClose,
}: {
  space: Space;
  initial: WeatherSettings;
  onClose: (msg?: string) => void;
}) {
  const qc = useQueryClient();
  const sinContorno = ringOf(space.boundary_geojson).length < 3;
  const [f, setF] = useState(initial);
  const [umbral, setUmbral] = useState(String(initial.rain_threshold_percent ?? 50));
  const [lat, setLat] = useState(initial.latitude?.toString() ?? "");
  const [lon, setLon] = useState(initial.longitude?.toString() ?? "");
  const cambiar = (parte: Partial<WeatherSettings>) => setF((a) => ({ ...a, ...parte }));
  const guardar = useMutation({
    mutationFn: (body: WeatherSettings) => putWeatherSettings(space.space_id, body),
    onSuccess: async () => {
      await qc.invalidateQueries({ queryKey: weatherKey(space.space_id) });
      onClose(t("weather.settings.saved"));
    },
  });
  const enviar = (e: FormEvent) => {
    e.preventDefault();
    guardar.mutate({
      enclosure: f.enclosure,
      enabled: f.enabled,
      show_rain: f.show_rain,
      show_temperature: f.show_temperature,
      show_wind: f.show_wind,
      temperature_unit: f.temperature_unit,
      wind_unit: f.wind_unit,
      rain_threshold_percent: Number(umbral),
      latitude: lat.trim() ? Number(lat) : null,
      longitude: lon.trim() ? Number(lon) : null,
    });
  };
  return (
    <form onSubmit={enviar} className="flex flex-col gap-3">
      <Field id="weather-enclosure" label={t("weather.settings.enclosure")}>
        <NativeSelect
          id="weather-enclosure"
          value={f.enclosure ?? ""}
          onChange={(e) => {
            const enclosure = ENCLOSURES.find((x) => x === e.target.value) ?? null;
            cambiar({ enclosure, enabled: enclosure === "open" || enclosure === "semi_open" });
          }}
        >
          <option value="">{t("weather.enclosure.unset")}</option>
          {ENCLOSURES.map((x) => (
            <option key={x} value={x}>
              {t(`weather.enclosure.${x === "semi_open" ? "partial" : x}`)}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <label className="flex items-center gap-2 text-sm font-medium text-fg">
        <Switch checked={f.enabled ?? false} onCheckedChange={(enabled) => cambiar({ enabled })} />
        {t("weather.settings.enabled")}
      </label>
      {f.enabled ? (
        <>
          <fieldset className="flex flex-wrap gap-x-4 gap-y-2">
            <legend className="mb-1 text-sm font-medium text-fg">{t("weather.settings.variables")}</legend>
            {VARIABLES.map(([campo, texto]) => (
              <label key={campo} className="flex items-center gap-2 text-sm text-fg">
                <Checkbox checked={f[campo] ?? true} onCheckedChange={(v) => cambiar({ [campo]: v === true })} />
                {t(texto)}
              </label>
            ))}
          </fieldset>
          <div className="grid gap-3 sm:grid-cols-3">
            <Field id="weather-threshold" label={t("weather.settings.threshold")}>
              <input
                id="weather-threshold"
                type="number"
                required
                min={10}
                max={100}
                value={umbral}
                onChange={(e) => setUmbral(e.target.value)}
                className={INPUT}
              />
            </Field>
            <Field id="weather-temperature" label={t("weather.col.temperature")}>
              <NativeSelect
                id="weather-temperature"
                value={f.temperature_unit ?? "celsius"}
                onChange={(e) => cambiar({ temperature_unit: e.target.value as "celsius" | "fahrenheit" })}
              >
                <option value="celsius">{t("weather.unit.celsius")}</option>
                <option value="fahrenheit">{t("weather.unit.fahrenheit")}</option>
              </NativeSelect>
            </Field>
            <Field id="weather-wind" label={t("weather.col.wind")}>
              <NativeSelect
                id="weather-wind"
                value={f.wind_unit ?? "kmh"}
                onChange={(e) => cambiar({ wind_unit: e.target.value as "kmh" | "ms" })}
              >
                <option value="kmh">{t("weather.unit.kmh")}</option>
                <option value="ms">{t("weather.unit.ms")}</option>
              </NativeSelect>
            </Field>
          </div>
          {sinContorno ? (
            <div className="grid gap-3 sm:grid-cols-2">
              <Field id="weather-lat" label={t("weather.settings.latitude")} hint={t("weather.settings.locationHint")}>
                <input
                  id="weather-lat"
                  type="number"
                  step="any"
                  min={-90}
                  max={90}
                  value={lat}
                  onChange={(e) => setLat(e.target.value)}
                  aria-describedby="weather-lat-hint"
                  className={INPUT}
                />
              </Field>
              <Field id="weather-lon" label={t("weather.settings.longitude")}>
                <input
                  id="weather-lon"
                  type="number"
                  step="any"
                  min={-180}
                  max={180}
                  value={lon}
                  onChange={(e) => setLon(e.target.value)}
                  className={INPUT}
                />
              </Field>
            </div>
          ) : null}
        </>
      ) : null}
      {guardar.isError ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t("weather.settings.error")}
        </p>
      ) : null}
      <DialogFooter>
        <Button type="button" variant="outline" onClick={() => onClose()}>
          {t("spaces.form.cancel")}
        </Button>
        <Button type="submit" disabled={guardar.isPending}>
          {t("spaces.form.save")}
        </Button>
      </DialogFooter>
    </form>
  );
}
