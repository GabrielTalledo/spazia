// Espacios del administrador (FE-80, FE-41): tabla con tipo, estado, aforo y contorno; alta, edición, QR y acceso al mapa.
// Base: la tabla de la consola de dispositivos (misma densidad, filas de una línea y acciones a la derecha) y la lista de espacios del MVP.
import { useQueries, useQuery } from "@tanstack/react-query";
import { Building2, CloudSun, MapPinned, Pencil, Plus } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router";
import { getSpace, listSpaces } from "../../api/endpoints";
import { catalogClass, keys } from "../../api/queries";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { cn } from "../../lib/cn";
import { ringOf } from "../map/geo";
import { mapMessages } from "../map/messages";
import type { Space } from "./api";
import { spacesMessages } from "./messages";
import { SpaceForm } from "./SpaceForm";
import { SpaceQr } from "./SpaceQr";
import { WeatherSettingsDialog } from "./WeatherSettingsDialog";

registerMessages(spacesMessages);
registerMessages(mapMessages);

const ESTADO = {
  draft: "bg-nodata-bg text-fg-2",
  active: "bg-ok-bg text-ok-fg",
  archived: "bg-nodata-bg text-fg-2",
} as const;

export default function SpacesAdminView() {
  const lista = useQuery({ queryKey: keys.spaces, queryFn: ({ signal }) => listSpaces({ signal }), ...catalogClass });
  const espacios = lista.data ?? [];
  const detalles = useQueries({
    queries: espacios.map((e) => ({
      queryKey: ["catalog", "space", e.space_id],
      queryFn: ({ signal }: { signal: AbortSignal }) => getSpace(e.space_id, { signal }),
      ...catalogClass,
    })),
  });
  const [form, setForm] = useState<{ open: boolean; space: Space | null }>({ open: false, space: null });
  const [aviso, setAviso] = useState("");
  const [clima, setClima] = useState<Space | null>(null);

  const nuevo = (
    <Button onClick={() => setForm({ open: true, space: null })}>
      <Plus size={16} aria-hidden="true" />
      {t("spaces.new")}
    </Button>
  );
  return (
    <div className="flex flex-col gap-(--gap)">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="grid gap-1">
          <h1 className="text-title font-semibold text-fg">{t("route.spaces")}</h1>
          <p className="num text-sm text-fg-2">{lista.data ? t("spaces.count", { n: espacios.length }) : ""}</p>
        </div>
        {nuevo}
      </div>
      <p role="status" className="min-h-5 text-sm text-ok-fg">
        {aviso}
      </p>
      {lista.isPending ? (
        <Skeleton className="h-48" />
      ) : lista.isError ? (
        <EmptyState
          icon={Building2}
          title={t("state.errorTitle")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void lista.refetch()}>{t("state.retry")}</Button>}
        />
      ) : espacios.length === 0 ? (
        <EmptyState icon={Building2} title={t("spaces.empty.title")} hint={t("spaces.empty.hint")} action={nuevo} />
      ) : (
        <div className="overflow-x-auto rounded-card border border-border bg-surface">
          <table className="w-full min-w-[44rem] text-sm">
            <thead className="border-b border-border text-left text-xs text-fg-2">
              <tr>
                {(["name", "kind", "status", "capacity", "boundary", "actions"] as const).map((c) => (
                  <th
                    key={c}
                    scope="col"
                    className={cn("h-9 px-3 font-medium", (c === "capacity" || c === "actions") && "text-right")}
                  >
                    {t(`spaces.col.${c}`)}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {espacios.map((e, i) => {
                const d = detalles[i]?.data;
                const contorno = d ? ringOf(d.boundary_geojson).length >= 3 : null;
                return (
                  <tr
                    key={e.space_id}
                    className="h-11 transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none"
                  >
                    <th scope="row" className="px-3 text-left font-medium text-fg">
                      {e.name}
                    </th>
                    <td className="px-3 text-fg-2">{t(`about.kind.${e.kind}`)}</td>
                    <td className="px-3">
                      <span className={cn("rounded-chip px-1.5 py-0.5 text-xs", ESTADO[e.status])}>
                        {t(`spaces.status.${e.status}`)}
                      </span>
                    </td>
                    <td className="num px-3 text-right text-fg">{d?.capacity ?? "—"}</td>
                    <td className="px-3 text-fg-2">
                      {contorno === null ? "—" : t(contorno ? "spaces.boundary.yes" : "spaces.boundary.no")}
                    </td>
                    <td className="px-3">
                      <div className="flex items-center justify-end gap-1">
                        <Link
                          to={`/map?space=${encodeURIComponent(e.slug)}`}
                          aria-label={t("spaces.openMap", { name: e.name })}
                          title={t("spaces.openMap", { name: e.name })}
                          className="grid size-(--control-h) place-items-center rounded-control text-fg-2 hover:bg-hover hover:text-fg focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none"
                        >
                          <MapPinned size={16} aria-hidden="true" />
                        </Link>
                        <SpaceQr compact name={e.name} slug={e.slug} />
                        <Button
                          variant="ghost"
                          size="icon"
                          aria-label={t("weather.settings.open", { name: e.name })}
                          title={t("weather.settings.open", { name: e.name })}
                          disabled={!d}
                          onClick={() => d && setClima(d)}
                        >
                          <CloudSun size={16} aria-hidden="true" />
                        </Button>
                        <Button
                          variant="ghost"
                          size="icon"
                          aria-label={t("spaces.edit", { name: e.name })}
                          title={t("spaces.edit", { name: e.name })}
                          disabled={!d}
                          onClick={() => d && setForm({ open: true, space: d })}
                        >
                          <Pencil size={16} aria-hidden="true" />
                        </Button>
                      </div>
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
      {clima ? (
        <WeatherSettingsDialog
          space={clima}
          onClose={(msg) => {
            setClima(null);
            if (msg) setAviso(msg);
          }}
        />
      ) : null}
      <SpaceForm
        space={form.space}
        open={form.open}
        onClose={(msg) => {
          setForm((f) => ({ ...f, open: false }));
          if (msg) setAviso(msg);
        }}
      />
    </div>
  );
}
