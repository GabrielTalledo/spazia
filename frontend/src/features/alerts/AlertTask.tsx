// Tarea de una alerta dentro de su detalle: muestra la enlazada con su estado o permite crearla (FE-21, RF-25).
import { KanbanSquare } from "lucide-react";
import { useState, type FormEvent } from "react";
import { Link } from "react-router";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t } from "../../i18n";
import { boardMessages } from "../../i18n/es/board";
import type { Priority, WorkLink } from "../board/api";
import { useAlertItems, useCreateFromAlert } from "../board/hooks";
import { PRIORITIES, PRIORITY, problemMessage, STATUS_KEY, type Message } from "../board/model";
import { Field, FIELD, Notice } from "../bookings/parts";
import { NativeSelect } from "../spaces/NativeSelect";

registerMessages(boardMessages);

interface Props {
  spaceId: string;
  alertId: string;
  defaultPriority: Priority;
}

export default function AlertTask({ spaceId, alertId, defaultPriority }: Props) {
  const query = useAlertItems(spaceId, alertId);
  const [open, setOpen] = useState(false);
  const [notice, setNotice] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const links = query.data ?? [];
  const canCreate = query.isSuccess && !links.some((l) => l.status !== "done");
  return (
    <section aria-labelledby="al-task" className="flex flex-col gap-2 border-t border-border pt-3">
      <h3 id="al-task" className="text-sm font-semibold text-fg">
        {t("board.alert.title")}
      </h3>
      {query.isPending ? (
        <Skeleton className="h-8" />
      ) : query.isError ? (
        <p className="text-sm text-fg-2">{t("board.alert.error")}</p>
      ) : links.length === 0 ? (
        <p className="text-sm text-fg-2">{t("board.alert.none")}</p>
      ) : (
        <Links links={links} spaceId={spaceId} />
      )}
      {notice ? <Notice kind={notice.kind} message={notice.message} /> : null}
      {!canCreate ? null : open ? (
        <CreateForm
          spaceId={spaceId}
          alertId={alertId}
          defaultPriority={defaultPriority}
          onCancel={() => setOpen(false)}
          onResult={(result) => {
            if (result.kind === "ok") setOpen(false);
            setNotice(result);
          }}
        />
      ) : (
        <Button variant="outline" className="self-start" onClick={() => setOpen(true)}>
          <KanbanSquare size={16} aria-hidden="true" />
          {t("board.alert.create")}
        </Button>
      )}
    </section>
  );
}

function Links({ links, spaceId }: { links: readonly WorkLink[]; spaceId: string }) {
  const { espacios } = useSpaces();
  const slug = espacios.find((e) => e.space_id === spaceId)?.slug;
  const space = slug ? `${SPACE_PARAM}=${encodeURIComponent(slug)}&` : "";
  return (
    <ul className="flex flex-col gap-1">
      {links.map((l) => (
        <li key={l.work_item_id} className="flex min-h-7 items-center gap-2 text-sm">
          <KanbanSquare size={14} aria-hidden="true" className="shrink-0 text-fg-2" />
          <Link
            to={`/ops/board?${space}task=${encodeURIComponent(l.work_item_id)}`}
            aria-label={t("board.alert.open", { title: l.title })}
            className="min-h-6 min-w-0 flex-1 truncate leading-6 text-accent underline underline-offset-2"
          >
            {l.title}
          </Link>
          <Badge tone={l.status === "done" ? "ok" : "accent"}>{t(STATUS_KEY[l.status])}</Badge>
        </li>
      ))}
    </ul>
  );
}

function CreateForm({
  spaceId,
  alertId,
  defaultPriority,
  onCancel,
  onResult,
}: Props & { onCancel: () => void; onResult: (r: { kind: "ok" | "error"; message: Message }) => void }) {
  const create = useCreateFromAlert(spaceId, alertId);
  const [title, setTitle] = useState("");
  const [priority, setPriority] = useState<Priority>(defaultPriority);
  const submit = (e: FormEvent) => {
    e.preventDefault();
    create.mutate(
      { title: title.trim() || undefined, priority },
      {
        onSuccess: () => onResult({ kind: "ok", message: { key: "board.created" } }),
        onError: (x) => onResult({ kind: "error", message: problemMessage(x) }),
      },
    );
  };
  return (
    <form onSubmit={submit} className="flex flex-col gap-2 rounded-control bg-sunken p-2">
      <Field id="at-title" label={t("board.alert.name")}>
        <input
          id="at-title"
          autoFocus
          className={FIELD}
          maxLength={120}
          value={title}
          onChange={(e) => setTitle(e.target.value)}
        />
      </Field>
      <Field id="at-priority" label={t("board.filter.priority")}>
        <NativeSelect id="at-priority" value={priority} onChange={(e) => setPriority(e.target.value as Priority)}>
          {PRIORITIES.map((p) => (
            <option key={p} value={p}>
              {t(PRIORITY[p].key)}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <div className="flex gap-2">
        <Button type="submit" disabled={create.isPending}>
          {t("board.alert.create")}
        </Button>
        <Button type="button" variant="ghost" onClick={onCancel}>
          {t("board.form.cancel")}
        </Button>
      </div>
    </form>
  );
}
