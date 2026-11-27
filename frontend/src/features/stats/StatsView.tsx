// Vista `/ops/stats` (RF-15, RF-23): indicadores con definición visible y comparación (FE-46), patrones (FE-76), calidad
// por nodo (FE-47), reservas y reserva frente a uso (FE-111, FE-12), metas (FE-86) y exportación (FE-48). Sección, periodo y
// espacio viven en la URL. El usuario ve indicadores y patrones de su audiencia. Base: features/estadisticas/index.tsx del MVP.
import { BarChart3, TriangleAlert } from "lucide-react";
import { useMemo, useRef, useState, type KeyboardEvent } from "react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { useMe } from "../../app/useSession";
import { registerMessages, t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { ExportTab } from "./ExportTab";
import { GoalsTab } from "./GoalsTab";
import { useStatsSpace } from "./hooks";
import { IndicatorsTab } from "./IndicatorsTab";
import { statsMessages } from "./messages";
import { resolveRange, RANGES } from "./model";
import { PatternsTab } from "./PatternsTab";
import { QualityTab } from "./QualityTab";
import { RangeBar } from "./RangeBar";
import { ReservationsTab } from "./ReservationsTab";

registerMessages(statsMessages);

type Tab = "indicators" | "patterns" | "quality" | "reservations" | "goals" | "export";
const LABEL: Record<Tab, Key> = {
  indicators: "stats.tab.indicators",
  patterns: "stats.tab.patterns",
  quality: "stats.tab.quality",
  reservations: "stats.tab.reservations",
  goals: "stats.tab.goals",
  export: "stats.tab.export",
};
const STAFF: Tab[] = ["indicators", "patterns", "quality", "reservations", "goals", "export"];
const USER: Tab[] = ["indicators", "patterns"];

export default function StatsView() {
  const { role } = useMe();
  const personal = role === "operator" || role === "admin";
  const tabs = personal ? STAFF : USER;
  const [params, setParams] = useSearchParams();
  const pedida = params.get("tab") as Tab | null;
  const tab: Tab = pedida && tabs.includes(pedida) ? pedida : "indicators";
  const refs = useRef<Partial<Record<Tab, HTMLButtonElement | null>>>({});
  const { space, espacios, status, refetch } = useStatsSpace();
  // El «ahora» se fija al montar y al cambiar de periodo: las consultas no cambian de clave en cada render.
  const [ahora, setAhora] = useState(() => Date.now());
  const r0 = params.get("range") ?? "";
  const f0 = params.get("from") ?? "";
  const t0 = params.get("to") ?? "";
  const clave = `${r0}|${f0}|${t0}`;
  const range = useMemo(
    () => resolveRange(new URLSearchParams({ range: r0, from: f0, to: t0 }), ahora),
    [r0, f0, t0, ahora],
  );

  const poner = (cambio: Record<string, string | null>) =>
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        for (const [k, v] of Object.entries(cambio)) {
          if (v === null) n.delete(k);
          else n.set(k, v);
        }
        return n;
      },
      { replace: true },
    );
  const irA = (destino: Tab) => {
    poner({ tab: destino === "indicators" ? null : destino });
    refs.current[destino]?.focus();
  };
  const teclado = (e: KeyboardEvent, i: number) => {
    const paso = e.key === "ArrowRight" ? 1 : e.key === "ArrowLeft" ? -1 : 0;
    const extremo = e.key === "Home" ? tabs[0] : e.key === "End" ? tabs[tabs.length - 1] : null;
    if (!paso && !extremo) return;
    e.preventDefault();
    irA(extremo ?? tabs[(i + paso + tabs.length) % tabs.length]);
  };
  const preset = (k: (typeof RANGES)[number]) => {
    setAhora(Date.now());
    poner({ range: k === "7d" ? null : k, from: null, to: null });
  };
  const propio = (from: string, to: string) => poner({ range: null, from, to });

  const encabezado = (
    <header className="flex flex-col gap-1">
      <h1 className="text-title text-fg">{t("stats.heading")}</h1>
      {space ? <p className="text-sm text-fg-2">{t("stats.subtitle", { space: space.name })}</p> : null}
    </header>
  );

  if (status === "pending")
    return (
      <section className="flex flex-col gap-(--gap)">
        {encabezado}
        <div aria-hidden="true" className="flex flex-col gap-(--gap)">
          <Skeleton className="h-20" />
          <Skeleton className="h-(--control-h) w-full max-w-xl" />
          <Skeleton className="h-96" />
        </div>
        <span role="status" className="sr-only">
          {t("state.loading")}
        </span>
      </section>
    );
  if (status === "error" || !space)
    return (
      <section className="flex flex-col gap-(--gap)">
        {encabezado}
        <EmptyState
          icon={status === "error" ? TriangleAlert : BarChart3}
          title={status === "error" ? t("stats.loadError") : t("stats.empty.title")}
          hint={status === "error" ? t("stats.loadErrorHint") : t("stats.empty.hint")}
          action={status === "error" ? <Button onClick={() => void refetch()}>{t("state.retry")}</Button> : undefined}
        />
      </section>
    );

  const id = space.space_id;
  return (
    <section className="flex min-w-0 flex-col gap-(--gap)">
      {encabezado}
      {tab !== "quality" && tab !== "goals" ? (
        <RangeBar key={clave} range={range} onPreset={preset} onCustom={propio} />
      ) : null}
      <div
        role="tablist"
        aria-label={t("stats.tabs.label")}
        className="flex gap-1 overflow-x-auto border-b border-border"
      >
        {tabs.map((tid, i) => (
          <button
            key={tid}
            ref={(el) => {
              refs.current[tid] = el;
            }}
            type="button"
            role="tab"
            id={`st-tab-${tid}`}
            aria-selected={tab === tid}
            aria-controls="st-panel"
            tabIndex={tab === tid ? 0 : -1}
            onClick={() => irA(tid)}
            onKeyDown={(e) => teclado(e, i)}
            className={cn(
              "h-(--control-h) shrink-0 border-b-2 px-3 text-base whitespace-nowrap transition-colors duration-(--dur-fast) ease-spazia",
              tab === tid ? "border-accent font-medium text-fg" : "border-transparent text-fg-2 hover:text-fg",
            )}
          >
            {t(LABEL[tid])}
          </button>
        ))}
      </div>
      <div role="tabpanel" id="st-panel" aria-labelledby={`st-tab-${tab}`} className="motion-fade min-w-0" key={tab}>
        {tab === "indicators" ? (
          <IndicatorsTab
            spaceId={id}
            range={range}
            role={role}
            spaces={espacios.map((e) => ({ id: e.space_id, name: e.name }))}
            goals={personal}
          />
        ) : tab === "patterns" ? (
          <PatternsTab spaceId={id} range={range} limited={!personal} />
        ) : tab === "quality" ? (
          <QualityTab spaceId={id} />
        ) : tab === "reservations" ? (
          <ReservationsTab spaceId={id} range={range} />
        ) : tab === "goals" ? (
          <GoalsTab spaceId={id} />
        ) : (
          <ExportTab spaceId={id} range={range} />
        )}
      </div>
    </section>
  );
}
