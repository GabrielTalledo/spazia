// Bandeja del equipo: incidencias del espacio con filtros y detalle lateral (FE-20, INV-05).
import { MessageSquareWarning, TriangleAlert } from "lucide-react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { t, type Key } from "../../i18n";
import { cn } from "../../lib/cn";
import { MoreButton } from "../board/parts";
import { MasterDetail } from "../comms/MasterDetail";
import { usePages } from "../comms/pages";
import { Box, Rows } from "../comms/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { formatLima } from "../tasks/format";
import { incidentsUrl, type Incident } from "./api";
import { IncidentBadge } from "./IncidentBadge";
import { IncidentDetail } from "./IncidentDetail";
import { CATEGORIES, CATEGORY_KEY, INCIDENT_STATUSES, STATUS } from "./model";

type SetParam = (key: string, value: string | null) => void;

export function Triage({ spaceId, spaceSlug }: { spaceId: string; spaceSlug: string }) {
  const [params, setParams] = useSearchParams();
  const chosen = params.get("incident");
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
  return (
    <MasterDetail
      list={<Inbox spaceId={spaceId} params={params} chosen={chosen} set={set} />}
      detailKey={chosen ?? undefined}
      detail={
        chosen ? (
          <IncidentDetail
            key={chosen}
            spaceId={spaceId}
            spaceSlug={spaceSlug}
            incidentId={chosen}
            onClose={() => set("incident", null)}
          />
        ) : null
      }
      pick={{ icon: MessageSquareWarning, title: t("incident.pick.title"), hint: t("incident.pick.hint") }}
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
  spaceId,
  params,
  chosen,
  set,
}: {
  spaceId: string;
  params: URLSearchParams;
  chosen: string | null;
  set: SetParam;
}) {
  const status = INCIDENT_STATUSES.find((s) => s === params.get("state"));
  const category = CATEGORIES.find((c) => c === params.get("category"));
  const query: Record<string, string> = {};
  if (status) query.status = status;
  if (category) query.category = category;
  const pages = usePages<Incident>(["incidents", "space", spaceId], incidentsUrl(spaceId), query);
  const filters = (
    <div className="flex flex-wrap gap-2">
      <Filter
        labelKey="incident.filter.status"
        value={status ?? ""}
        options={INCIDENT_STATUSES.map((s) => [s, t(STATUS[s].key)])}
        onChange={(v) => set("state", v)}
      />
      <Filter
        labelKey="incident.filter.category"
        value={category ?? ""}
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
          title={t(status || category ? "incident.emptyFiltered.title" : "incident.empty.title")}
          hint={t("incident.empty.hint")}
        />
      ) : (
        <ul className="flex flex-col">
          {pages.items.map((i) => (
            <IncidentRow
              key={i.incident_id}
              incident={i}
              current={chosen === i.incident_id}
              onOpen={() => set("incident", i.incident_id)}
            />
          ))}
        </ul>
      )}
      <MoreButton more={pages.hasNextPage} busy={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()} />
    </Box>
  );
}

function IncidentRow({ incident, current, onOpen }: { incident: Incident; current: boolean; onOpen: () => void }) {
  return (
    <li className="motion-fade starting:opacity-0">
      <button
        type="button"
        aria-current={current ? "true" : undefined}
        onClick={onOpen}
        className={cn(
          "flex min-h-8 w-full min-w-0 items-center gap-2 rounded-control px-1.5 text-left transition-colors duration-(--dur-fast) hover:bg-hover focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none",
          current && "bg-accent-soft hover:bg-accent-soft",
        )}
      >
        <IncidentBadge status={incident.status} />
        <span className="shrink-0 text-sm font-medium text-fg max-sm:hidden">{t(CATEGORY_KEY[incident.category])}</span>
        <span className="min-w-0 flex-1 truncate text-sm text-fg-2">{incident.description}</span>
        <time dateTime={incident.created_at} className="num shrink-0 text-xs text-fg-2">
          {formatLima(incident.created_at)}
        </time>
      </button>
    </li>
  );
}
