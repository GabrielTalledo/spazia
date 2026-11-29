// Lista de verificación de una tarea: marcar, agregar, renombrar y quitar mientras no esté hecha (FE-19).
import { Check, Pencil, Trash2 } from "lucide-react";
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { Checkbox } from "../../components/ui/Checkbox";
import { Progress } from "../../components/ui/Progress";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { FIELD, Notice } from "../bookings/parts";
import type { WorkCheck } from "./api";
import { useCheckActions, useChecks } from "./hooks";
import { problemMessage, statusOf, type Message } from "./model";

export function TaskChecks({ spaceId, itemId, locked }: { spaceId: string; itemId: string; locked: boolean }) {
  const query = useChecks(spaceId, itemId);
  const { add, update, remove } = useCheckActions(spaceId, itemId);
  const [label, setLabel] = useState("");
  const [error, setError] = useState<Message | null>(null);
  const checks = [...(query.data ?? [])].sort((a, b) => a.position - b.position);
  const done = checks.filter((c) => c.done).length;
  const onError = (e: unknown) => setError(statusOf(e) === 422 ? { key: "board.problem.limit" } : problemMessage(e));

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!label.trim()) return;
    setError(null);
    add.mutate(label.trim(), { onSuccess: () => setLabel(""), onError });
  };

  if (query.isPending) return <Skeleton className="h-24" />;
  return (
    <div className="flex flex-col gap-2">
      {checks.length ? (
        <>
          <div className="flex items-center gap-2">
            <Progress value={done} max={checks.length} aria-label={t("board.checks.progress")} className="flex-1" />
            <span className="num text-xs text-fg-2">{t("board.checks", { done, total: checks.length })}</span>
          </div>
          <ul className="flex flex-col">
            {checks.map((c) => (
              <Row
                key={c.check_id}
                check={c}
                locked={locked}
                onToggle={(v) => update.mutate({ checkId: c.check_id, done: v }, { onError })}
                onRename={(name) => update.mutate({ checkId: c.check_id, label: name }, { onError })}
                onRemove={() => remove.mutate(c.check_id, { onError })}
              />
            ))}
          </ul>
        </>
      ) : (
        <p className="text-sm text-fg-2">{t("board.checks.empty")}</p>
      )}
      {error ? <Notice kind="error" message={error} /> : null}
      {locked ? (
        <p className="text-xs text-fg-2">{t("board.checks.locked")}</p>
      ) : (
        <form onSubmit={submit} className="flex gap-2">
          <input
            className={cn(FIELD, "min-w-0 flex-1")}
            maxLength={120}
            aria-label={t("board.checks.add")}
            placeholder={t("board.checks.add")}
            value={label}
            onChange={(e) => setLabel(e.target.value)}
          />
          <Button type="submit" variant="outline" disabled={add.isPending || !label.trim()}>
            {t("board.checks.addAction")}
          </Button>
        </form>
      )}
    </div>
  );
}

interface RowProps {
  check: WorkCheck;
  locked: boolean;
  onToggle: (done: boolean) => void;
  onRename: (label: string) => void;
  onRemove: () => void;
}

function Row({ check, locked, onToggle, onRename, onRemove }: RowProps) {
  const [editing, setEditing] = useState(false);
  const id = `check-${check.check_id}`;
  return (
    <li className="flex min-h-8 items-center gap-2 border-b border-border py-0.5 last:border-b-0">
      <Checkbox id={id} checked={check.done} disabled={locked} onCheckedChange={(v) => onToggle(v === true)} />
      {editing ? (
        <RenameForm
          label={check.label}
          onDone={(name) => {
            setEditing(false);
            if (name && name !== check.label) onRename(name);
          }}
        />
      ) : (
        <>
          <label
            htmlFor={id}
            className={cn("min-w-0 flex-1 text-sm break-words text-fg", check.done && "text-fg-2 line-through")}
          >
            {check.label}
          </label>
          {check.done_by ? <span className="text-xs text-fg-2">{check.done_by.display_name}</span> : null}
          {locked ? null : (
            <>
              <Button
                variant="ghost"
                size="icon"
                aria-label={t("board.checks.rename", { label: check.label })}
                onClick={() => setEditing(true)}
              >
                <Pencil size={14} aria-hidden="true" />
              </Button>
              <Button
                variant="ghost"
                size="icon"
                aria-label={t("board.checks.remove", { label: check.label })}
                onClick={onRemove}
              >
                <Trash2 size={14} aria-hidden="true" />
              </Button>
            </>
          )}
        </>
      )}
    </li>
  );
}

function RenameForm({ label, onDone }: { label: string; onDone: (name: string) => void }) {
  const [draft, setDraft] = useState(label);
  return (
    <form
      className="flex flex-1 gap-1"
      onSubmit={(e) => {
        e.preventDefault();
        onDone(draft.trim());
      }}
    >
      <input
        autoFocus
        className={cn(FIELD, "min-w-0 flex-1")}
        maxLength={120}
        aria-label={t("board.checks.rename", { label })}
        value={draft}
        onChange={(e) => setDraft(e.target.value)}
      />
      <Button type="submit" variant="outline" size="icon" aria-label={t("board.checks.renameSave")}>
        <Check size={14} aria-hidden="true" />
      </Button>
    </form>
  );
}
