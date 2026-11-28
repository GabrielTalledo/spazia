// Favoritos del inicio (FE-99): hasta 6 espacios con su ocupación y variables actuales, edad del dato y «sin dato».
import { Map as MapIcon, Star } from "lucide-react";
import { useState, type ReactNode } from "react";
import { Link } from "react-router";
import { useSpaces } from "../../app/useSpaces";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useOccupancySeries, useVariableSeries, useVariables } from "../../routes/panel/hooks/usePanelData";
import { useNow } from "../../routes/panel/hooks/useNow";
import { formatAge, formatNumber, variableName } from "../../routes/panel/lib/format";
import { Sparkline } from "../../routes/panel/Sparkline";
import type { CurrentConditions } from "../../api/endpoints";
import { useSpaceConditions } from "../map/hooks";
import { Module, Toast } from "../notifications/parts";
import { useFavorites, type Favorite } from "./api";
import { FavoritesDialog } from "./FavoritesDialog";
import { Empty, Failed, Loading, ModuleLink } from "./parts";

const LEVEL = { low: "ok", medium: "warn", high: "critical" } as const;

function Occupancy({ value }: { value: CurrentConditions["occupancy"] }) {
  if (value.count === null) return <span className="text-sm text-fg-2">{t("home.favorites.noData")}</span>;
  return (
    <span className="flex flex-wrap items-center justify-end gap-1">
      <span className="num text-sm font-semibold text-fg">
        {value.count === 1 ? t("home.occupancy.one") : t("home.occupancy.count", { n: value.count })}
      </span>
      {value.level ? <Badge tone={LEVEL[value.level]}>{t(`home.level.${value.level}`)}</Badge> : null}
    </span>
  );
}

/** Con hasta tres favoritos hay sitio para su tendencia; con más, las tarjetas quedan compactas y se piden menos series. */
const TREND_UP_TO = 3;

function OccupancyTrend({ spaceId }: { spaceId: string }) {
  return <Sparkline fluid points={useOccupancySeries(spaceId, "1d").data?.points ?? []} />;
}

function VariableTrend({ spaceId, code }: { spaceId: string; code: string }) {
  return <Sparkline fluid points={useVariableSeries(spaceId, code).data?.points ?? []} />;
}

/** Fila de una medida: rótulo y valor y, si se pide, su tendencia decorativa ocupando el alto que sobre. */
function Reading({ label, value, trend }: { label: string; value: ReactNode; trend?: ReactNode }) {
  return (
    <div
      className={cn(
        "grid grid-cols-[1fr_auto] items-center gap-x-2",
        trend && "flex-1 grid-rows-[auto_1fr] border-border not-first:border-t not-first:pt-1",
      )}
    >
      <dt className="text-xs text-fg-2">{label}</dt>
      <dd className="text-right">{value}</dd>
      {trend ? (
        <dd aria-hidden="true" className="relative col-span-2 h-full max-h-36 min-h-6">
          {trend}
        </dd>
      ) : null}
    </div>
  );
}

function Card({
  favorite,
  slug,
  state,
  trends,
}: {
  favorite: Favorite;
  slug?: string;
  state?: CurrentConditions;
  trends: boolean;
}) {
  const catalogo = useVariables(favorite.space_id).data ?? [];
  const ahora = useNow();
  const valores = state?.variables.slice(0, 3) ?? [];
  const marcas = [state?.occupancy.ts, ...valores.map((v) => v.ts)].filter((x): x is string => Boolean(x));
  const ultima = marcas.length ? Math.max(...marcas.map((x) => Date.parse(x))) : null;
  const antiguo = valores.some((v) => v.stale);
  return (
    <li className="flex flex-col gap-1 rounded-control border border-border p-2 transition-colors duration-(--dur-fast) focus-within:border-accent hover:border-border-strong motion-reduce:transition-none">
      <h3 className="min-w-0 text-sm font-semibold text-fg">
        {slug ? (
          <Link
            to={`/panel?space=${encodeURIComponent(slug)}`}
            className="rounded-control underline-offset-2 hover:underline"
          >
            {favorite.name}
          </Link>
        ) : (
          favorite.name
        )}
      </h3>
      {state && ultima !== null ? (
        <>
          <dl className="flex flex-1 flex-col gap-1">
            <Reading
              label={t("home.occupancy")}
              value={<Occupancy value={state.occupancy} />}
              trend={trends ? <OccupancyTrend spaceId={favorite.space_id} /> : undefined}
            />
            {valores.map((v) => (
              <Reading
                key={v.code}
                label={variableName(v.code)}
                value={
                  <span className={cn("num text-sm", v.value === null ? "text-fg-2" : "font-semibold text-fg")}>
                    {v.value === null
                      ? t("home.favorites.noData")
                      : `${formatNumber(v.value)} ${catalogo.find((c) => c.code === v.code)?.unit ?? ""}`}
                  </span>
                }
                trend={trends ? <VariableTrend spaceId={favorite.space_id} code={v.code} /> : undefined}
              />
            ))}
          </dl>
          {trends ? <p className="text-xs text-fg-2">{t("home.favorites.trend")}</p> : null}
          <p className="flex flex-wrap items-center gap-1 text-xs text-fg-2">
            {t("home.favorites.age", { age: formatAge((ahora - ultima) / 1000) })}
            {antiguo ? <Badge tone="warn">{t("home.favorites.stale")}</Badge> : null}
          </p>
        </>
      ) : (
        <p className="text-xs text-fg-2">
          <span className="block font-medium text-fg">{t("home.favorites.noData")}</span>
          {t("home.favorites.noDataHint")}
        </p>
      )}
    </li>
  );
}

export function FavoritesModule() {
  const favoritos = useFavorites();
  const { espacios } = useSpaces();
  const items = [...(favoritos.data?.items ?? [])].sort((a, b) => a.position - b.position);
  const condiciones = useSpaceConditions(items.map((f) => f.space_id));
  const [editando, setEditando] = useState(false);
  const [hecho, setHecho] = useState<string | null>(null);

  const cuerpo = () => {
    if (favoritos.status === "pending") return <Loading />;
    if (favoritos.status === "error")
      return <Failed text={t("home.favorites.error")} onRetry={() => void favoritos.refetch()} />;
    if (items.length === 0)
      return (
        <div className="flex flex-wrap items-center justify-between gap-2">
          <Empty title={t("home.favorites.empty")} hint={t("home.favorites.emptyHint")} />
          <ModuleLink to="/map">
            <MapIcon size={14} aria-hidden="true" />
            {t("home.favorites.map")}
          </ModuleLink>
        </div>
      );
    if (condiciones.isPending) return <Loading />;
    return (
      <>
        {condiciones.isError ? (
          <Failed text={t("home.favorites.conditionsError")} onRetry={() => void condiciones.refetch()} />
        ) : null}
        <ul className="grid flex-1 gap-2 sm:grid-cols-[repeat(auto-fit,minmax(16rem,1fr))]">
          {items.map((f) => (
            <Card
              key={f.space_id}
              favorite={f}
              slug={espacios.find((e) => e.space_id === f.space_id)?.slug}
              state={condiciones.data?.items.find((c) => c.space_id === f.space_id)}
              trends={items.length <= TREND_UP_TO}
            />
          ))}
        </ul>
      </>
    );
  };

  return (
    <Module
      className="lg:flex-1"
      title={t("home.favorites")}
      icon={Star}
      action={
        <Button
          variant="outline"
          disabled={favoritos.status !== "success"}
          onClick={() => {
            setHecho(null);
            setEditando(true);
          }}
        >
          {t("home.favorites.edit")}
        </Button>
      }
    >
      {cuerpo()}
      <Toast text={hecho} collapse />
      {editando ? (
        <FavoritesDialog
          current={items.map((f) => ({ space_id: f.space_id, name: f.name }))}
          spaces={espacios}
          onClose={() => setEditando(false)}
          onSaved={() => {
            setEditando(false);
            setHecho(t("home.edit.saved"));
          }}
        />
      ) : null}
    </Module>
  );
}
