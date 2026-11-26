// Ficha del espacio: tipo, aforo, zona horaria y visibilidad. La altura y la orientación del montaje no las expone la API de F1.
import { useEffect, useState } from "react";
import { useSpaceDetail } from "./hooks/usePanelData";
import { t } from "../../i18n";
import { Skeleton } from "../../components/ui/Skeleton";
import { Module } from "./Module";

export function AboutModule({ spaceId }: { spaceId: string }) {
  const consulta = useSpaceDetail(spaceId);
  const espacio = consulta.data;
  const zona = espacio?.timezone;
  // El formateador de zonas se carga aparte para no engrosar el paquete inicial.
  const [zonaLegible, setZonaLegible] = useState("");
  useEffect(() => {
    if (!zona) return;
    let vivo = true;
    void import("../../features/devices/zones").then((m) => vivo && setZonaLegible(m.zoneLabel(zona, true)));
    return () => {
      vivo = false;
    };
  }, [zona]);
  const filas: [string, string][] = espacio
    ? [
        [t("about.capacity"), espacio.capacity ? t("about.capacityValue", { n: espacio.capacity }) : ""],
        [t("about.timezone"), zonaLegible],
        [t("about.hours"), espacio.public_data_enabled ? t("about.public") : t("about.private")],
      ].filter((f): f is [string, string] => f[1] !== "")
    : [];
  return (
    <Module title={t("about.title")} className="self-start">
      {consulta.isPending ? (
        <Skeleton className="h-20" />
      ) : espacio ? (
        <>
          <p className="text-sm text-fg-2">{t(`about.kind.${espacio.kind}`)}</p>
          <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
            {filas.map(([k, v]) => (
              <div key={k} className="contents">
                <dt className="text-fg-2">{k}</dt>
                <dd className="num text-fg">{v}</dd>
              </div>
            ))}
          </dl>
          {espacio.description ? <p className="text-sm text-fg-2">{espacio.description}</p> : null}
        </>
      ) : null}
    </Module>
  );
}
