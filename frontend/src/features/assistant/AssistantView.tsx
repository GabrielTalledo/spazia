// Vista «Asistente» (/assistant, FE-74, FE-84, FE-85, RF-17): conversación con cifras respaldadas por datos, cupo o
// presupuesto, avisos del proveedor externo y modo sin IA con consultas guiadas. Importa y mejora la funcionalidad
// «asistente» del MVP (DLT-029); la estructura de cabecera y módulos sigue las demás vistas del panel.
import { Bot, History, TriangleAlert } from "lucide-react";
import { useCallback, useMemo, useState } from "react";
import { useSearchParams } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { assistantMessages } from "../../i18n/es/assistant";
import { cn } from "../../lib/cn";
import { useVariables } from "../../routes/panel/hooks/usePanelData";
import { Module } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { ChatPanel } from "./ChatPanel";
import { ConversationList } from "./ConversationList";
import { GuidedPanel } from "./GuidedPanel";
import { useQuota } from "./hooks";
import { Disclosure, ModeBanner } from "./Notices";
import type { Lookup } from "./present";
import { ProposalInbox } from "./proposals/ProposalInbox";
import { QuotaCard } from "./QuotaCard";
import { modeOf } from "./quota";
import { Thread } from "./Thread";
import { useTurn } from "./useTurn";

registerMessages(assistantMessages);

export default function AssistantView() {
  const [params, setParams] = useSearchParams();
  const { espacios, status } = useSpaces();
  const space = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0] ?? null;
  const spaceId = space?.space_id ?? "";
  const quota = useQuota(spaceId, Boolean(spaceId));
  const variables = useVariables(spaceId);
  const [selected, setSelected] = useState<string | null>(null);
  const [historyOpen, setHistoryOpen] = useState(false);
  const assistant = useTurn(spaceId, setSelected);

  const lookup: Lookup = useMemo(() => {
    const byCode = new Map((variables.data ?? []).map((v) => [v.code, { unit: v.unit, digits: v.precision ?? 1 }]));
    return (code) => byCode.get(code);
  }, [variables.data]);
  const codes = (variables.data ?? []).filter((v) => v.enabled).map((v) => v.code);
  const mode = quota.data ? modeOf(quota.data) : null;

  const { clear } = assistant;
  const select = useCallback(
    (id: string | null) => {
      clear();
      setSelected(id);
      setHistoryOpen(false);
    },
    [clear],
  );

  // Un turno fallido por un tope se sigue viendo al pasar al modo sin IA.
  const showThread = selected !== null || assistant.turn.status !== "idle";

  const main = () => {
    if (status === "pending" || (spaceId && quota.isPending))
      return (
        <div role="status" className="grid gap-2">
          <span className="sr-only">{t("assistant.loading")}</span>
          <Skeleton className="h-16" />
          <Skeleton className="h-96" />
        </div>
      );
    if (!quota.data || !mode)
      return (
        <EmptyState
          icon={TriangleAlert}
          title={t("assistant.quota.unavailable")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void quota.refetch()}>{t("state.retry")}</Button>}
        />
      );
    if (mode.canAsk)
      return <ChatPanel conversationId={selected} assistant={assistant} role={quota.data.role} lookup={lookup} />;
    return (
      <>
        <ModeBanner mode={mode} resetsAt={quota.data.resets_at} />
        <GuidedPanel spaceId={spaceId} variables={codes} lookup={lookup} />
        {showThread ? (
          <Module icon={History} title={t("assistant.chat.label")} className="h-[28rem]">
            <Thread
              conversationId={selected}
              turn={assistant.turn}
              lookup={lookup}
              onRetry={() => void assistant.send(assistant.turn.question, assistant.turn.conversationId)}
              empty={null}
            />
            <Disclosure />
          </Module>
        ) : null}
      </>
    );
  };

  return (
    <section className="flex min-h-0 flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-2">
        <div className="min-w-0 flex-1 basis-64">
          <h1 className="text-title font-semibold text-fg">{t("assistant.title")}</h1>
          <p className="text-sm text-fg-2">{t("assistant.subtitle")}</p>
        </div>
        {espacios.length > 1 ? (
          <label className="flex items-center gap-2 text-sm text-fg-2">
            {t("assistant.space")}
            <NativeSelect
              className="w-56"
              value={space?.slug ?? ""}
              onChange={(event) => {
                select(null);
                setParams((p) => new URLSearchParams({ ...Object.fromEntries(p), [SPACE_PARAM]: event.target.value }), {
                  replace: true,
                });
              }}
            >
              {espacios.map((e) => (
                <option key={e.space_id} value={e.slug}>
                  {e.name}
                </option>
              ))}
            </NativeSelect>
          </label>
        ) : null}
      </header>
      {status === "success" && !space ? (
        <EmptyState icon={Bot} title={t("assistant.noSpace.title")} hint={t("assistant.noSpace.hint")} />
      ) : (
        <div className="grid items-start gap-(--gap) lg:grid-cols-[minmax(0,1fr)_minmax(260px,300px)]">
          <div className="order-2 grid min-w-0 gap-(--gap) lg:order-1">{main()}</div>
          <aside className="order-1 grid min-w-0 gap-(--gap) lg:order-2">
            <QuotaCard quota={quota.data} error={quota.isError} />
            <ProposalInbox />
            <Button
              variant="outline"
              className="lg:hidden"
              aria-expanded={historyOpen}
              onClick={() => setHistoryOpen((open) => !open)}
            >
              <History size={14} aria-hidden="true" />
              {t(historyOpen ? "assistant.history.hide" : "assistant.history.show")}
            </Button>
            <Module
              icon={History}
              title={t("assistant.history.title")}
              className={cn("lg:flex", historyOpen ? "motion-fade" : "hidden")}
            >
              <ConversationList selected={selected} onSelect={select} />
            </Module>
          </aside>
        </div>
      )}
    </section>
  );
}
