// Bandeja de acciones propuestas (FE-205, DLT-047): las pendientes con su decisión y el historial en filas compactas.
// En móvil no ocupa sitio si no hay nada pendiente; la conversación sigue siendo lo primero.
import { ListChecks, RotateCcw } from "lucide-react";
import { useQueries } from "@tanstack/react-query";
import { useState } from "react";
import { Badge } from "../../../components/ui/Badge";
import { Button } from "../../../components/ui/Button";
import { t } from "../../../i18n";
import { cn } from "../../../lib/cn";
import { ModuleNote } from "../../../routes/panel/Module";
import { useNow } from "../../../routes/panel/hooks/useNow";
import { Module } from "../../notifications/parts";
import { RowsSkeleton, Segmented } from "../../stats/parts";
import { getProposal, type ProposedAction } from "./api";
import { pkeys, useProposalList } from "./hooks";
import { statusOf, TONE } from "./model";
import { ProposalCard } from "./ProposalCard";

function Row({ action, now }: { action: ProposedAction; now: number }) {
  const status = statusOf(action, now);
  return (
    <li className="flex items-center justify-between gap-2 border-t border-border py-1 first:border-t-0">
      <span className="min-w-0">
        <span className="block truncate text-sm text-fg">{action.summary.title}</span>
        <span className="block truncate text-xs text-fg-2">{`${action.summary.verb} · ${action.space.name}`}</span>
      </span>
      <Badge tone={TONE[status]}>{t(`assistant.action.status.${status}`)}</Badge>
    </li>
  );
}

/** Inserta las decididas ausentes según su fecha, para que la tarjeta no cambie de sitio al releer la lista. */
function withKept(open: ProposedAction[], kept: readonly ProposedAction[]) {
  const cards = [...open];
  for (const action of kept) {
    if (open.some((a) => a.action_id === action.action_id)) continue;
    const at = cards.findIndex((c) => c.created_at < action.created_at);
    cards.splice(at === -1 ? cards.length : at, 0, action);
  }
  return cards;
}

function Items({ query, all }: { query: ReturnType<typeof useProposalList>; all: boolean }) {
  const now = useNow(15_000);
  // Las decididas aquí siguen como tarjeta, con su resultado, hasta cambiar de vista, aunque la recarga periódica
  // de «Pendientes» ya no las traiga.
  const [decided, setDecided] = useState<readonly ProposedAction[]>([]);
  const items = query.data?.pages.flatMap((p) => p.items) ?? [];
  const isDecided = (a: ProposedAction) => decided.some((d) => d.action_id === a.action_id);
  const isCard = (a: ProposedAction) => statusOf(a, now) === "pending" || isDecided(a);
  // Las decididas se leen de la caché del elemento, donde la decisión deja su resultado (misma tarjeta, mismo estado).
  const latest = useQueries({
    queries: decided.map((d) => ({
      queryKey: pkeys.item(d.action_id),
      queryFn: ({ signal }: { signal: AbortSignal }) => getProposal(d.action_id, { signal }),
      retry: false,
      staleTime: 10_000,
    })),
  });
  const kept = decided.map((d, i) => latest[i]?.data ?? d);
  const cards = withKept(items.filter(isCard), kept);
  const rest = all ? items.filter((a) => !isCard(a)) : [];
  if (cards.length === 0 && rest.length === 0)
    return (
      <div className="grid gap-0.5 text-sm">
        <p className="font-medium text-fg">{t(all ? "assistant.inbox.emptyAll" : "assistant.inbox.empty")}</p>
        <p className="text-fg-2">{t("assistant.inbox.emptyHint")}</p>
      </div>
    );
  return (
    <div className="grid max-h-[28rem] min-w-0 gap-2 overflow-y-auto">
      {cards.map((a) => (
        <ProposalCard
          key={a.action_id}
          action={a}
          onDecide={() => setDecided((list) => (list.some((d) => d.action_id === a.action_id) ? list : [...list, a]))}
        />
      ))}
      {rest.length ? (
        <ul>
          {rest.map((a) => (
            <Row key={a.action_id} action={a} now={now} />
          ))}
        </ul>
      ) : null}
      {query.hasNextPage ? (
        <Button variant="ghost" disabled={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()}>
          {t("assistant.inbox.more")}
        </Button>
      ) : null}
    </div>
  );
}

export function ProposalInbox() {
  const [view, setView] = useState<"pending" | "all">("pending");
  const query = useProposalList(view === "pending" ? "pending" : undefined);
  const nothing = view === "pending" && !query.data?.pages.some((p) => p.items.length > 0);
  const body = () => {
    if (query.data) return <Items key={view} query={query} all={view === "all"} />;
    if (query.isError)
      return (
        <div role="alert">
          <ModuleNote
            title={t("assistant.inbox.loadError")}
            hint={t("assistant.inbox.loadErrorHint")}
            action={
              <Button variant="outline" disabled={query.isFetching} onClick={() => void query.refetch()}>
                <RotateCcw size={14} aria-hidden="true" />
                {t("state.retry")}
              </Button>
            }
          />
        </div>
      );
    return <RowsSkeleton rows={2} />;
  };
  return (
    <Module
      icon={ListChecks}
      title={t("assistant.inbox.title")}
      hint={t("assistant.inbox.hint")}
      className={cn(nothing && "max-lg:hidden")}
    >
      <Segmented
        label={t("assistant.inbox.view")}
        value={view}
        onChange={setView}
        options={[
          { value: "pending", label: t("assistant.inbox.pending") },
          { value: "all", label: t("assistant.inbox.all") },
        ]}
      />
      {body()}
    </Module>
  );
}
