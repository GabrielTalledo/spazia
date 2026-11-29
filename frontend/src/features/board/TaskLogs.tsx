// Comentarios fechados, con autor y sin edición, e historial en línea de tiempo de una tarea (DLT-019, FE-19).
// Base: `RunTimeline` del prototipo (lista ordenada con marca por paso).
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { Textarea } from "../../components/ui/Textarea";
import { t } from "../../i18n";
import { Notice } from "../bookings/parts";
import { usePages } from "../comms/pages";
import { Avatar } from "../identity/Avatar";
import { formatDay, formatLima } from "../tasks/format";
import { itemUrl, type WorkComment, type WorkEvent } from "./api";
import { bkeys, useAddComment } from "./hooks";
import { EVENT_KEY, eventValue, problemMessage, type Message } from "./model";
import { MoreButton } from "./parts";

export function TaskComments({ spaceId, itemId }: { spaceId: string; itemId: string }) {
  const pages = usePages<WorkComment>(bkeys.comments(spaceId, itemId), `${itemUrl(spaceId, itemId)}/comments`);
  if (pages.isPending) return <Skeleton className="h-24" />;
  const comments = [...pages.items].sort((a, b) => a.created_at.localeCompare(b.created_at));
  return (
    <div className="flex flex-col gap-2">
      {comments.length ? (
        <ul className="flex flex-col gap-2">
          {comments.map((c) => (
            <li key={c.comment_id} className="motion-fade flex gap-2 starting:opacity-0">
              <Avatar id={c.author.app_user_id} name={c.author.display_name} size="sm" />
              <div className="min-w-0 flex-1 rounded-control bg-sunken p-2">
                <p className="text-xs text-fg-2">
                  <span className="font-medium text-fg">{c.author.display_name}</span>{" "}
                  <time dateTime={c.created_at} className="num">
                    {formatLima(c.created_at)}
                  </time>
                </p>
                <p className="text-sm break-words whitespace-pre-line text-fg">{c.body}</p>
              </div>
            </li>
          ))}
        </ul>
      ) : (
        <p className="text-sm text-fg-2">{t("board.comments.empty")}</p>
      )}
      <MoreButton more={pages.hasNextPage} busy={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()} />
      <CommentForm spaceId={spaceId} itemId={itemId} />
    </div>
  );
}

function CommentForm({ spaceId, itemId }: { spaceId: string; itemId: string }) {
  const add = useAddComment(spaceId, itemId);
  const [body, setBody] = useState("");
  const [error, setError] = useState<Message | null>(null);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!body.trim()) return;
    setError(null);
    add.mutate(body.trim(), { onSuccess: () => setBody(""), onError: (x) => setError(problemMessage(x)) });
  };
  return (
    <form onSubmit={submit} className="flex flex-col gap-1">
      <Textarea
        aria-label={t("board.comments.add")}
        placeholder={t("board.comments.add")}
        maxLength={1000}
        value={body}
        onChange={(e) => setBody(e.target.value)}
      />
      {error ? <Notice kind="error" message={error} /> : null}
      <div className="flex items-center justify-between gap-2">
        <p className="text-xs text-fg-2">{t("board.comments.note")}</p>
        <Button type="submit" disabled={add.isPending || !body.trim()}>
          {t("board.comments.send")}
        </Button>
      </div>
    </form>
  );
}

const say = (v: Message | string) => {
  if (typeof v !== "string") return t(v.key);
  return /^\d{4}-\d{2}-\d{2}$/.test(v) ? formatDay(v) : v;
};

export function eventDetail(e: Pick<WorkEvent, "kind" | "from" | "to">): string | null {
  const from = eventValue(e.kind, e.from);
  const to = eventValue(e.kind, e.to);
  return from === null || to === null ? null : t("board.history.change", { from: say(from), to: say(to) });
}

export function TaskTimeline({ spaceId, itemId }: { spaceId: string; itemId: string }) {
  const pages = usePages<WorkEvent>(bkeys.events(spaceId, itemId), `${itemUrl(spaceId, itemId)}/events`);
  if (pages.isPending) return <Skeleton className="h-24" />;
  if (!pages.items.length) return <p className="text-sm text-fg-2">{t("board.history.empty")}</p>;
  return (
    <div className="flex flex-col gap-2">
      <ol aria-label={t("board.tabs.history")} className="ml-1 flex flex-col border-l border-border">
        {pages.items.map((e) => {
          const detail = eventDetail(e);
          return (
            <li key={e.event_id} className="relative pb-2 pl-4 last:pb-0">
              <span aria-hidden="true" className="absolute top-1.5 -left-1 size-2 rounded-full bg-accent" />
              <p className="text-sm text-fg">
                <span className="font-medium">{e.actor?.display_name ?? t("board.history.platform")}</span>{" "}
                {t(EVENT_KEY[e.kind])}
              </p>
              {detail ? <p className="text-xs break-words text-fg-2">{detail}</p> : null}
              <time dateTime={e.created_at} className="num block text-xs text-fg-2">
                {formatLima(e.created_at)}
              </time>
            </li>
          );
        })}
      </ol>
      <MoreButton more={pages.hasNextPage} busy={pages.isFetchingNextPage} onClick={() => void pages.fetchNextPage()} />
    </div>
  );
}
