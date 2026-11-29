// Alta de una tarea en una hoja lateral con lista de verificación inicial (FE-15, FE-19). Base: `JobEditor` del
// prototipo.
import { useState, type FormEvent } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { useMe } from "../../app/useSession";
import { Button } from "../../components/ui/Button";
import { Sheet, SheetContent, SheetDescription, SheetHeader, SheetTitle } from "../../components/ui/Sheet";
import { Textarea } from "../../components/ui/Textarea";
import { t } from "../../i18n";
import { describedBy, Field, FIELD, Notice } from "../bookings/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { Priority, WorkItem } from "./api";
import { useCreateItem, usePeople, type Person } from "./hooks";
import { parseChecks, PRIORITIES, PRIORITY, problemMessage, statusOf, type Message } from "./model";
import { AssetField, assetProblem } from "./AssetField";
import { AssigneeSelect } from "./parts";

interface Draft {
  title: string;
  details: string;
  priority: Priority;
  assignee: string;
  due: string;
  asset: string;
  checks: string;
}

const EMPTY: Draft = { title: "", details: "", priority: "medium", assignee: "", due: "", asset: "", checks: "" };

function toBody(d: Draft, checks: string[]): WorkItem {
  return {
    title: d.title.trim(),
    description: d.details.trim() || undefined,
    status: "todo",
    priority: d.priority,
    assignee_id: d.assignee || null,
    due_on: d.due || null,
    asset_id: d.asset || null,
    checks: checks.length ? checks : undefined,
  };
}

interface Props {
  spaces: readonly SpaceSummary[];
  initialSpace: string;
  seen: readonly (Person | null)[];
  onClose: () => void;
  onCreated: () => void;
}

export function TaskForm({ spaces, initialSpace, seen, onClose, onCreated }: Props) {
  const create = useCreateItem();
  const [spaceId, setSpaceId] = useState(initialSpace);
  const [draft, setDraft] = useState(EMPTY);
  const [tried, setTried] = useState(false);
  const [error, setError] = useState<Message | null>(null);
  const checks = parseChecks(draft.checks);
  const titleError = tried && !draft.title.trim();
  const set = (changes: Partial<Draft>) => setDraft((d) => ({ ...d, ...changes }));

  const submit = (e: FormEvent) => {
    e.preventDefault();
    setTried(true);
    setError(null);
    if (!draft.title.trim() || !checks) {
      document.getElementById(draft.title.trim() ? "tf-checks" : "tf-title")?.focus();
      return;
    }
    create.mutate(
      { spaceId, body: toBody(draft, checks) },
      {
        onSuccess: onCreated,
        onError: (x) =>
          setError(
            assetProblem(x) ??
              (statusOf(x) === 422 && draft.assignee ? { key: "board.problem.assignee" } : problemMessage(x)),
          ),
      },
    );
  };

  return (
    <Sheet open onOpenChange={(o) => !o && onClose()}>
      <SheetContent>
        <SheetHeader>
          <SheetTitle>{t("board.form.title")}</SheetTitle>
          <SheetDescription>{t("board.form.description")}</SheetDescription>
        </SheetHeader>
        <form noValidate onSubmit={submit} className="flex flex-col gap-3 overflow-y-auto p-(--pad-card)">
          {spaces.length > 1 ? (
            <Field id="tf-space" label={t("board.filter.space")}>
              <NativeSelect
                id="tf-space"
                value={spaceId}
                onChange={(e) => {
                  // Un activo es de un solo espacio (R2): al cambiar de espacio se quita la elección.
                  setSpaceId(e.target.value);
                  set({ asset: "" });
                }}
              >
                {spaces.map((s) => (
                  <option key={s.space_id} value={s.space_id}>
                    {s.name}
                  </option>
                ))}
              </NativeSelect>
            </Field>
          ) : null}
          <Fields draft={draft} set={set} titleError={titleError} checksError={tried && !checks} seen={seen} />
          <AssetField id="tf-asset" spaceId={spaceId} value={draft.asset} onChange={(asset) => set({ asset })} />
          {error ? <Notice kind="error" message={error} /> : null}
          <div className="flex justify-end gap-2">
            <Button type="button" variant="ghost" onClick={onClose}>
              {t("board.form.cancel")}
            </Button>
            <Button type="submit" disabled={create.isPending}>
              {t("board.form.create")}
            </Button>
          </div>
        </form>
      </SheetContent>
    </Sheet>
  );
}

function Fields({
  draft,
  set,
  titleError,
  checksError,
  seen,
}: {
  draft: Draft;
  set: (changes: Partial<Draft>) => void;
  titleError: boolean;
  checksError: boolean;
  seen: readonly (Person | null)[];
}) {
  const me = useMe();
  const people = usePeople(seen);
  return (
    <>
      <Field
        id="tf-title"
        label={t("board.form.name")}
        hint={t("board.form.nameHint")}
        error={titleError ? { key: "board.form.nameError" } : null}
      >
        <input
          id="tf-title"
          className={FIELD}
          maxLength={120}
          required
          value={draft.title}
          aria-invalid={titleError}
          aria-describedby={describedBy("tf-title", true, titleError)}
          onChange={(e) => set({ title: e.target.value })}
        />
      </Field>
      <Field id="tf-details" label={t("board.form.details")}>
        <Textarea
          id="tf-details"
          maxLength={2000}
          value={draft.details}
          onChange={(e) => set({ details: e.target.value })}
        />
      </Field>
      <div className="grid grid-cols-2 gap-3">
        <Field id="tf-priority" label={t("board.filter.priority")}>
          <NativeSelect
            id="tf-priority"
            value={draft.priority}
            onChange={(e) => set({ priority: e.target.value as Priority })}
          >
            {PRIORITIES.map((p) => (
              <option key={p} value={p}>
                {t(PRIORITY[p].key)}
              </option>
            ))}
          </NativeSelect>
        </Field>
        <Field id="tf-due" label={t("board.detail.due")}>
          <input
            id="tf-due"
            type="date"
            className={FIELD}
            value={draft.due}
            onChange={(e) => set({ due: e.target.value })}
          />
        </Field>
      </div>
      <Field id="tf-assignee" label={t("board.detail.assignee")}>
        <AssigneeSelect
          id="tf-assignee"
          value={draft.assignee}
          people={people}
          meId={me.user_id}
          onChange={(assignee) => set({ assignee })}
        />
      </Field>
      <Field
        id="tf-checks"
        label={t("board.form.checks")}
        hint={t("board.form.checksHint")}
        error={checksError ? { key: "board.form.checksError" } : null}
      >
        <Textarea
          id="tf-checks"
          value={draft.checks}
          aria-invalid={checksError}
          aria-describedby={describedBy("tf-checks", true, checksError)}
          onChange={(e) => set({ checks: e.target.value })}
        />
      </Field>
    </>
  );
}
