// Rangos de una capa (FE-50, SD-02) y zonas de conteo (FE-104): límites crecientes y contiguos, la ocupación en % del aforo.
// Sin equivalente en el MVP para los rangos: sigue el patrón de ToolPanel y los campos numéricos del formulario de espacios.
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { WriteError } from "../spaces/api";
import { resetMapLayer, setMapLayer, type Zone } from "./api";
import { mapKeys } from "./hooks";
import { layerName, levelName } from "./LayerControls";
import { bandsFromCuts, bandsProblem, cutsOf, levelFill, type LayerId, type MapLayer } from "./layers";
import { Feedback, ToolPanel } from "./EditTools";

const escala = (layer: LayerId) => (layer === "occupancy" ? 100 : 1);

export function BandsTool({ spaceId, data, onDone }: { spaceId: string; data: MapLayer; onDone: () => void }) {
  const qc = useQueryClient();
  const k = escala(data.layer);
  const niveles = data.bands.map((b) => b.level);
  const [cortes, setCortes] = useState(() => cutsOf(data.bands).map((c) => String(+(c * k).toFixed(2))));
  const [estado, setEstado] = useState<{ ok?: string; error?: string }>({});
  const bandas = bandsFromCuts(
    niveles,
    cortes.map((c) => Number(c.replace(",", ".")) / k),
  );
  const desordenado = bandas.some((b) => b.from !== undefined && b.to !== undefined && b.to <= b.from);
  const problema = cortes.some((c) => c.trim() === "" || !Number.isFinite(Number(c.replace(",", "."))))
    ? "order"
    : desordenado
      ? "order"
      : bandsProblem(bandas);
  const listo = async (ok: string) => {
    setEstado({ ok });
    await qc.invalidateQueries({ queryKey: mapKeys.layers(spaceId) });
  };
  const fallo = (e: unknown) =>
    setEstado({ error: e instanceof WriteError && e.status === 409 ? t("map.bands.conflict") : t("map.edit.failed") });
  const guardar = useMutation({
    mutationFn: () => setMapLayer(spaceId, data.layer, bandas, data.version),
    onSuccess: () => listo(t("map.bands.saved")),
    onError: fallo,
  });
  const restablecer = useMutation({
    mutationFn: () => resetMapLayer(spaceId, data.layer),
    onSuccess: () => listo(t("map.bands.resetDone")),
    onError: fallo,
  });
  const unidad = data.layer === "occupancy" ? "%" : data.unit;
  return (
    <ToolPanel title={t("map.bands.title", { layer: layerName(data.layer) })} help={t("map.bands.help")}>
      <ol className="flex flex-col gap-1.5">
        {cortes.map((c, i) => (
          <li key={niveles[i]} className="flex items-center gap-2">
            <span
              aria-hidden="true"
              className="size-3 rounded-[3px]"
              style={{ background: levelFill(data.layer, niveles[i]) }}
            />
            <label className="flex flex-1 items-center justify-between gap-2 text-sm text-fg-2">
              {t("map.bands.cut", { a: levelName(niveles[i]), b: levelName(niveles[i + 1]) })}
              <span className="flex items-center gap-1">
                <input
                  inputMode="decimal"
                  value={c}
                  aria-invalid={Boolean(problema)}
                  onChange={(e) => setCortes((prev) => prev.map((x, j) => (j === i ? e.target.value : x)))}
                  className="num h-(--control-h) w-20 rounded-control border border-border-strong bg-surface px-2 text-right text-base text-fg aria-invalid:border-critical"
                />
                <span className="w-8 text-xs">{unidad}</span>
              </span>
            </label>
          </li>
        ))}
      </ol>
      {problema ? (
        <p role="alert" className="text-sm text-warn-fg">
          {t(`map.bands.problem.${problema}`)}
        </p>
      ) : null}
      <div className="flex flex-wrap gap-2">
        <Button disabled={Boolean(problema) || guardar.isPending} onClick={() => guardar.mutate()}>
          {t("map.bands.save")}
        </Button>
        {data.source === "custom" ? (
          <Button variant="outline" disabled={restablecer.isPending} onClick={() => restablecer.mutate()}>
            {t("map.bands.reset")}
          </Button>
        ) : null}
        <Button variant="ghost" onClick={onDone}>
          {t("spaces.form.close")}
        </Button>
      </div>
      <Feedback ok={estado.ok} error={estado.error} />
    </ToolPanel>
  );
}

export function ZonesList({ zones }: { zones: Zone[] | undefined }) {
  if (!zones?.length) {
    return (
      <div className="text-sm text-fg-2">
        <p>{t("map.zones.empty")}</p>
        <p className="text-xs">{t("map.zones.hint")}</p>
      </div>
    );
  }
  return (
    <ul className="flex flex-col divide-y divide-border">
      {zones.map((z) => (
        <li key={z.zone_id} className="flex items-center justify-between gap-2 py-1.5 text-sm">
          <span className="min-w-0 truncate font-medium text-fg">{z.name}</span>
          <span className="num shrink-0 text-xs text-fg-2">
            {t("map.zones.row", { v: z.version, n: z.polygon_px.length })}
          </span>
          <span
            className={
              z.active
                ? "shrink-0 rounded-chip bg-ok-bg px-1.5 text-xs text-ok-fg"
                : "shrink-0 rounded-chip bg-nodata-bg px-1.5 text-xs text-fg-2"
            }
          >
            {t(z.active ? "map.zones.active" : "map.zones.inactive")}
          </span>
        </li>
      ))}
    </ul>
  );
}
