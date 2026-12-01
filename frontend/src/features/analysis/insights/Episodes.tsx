// Episodios sobre el umbral, simples y combinados, y el historial por hora con el cursor sincronizado entre variables.
import { Timer } from "lucide-react";
import { useMemo, useState } from "react";
import { LazyChart } from "../../../charts/LazyChart";
import { Button } from "../../../components/ui/Button";
import { t } from "../../../i18n";
import { Segmented } from "../../stats/parts";
import { Block, Note } from "./Block";
import { has, thresholdOf, unitOf } from "./data";
import * as f from "./format";
import { CONDITION_VARIABLE, CONDITIONS, type Episode, type EpisodeKind, type SpaceAnalysis } from "./types";

const SHOWN = 6;

function Row({ e, tz }: { e: Episode; tz: string }) {
  const variable = e.kind === "uv" ? "uv_index" : e.kind === "humidity" ? "relative_humidity" : "temperature";
  return (
    <li className="rounded-control bg-sunken px-2 py-1.5 text-sm">
      <p className="font-medium text-fg first-letter:uppercase">{f.kindName(e.kind)}</p>
      <p className="num text-fg-2">
        {`${f.day(e.starts_at)} · ${t("insights.episodes.item", {
          from: f.clock(e.starts_at, tz),
          to: f.clock(e.ends_at, tz),
          duration: f.duration(e.minutes),
        })}`}
      </p>
      <p className="num text-xs text-fg-3">
        {e.peak !== null && e.peak_at
          ? `${t("insights.episodes.peak", { value: f.amount(e.peak, variable), time: f.clock(e.peak_at, tz) })} · `
          : ""}
        {e.people_max === null
          ? t("insights.episodes.noPeople")
          : t("insights.episodes.people", { value: f.amount(e.people_max, "occupancy") })}
      </p>
    </li>
  );
}

/** Todas las series sobre el mismo eje horario; una hora sin datos queda como hueco. */
function History({ a }: { a: SpaceAnalysis }) {
  const data = useMemo(() => {
    const stamps = a.series.flatMap((s) => s.points.map((p) => Date.parse(p.ts) / 1000));
    if (!stamps.length) return null;
    const first = Math.min(...stamps);
    const times = Array.from(
      { length: Math.round((Math.max(...stamps) - first) / 3600) + 1 },
      (_, i) => first + i * 3600,
    );
    const charts = CONDITIONS.filter((c) => has(a, CONDITION_VARIABLE[c])).map((c) => {
      const code = CONDITION_VARIABLE[c];
      const points = a.series.find((s) => s.variable === code)?.points ?? [];
      const byTime = new Map(points.map((p) => [Date.parse(p.ts) / 1000, p.mean]));
      const limit = thresholdOf(a, c)?.value;
      return {
        code,
        series: [{ label: f.variable(code), values: times.map((x) => byTime.get(x) ?? null), token: "--series-1" }],
        bands: limit === undefined ? undefined : [{ from: limit, color: "var(--warn)" }],
        include: limit === undefined ? undefined : [limit],
      };
    });
    return { times, charts };
  }, [a]);

  if (!data?.charts.length) return null;
  return (
    <div className="flex flex-col gap-2">
      <h3 className="text-sm font-semibold text-fg">{t("insights.history.title")}</h3>
      <p className="text-xs text-fg-3">{t("insights.history.hint")}</p>
      <div className="grid gap-3 lg:grid-cols-2">
        {data.charts.map((c) => (
          <figure key={c.code} className="flex min-w-0 flex-col">
            <figcaption className="text-xs font-medium text-fg-2">
              {f.variable(c.code)} {unitOf(a, c.code) && `(${unitOf(a, c.code)})`}
            </figcaption>
            <LazyChart
              times={data.times}
              series={c.series}
              bands={c.bands}
              include={c.include}
              height={140}
              syncKey="analysis-history"
              noData={t("insights.noData")}
              ariaLabel={t("insights.history.label", { variable: f.variable(c.code) })}
              formatValue={(v) => f.amount(v, c.code)}
              formatTime={(s) => {
                const iso = new Date(s * 1000).toISOString();
                return `${f.day(iso)} ${f.clock(iso, a.timezone)}`;
              }}
            />
          </figure>
        ))}
      </div>
    </div>
  );
}

export function Episodes({ a }: { a: SpaceAnalysis }) {
  const [kind, setKind] = useState<EpisodeKind | "all">("all");
  const [all, setAll] = useState(false);
  const kinds = [...new Set(a.episodes.map((e) => e.kind))];
  const selected = kind !== "all" && kinds.includes(kind) ? kind : "all";
  const list = a.episodes
    .filter((e) => selected === "all" || e.kind === selected)
    .sort((x, y) => y.minutes - x.minutes);
  return (
    <Block
      id="episodes"
      icon={Timer}
      title={t("insights.episodes.title")}
      hint={t("insights.episodes.hint")}
      a={a}
      uses={["uv", "temperature", "heat_index", "humidity"]}
    >
      {kinds.length > 1 ? (
        <Segmented
          label={t("insights.episodes.filter")}
          value={selected}
          onChange={setKind}
          options={[
            { value: "all" as const, label: t("insights.episodes.all") },
            ...kinds.map((k) => ({ value: k, label: f.kindName(k) })),
          ]}
        />
      ) : null}
      {list.length ? (
        <ul className="grid gap-1 md:grid-cols-2">
          {(all ? list : list.slice(0, SHOWN)).map((e) => (
            <Row key={`${e.kind}-${e.starts_at}`} e={e} tz={a.timezone} />
          ))}
        </ul>
      ) : (
        <Note>{t("insights.episodes.none")}</Note>
      )}
      {list.length > SHOWN ? (
        <Button variant="ghost" className="self-start" aria-expanded={all} onClick={() => setAll((v) => !v)}>
          {all ? t("insights.episodes.less") : t("insights.episodes.more", { n: list.length })}
        </Button>
      ) : null}
      <History a={a} />
    </Block>
  );
}
