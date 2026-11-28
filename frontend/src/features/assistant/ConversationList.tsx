// Conversaciones propias (FE-74, SPEC-019 R14): lista paginada, nueva conversación y borrado con confirmación.
// Importada del MVP (asistente/ConversationList, DLT-029).
import { Plus, Trash2 } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Dialog } from "../identity/Dialog";
import type { Conversation } from "./api";
import { useConversations, useDeleteConversation } from "./hooks";
import { day } from "./present";

interface Props {
  selected: string | null;
  onSelect: (id: string | null) => void;
  disableNew?: boolean;
}

const titleOf = (c: Conversation) => c.title?.trim() || t("assistant.history.untitled");

export function ConversationList({ selected, onSelect, disableNew }: Props) {
  const list = useConversations();
  const remove = useDeleteConversation();
  const [target, setTarget] = useState<Conversation | null>(null);
  const items = list.data?.pages.flatMap((p) => p.items) ?? [];

  const confirm = () => {
    if (!target) return;
    remove.mutate(target.conversation_id, {
      onSuccess: () => {
        if (target.conversation_id === selected) onSelect(null);
        setTarget(null);
      },
    });
  };

  return (
    <div className="grid gap-2">
      <Button variant="outline" disabled={disableNew} onClick={() => onSelect(null)}>
        <Plus size={14} aria-hidden="true" />
        {t("assistant.history.new")}
      </Button>
      {list.isPending ? (
        <div aria-hidden="true" className="grid gap-1">
          {[0, 1, 2].map((i) => (
            <Skeleton key={i} className="h-8" />
          ))}
        </div>
      ) : null}
      {list.isError ? <p className="text-sm text-critical-fg">{t("assistant.history.error")}</p> : null}
      {list.isSuccess && items.length === 0 ? (
        <p className="text-sm text-fg-3">{t("assistant.history.empty")}</p>
      ) : null}
      <ul className="grid max-h-72 gap-0.5 overflow-y-auto lg:max-h-[45vh]">
        {items.map((c) => {
          const current = c.conversation_id === selected;
          return (
            <li key={c.conversation_id} className="flex min-w-0 items-center gap-1">
              <button
                type="button"
                aria-current={current ? "true" : undefined}
                onClick={() => onSelect(c.conversation_id)}
                className={cn(
                  "min-w-0 flex-1 rounded-control px-2 py-1 text-left transition-colors duration-(--dur-fast) hover:bg-hover",
                  current ? "bg-accent-soft" : "",
                )}
              >
                <span className={cn("block truncate text-sm", current ? "font-medium text-fg" : "text-fg-2")}>
                  {titleOf(c)}
                </span>
                <span className="num block text-xs text-fg-3">{day(c.created_at)}</span>
              </button>
              <Button
                variant="ghost"
                size="icon"
                aria-label={t("assistant.history.delete", { title: titleOf(c) })}
                onClick={() => {
                  remove.reset();
                  setTarget(c);
                }}
              >
                <Trash2 size={14} aria-hidden="true" />
              </Button>
            </li>
          );
        })}
      </ul>
      {list.hasNextPage ? (
        <Button variant="ghost" disabled={list.isFetchingNextPage} onClick={() => void list.fetchNextPage()}>
          {t("assistant.history.more")}
        </Button>
      ) : null}
      <Dialog
        open={target !== null}
        title={t("assistant.delete.title")}
        description={t("assistant.delete.hint")}
        onClose={() => setTarget(null)}
        footer={
          <>
            <Button variant="outline" onClick={() => setTarget(null)}>
              {t("assistant.delete.cancel")}
            </Button>
            <Button disabled={remove.isPending} onClick={confirm}>
              {t("assistant.delete.confirm")}
            </Button>
          </>
        }
      >
        {remove.isError ? (
          <p role="alert" className="text-sm text-critical-fg">
            {t("assistant.delete.error")}
          </p>
        ) : null}
      </Dialog>
    </div>
  );
}
