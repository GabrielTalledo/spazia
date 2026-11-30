// Bandeja del equipo: incidencias del espacio con filtros, resumen de lo cargado y detalle lateral (FE-20, INV-05).
import { MessageSquareWarning, TriangleAlert } from "lucide-react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { usePrefs } from "../../theme/usePrefs";
import { MoreButton } from "../board/parts";
import { MasterDetail, useDefaultDetail } from "../comms/MasterDetail";
import { usePages } from "../comms/pages";
import { Box, Rows } from "../comms/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { formatLima } from "../tasks/format";
import { incidentsUrl, type Incident } from "./api";
import { IncidentBadge } from "./IncidentBadge";
import { IncidentDetail } from "./IncidentDetail";
import { CATEGORIES, CATEGORY_KEY, INCIDENT_STATUSES, STATUS } from "./model";
import { ClosedList, PendingList } from "./Pending";
import { DailyReports, IncidentSummary, ReportTimes } from "./IncidentSummary";

type SetParam = (key: string, value: string | null) => void;

export function Triage({ spaceId, spaceSlug }: { spaceId: string; spaceSlug: string }) {
  const [params, setParams] = useSearchParams();
  const set: SetParam = (key, value) =>
    setParams(
      (p) => {
        const next = new URLSearchParams(p);
        if (value) next.set(key, value);
        else next.delete(key);
        return next;
      },
      { replace: true },
    );
  const status = INCIDENT_STATUSES.find((s) => s === params.get("state"));
  const category = CATEGORIES.find((c) => c === params.get("category"));
  const query: Record<string, string> = {};
  if (status) query.status = status;
  if (category) query.category = category;
  const pages = usePages<Incident>(["incidents", "space", spaceId], incidentsUrl(spaceId), query);
  const filtered = Boolean(status || category);
  const scope = `${status ?? ""}|${category ?? ""}`;
  const { wide, shown, dismiss } = useDefaultDetail(params.get("incident"), pages.items[0]?.incident_id, scope);
  const close = () => {
    dismiss();
    set("incident", null);
  };
  const some = pages.items.length > 0;
  const more = pages.hasNextPage;

  return (
    <MasterDetail
      fit
      columns="xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]"
      list={
        <>
          <Inbox pages={pages} filtered={filtered} params={params} shown={shown} set={set} />
          {some ? (
            <>
              <IncidentSummary items={pages.items} more={more} filtered={filtered} />
              <DailyReports items={pages.items} more={more} />
              <ReportTimes items={pages.items} />
            </>
          ) : null}
        </>
      }
      detailKey={shown ?? undefined}
      detail={
        shown ? (
          <IncidentDetail key={shown} spaceId={spaceId} spaceSlug={spaceSlug} incidentId={shown} onClose={close} />
        ) : wide && pages.isPending ? (
          <Skeleton className="h-64" />
        ) : null
      }
      pick={
        some ? { icon: MessageSquareWarning, title: t("incident.pick.title"), hint: t("incident.pick.hint") } : null
      }
      aside={
        some ? (
          <>
            <PendingList items={pages.items} more={more} onOpen={(incidentId) => set("incident", incidentId)} />
            <ClosedList items={pages.items} onOpen={(incidentId) => set("incident", incidentId)} />
          </>
        ) : null
      }
    />
  );
}

function Filter({
  labelKey,
  value,
  options,
  onChange,
}: {
  labelKey: Key;
  value: string;
  options: [string, string][];
  onChange: (value: string | null) => void;
}) {
  return (
    <label className="flex items-center gap-1.5 text-sm text-fg-2">
      {t(labelKey)}
      <NativeSelect value={value} onChange={(e) => onChange(e.target.value || null)}>
        <option value="">{t("incident.filter.all")}</option>
        {options.map(([v, text]) => (
          <option key={v} value={v}>
            {text}
          </option>
        ))}
      </NativeSelect>
    </label>
  );
}

function Inbox({
  pages,
  filtered,
  params,
  shown,
  set,
}: {
  pages: ReturnType<typeof usePages<Incident>>;
  filtered: boolean;
  params: URLSearchParams;
  shown: string | null;
  set: SetParam;
}) {
  const filters = (
    <div className="flex flex-wrap gap-2">
      <Filter
        labelKey="incident.filter.status"
        value={INCIDENT_STATUSES.find((s) => s === params.get("state")) ?? ""}
        options={INCIDENT_STATUSES.map((s) => [s, t(STATUS[s].key)])}
        onChange={(v) => set("state", v)}
      />
      <Filter
        labelKey="incident.filter.category"
        value={CATEGORIES.find((c) => c === params.get("category")) ?? ""}
        options={CATEGORIES.map((c) => [c, t(CATEGORY_KEY[c])])}
        onChange={(v) => set("category", v)}
      />
    </div>
  );
  return (
    <Box title={t("incident.list.label")} aside={filters}>
      {pages.isPending ? (
        <Rows />
      ) : pages.isError ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("incident.error")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void pages.refetch()}>{t("state.retry")}</Button>}
        />
      ) : pages.items.length === 0 ? (
        <EmptyState
          icon={MessageSquareWarning}
          title={t(filtered ? "incident.emptyFiltered.title" : "incident.empty.title")}
          hint={t("incident.empty.hint")}
        />
      ) : (
        <ul className="flex flex-col divide-y divide-border">
          {pages.items.map((i) => (
            <IncidentRow
              key={i.incident_id}
              incident={i}
              current={shown === i.incident_id}
              onOpen={() => set("incident", i.incident_id)}
            />
          ))}
        </ul>
      )}
      <MoreButton more={pages.hasNextPage} busy={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()} />
    </Box>
  );
}

/** Dos líneas en todo ancho: estado, categoría y fecha en columnas alineadas; la descripción debajo. */
function IncidentRow({ incident, current, onOpen }: { incident: Incident; current: boolean; onOpen: () => void }) {
  const hour12 = usePrefs().hourFormat === "12h";
  return (
    <li className="motion-fade py-px starting:opacity-0">
      <button
        type="button"
        aria-current={current ? "true" : undefined}
        onClick={onOpen}
        className={cn(
          "grid w-full min-w-0 grid-cols-[6.25rem_minmax(0,1fr)_auto] items-center gap-x-2 gap-y-0.5 rounded-control px-1.5 max-sm:grid-cols-[5.5rem_minmax(0,1fr)_auto] max-sm:gap-x-1.5 py-1.5 text-left transition-colors duration-(--dur-fast) outline-none focus-visible:ring-2 focus-visible:ring-(--ring)",
          current ? "bg-accent-soft" : "hover:bg-hover",
        )}
      >
        <span className="justify-self-start">
          <IncidentBadge status={incident.status} />
        </span>
        <span className="truncate text-sm font-medium text-fg">{t(CATEGORY_KEY[incident.category])}</span>
        <time dateTime={incident.created_at} className="num text-xs text-fg-2">
          {formatLima(incident.created_at, hour12)}
        </time>
        <span className="col-span-full line-clamp-2 text-sm break-words text-fg-2">{incident.description}</span>
      </button>
    </li>
  );
}
