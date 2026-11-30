// Últimas lecturas de un espacio en el mapa (FE-50, FE-98, CAMBIO-016): ocupación y cada variable habilitada con valor, unidad y edad;
// «Sin dato» si falta o venció (INV-03). Reutiliza las consultas y los formateadores del panel; se monta solo al abrir la ficha.
import { ArrowUpRight } from "lucide-react";
import { Link } from "react-router";
import { SPACE_PARAM } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useCurrent, useVariables } from "../../routes/panel/hooks/usePanelData";
import { useNow } from "../../routes/panel/hooks/useNow";
import { freshness } from "../../routes/panel/lib/frescura";
import { formatAge, formatNumber, isOrientative, variableName } from "../../routes/panel/lib/format";

interface Row {
  key: string;
  name: string;
  value: string | null;
  unit: string;
  age: string;
}

const enlace =
  "inline-flex min-h-6 items-center gap-1 self-start rounded-control text-sm font-medium text-accent underline-offset-4 hover:underline focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none";

/** Enlace al panel con el espacio ya elegido (la misma ruta que usa el selector de espacio). */
export function DetailsLink({ slug, name }: { slug: string; name: string }) {
  return (
    <Link
      to={`/panel?${SPACE_PARAM}=${encodeURIComponent(slug)}`}
      aria-label={t("map.readings.detailsAria", { name })}
      className={enlace}
    >
      {t("map.readings.details")}
      <ArrowUpRight size={14} aria-hidden="true" />
    </Link>
  );
}

export function SpaceReadings({ spaceId, slug, name }: { spaceId: string; slug: string; name: string }) {
  const variables = useVariables(spaceId);
  const actual = useCurrent(spaceId);
  const ahora = useNow();
  if (variables.isPending || actual.isPending) return <Skeleton className="h-24" />;
  if (actual.isError && !actual.data)
    return (
      <div className="flex flex-col items-start gap-1">
        <p className="text-sm text-fg-2">{t("map.readings.error")}</p>
        <Button variant="outline" onClick={() => void actual.refetch()}>
          {t("state.retry")}
        </Button>
      </div>
    );
  const recibido = actual.dataUpdatedAt;
  const occ = actual.data?.occupancy;
  const edadOcc = occ?.ts ? Math.max(0, (ahora - Date.parse(occ.ts)) / 1000) : null;
  const filas: Row[] = [
    {
      key: "occupancy",
      name: t("map.layer.occupancy"),
      value: occ && occ.count !== null ? t("map.readings.occupancy", { n: occ.count }) : null,
      unit: "",
      age:
        edadOcc === null
          ? t("panel.noReadings")
          : occ?.count === null
            ? t("panel.lastData", { age: formatAge(edadOcc) })
            : formatAge(edadOcc),
    },
    ...(variables.data ?? [])
      .filter((v) => v.enabled)
      .map((v) => {
        const f = freshness(
          actual.data?.variables.find((e) => e.code === v.code),
          ahora,
          recibido,
        );
        const edad =
          f.ageS === null
            ? t("panel.noReadings")
            : f.value === null
              ? t("panel.lastData", { age: formatAge(f.ageS) })
              : formatAge(f.ageS);
        return {
          key: v.code,
          name: variableName(v.code),
          value: f.value === null ? null : formatNumber(f.value, v.precision ?? 1),
          unit: v.unit ?? "",
          age: isOrientative(v.code) && f.value !== null ? `${edad} · ${t("panel.orientativeValue")}` : edad,
        };
      }),
  ];
  return (
    <div className="flex flex-col gap-2">
      <ul
        aria-label={t("map.readings.list", { name })}
        className="grid grid-cols-[repeat(auto-fill,minmax(8.5rem,1fr))] gap-2"
      >
        {filas.map((f) => (
          <li
            key={f.key}
            className={cn(
              "flex min-w-0 flex-col gap-0.5 rounded-inner border px-2 py-1.5",
              f.value === null ? "border-dashed border-nodata bg-nodata-bg" : "border-border bg-sunken",
            )}
          >
            <span className="truncate text-xs text-fg-2">{f.name}</span>
            <span className={cn("num text-base font-semibold", f.value === null ? "text-nodata-fg" : "text-fg")}>
              {f.value === null ? t("panel.noData") : f.unit ? `${f.value} ${f.unit}` : f.value}
            </span>
            <span className="num text-xs text-fg-2">{f.age}</span>
          </li>
        ))}
      </ul>
      <DetailsLink slug={slug} name={name} />
    </div>
  );
}
