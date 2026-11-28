// Uso de la IA del periodo (FE-116, R9): cifras clave, consumo por día, espacio, rol o función y bloqueos por capa.
// Base: UsageOverview del panel de IA del MVP (indicadores y repartos), recreado con BarList y los tokens.
import { Activity, Coins, Gauge, ShieldAlert, Sigma, Timer, Database, BarChart3 } from "lucide-react";
import { BarList } from "../../charts/BarList";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { Badge } from "../../components/ui/Badge";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Module } from "../notifications/parts";
import type { AiUsageSummary, GroupBy } from "./api";
import { blocksOf, GROUPS, groupLabel, int, LAYERS, millis, money, percent, tokensOf } from "./model";
import { Segmented } from "./Segmented";

function Tile({
  icon: Icon,
  label,
  value,
  hint,
}: {
  icon: typeof Activity;
  label: string;
  value: string | null;
  hint?: string;
}) {
  return (
    <li className="flex min-w-0 flex-col gap-1 rounded-card border border-border bg-surface p-(--pad-card) transition-colors duration-(--dur-fast) last:col-span-2 hover:bg-hover motion-reduce:transition-none">
      <span className="flex items-center gap-1.5 text-xs text-fg-2">
        <Icon size={13} aria-hidden="true" className="shrink-0" />
        <span>{label}</span>
      </span>
      <span className="num text-title font-semibold text-fg">
        {value ?? <span className="text-fg-3">{t("aiAdmin.noData")}</span>}
      </span>
      {hint ? <span className="text-xs text-fg-3">{hint}</span> : null}
    </li>
  );
}

export function UsageSkeleton() {
  return (
    <div role="status" aria-label={t("state.loading")} className="grid gap-(--gap)">
      <div className="grid grid-cols-2 gap-(--gap) lg:grid-cols-4">
        {Array.from({ length: 8 }, (_, i) => (
          <Skeleton key={i} className="h-20" />
        ))}
      </div>
      <Skeleton className="h-56" />
    </div>
  );
}

export function UsageSection({ data, by, onBy }: { data: AiUsageSummary; by: GroupBy; onBy: (g: GroupBy) => void }) {
  const tot = data.totals;
  const providerTone = { available: "ok", unavailable: "critical", unknown: "nodata" } as const;
  const rows = data.groups.map((g) => ({
    key: g.key,
    label: groupLabel(by, g.key, g.label),
    value: g.cost_usd,
    display: money(g.cost_usd) ?? "",
    detail: `${int(g.questions)} · ${int(tokensOf(g))}`,
  }));
  const layers = LAYERS.map((l) => ({
    key: l,
    label: t(`aiAdmin.layer.${l}`),
    value: tot.blocks_by_layer[l],
    display: int(tot.blocks_by_layer[l]) ?? "",
  }));
  return (
    <div className="grid min-w-0 gap-(--gap)">
      <div className="flex items-center gap-2">
        <Badge tone={providerTone[data.provider_status]}>{t(`aiAdmin.provider.${data.provider_status}`)}</Badge>
      </div>
      <ul aria-label={t("aiAdmin.tiles.label")} className="grid grid-cols-2 gap-(--gap) lg:grid-cols-4">
        <Tile
          icon={Activity}
          label={t("aiAdmin.tile.questions")}
          value={int(tot.questions)}
          hint={t("aiAdmin.tile.questionsHint", { calls: int(tot.calls) ?? "0" })}
        />
        <Tile
          icon={Sigma}
          label={t("aiAdmin.tile.tokens")}
          value={int(tokensOf(tot))}
          hint={t("aiAdmin.tile.tokensHint", {
            input: int(tot.input_tokens) ?? "0",
            output: int(tot.output_tokens) ?? "0",
          })}
        />
        <Tile
          icon={Database}
          label={t("aiAdmin.tile.cache")}
          value={percent(tot.cache_hit_ratio)}
          hint={t("aiAdmin.tile.cacheHint", { hits: int(tot.response_cache_hits) ?? "0" })}
        />
        <Tile
          icon={Coins}
          label={t("aiAdmin.tile.cost")}
          value={money(tot.cost_usd)}
          hint={t("aiAdmin.tile.costHint", { reserved: money(tot.reserved_usd) ?? "0" })}
        />
        <Tile
          icon={Timer}
          label={t("aiAdmin.tile.latency")}
          value={millis(tot.p95_latency_ms)}
          hint={t("aiAdmin.tile.latencyHint")}
        />
        <Tile
          icon={ShieldAlert}
          label={t("aiAdmin.tile.blocks")}
          value={int(blocksOf(tot))}
          hint={t("aiAdmin.tile.blocksHint", { refusals: int(tot.refusals) ?? "0" })}
        />
        <Tile
          icon={Gauge}
          label={t("aiAdmin.tile.omitted")}
          value={int(tot.omitted_figures)}
          hint={t("aiAdmin.tile.omittedHint")}
        />
      </ul>
      <div className="grid items-start gap-(--gap) lg:grid-cols-[minmax(0,1.4fr)_minmax(0,1fr)]">
        <Module title={t("aiAdmin.groups.title")} hint={t("aiAdmin.groups.hint")} icon={BarChart3}>
          {/* En el cuerpo y no en la cabecera: a 390 px los controles aplastaban el título. */}
          <div className="flex flex-wrap justify-end gap-2">
            <Segmented
              label={t("aiAdmin.groups.by")}
              value={by}
              onChange={onBy}
              options={GROUPS.map((g) => ({ value: g, label: t(`aiAdmin.groups.${g}`) }))}
            />
          </div>
          {rows.length === 0 ? (
            <p className="text-sm text-fg-2">{t("aiAdmin.groups.empty")}</p>
          ) : (
            <>
              <BarList ariaLabel={t("aiAdmin.groups.list")} items={rows} />
              <ChartDataTable
                caption={t("aiAdmin.groups.list")}
                columns={[
                  { key: "label", label: t(`aiAdmin.groups.${by}`) },
                  { key: "display", label: t("aiAdmin.col.cost") },
                  { key: "detail", label: `${t("aiAdmin.tile.questions")} · ${t("aiAdmin.col.tokens")}` },
                ]}
                rows={rows}
              />
            </>
          )}
        </Module>
        <Module title={t("aiAdmin.layers.title")} hint={t("aiAdmin.layers.hint")} icon={ShieldAlert}>
          <BarList ariaLabel={t("aiAdmin.layers.list")} items={layers} />
        </Module>
      </div>
    </div>
  );
}
