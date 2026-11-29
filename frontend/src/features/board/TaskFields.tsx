// Estado, prioridad, responsable, fecha límite y activo de la ficha; con la tarea hecha solo se puede reabrir (FE-15, FE-21).
import { useMe } from "../../app/useSession";
import { t } from "../../i18n";
import { Field, FIELD } from "../bookings/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { Priority, WorkItem, WorkItemDetail, WorkStatus } from "./api";
import { usePeople, type Person } from "./hooks";
import { PRIORITIES, PRIORITY, STATUS_KEY, STATUSES } from "./model";
import { AssetField } from "./AssetField";
import { AssigneeSelect } from "./parts";

export function TaskFields({
  item,
  spaceId,
  seen,
  busy,
  onChange,
}: {
  item: WorkItemDetail;
  spaceId: string;
  seen: readonly (Person | null)[];
  busy: boolean;
  onChange: (changes: Partial<WorkItem>) => void;
}) {
  const me = useMe();
  const assignee = item.assignee ? { id: item.assignee.app_user_id, name: item.assignee.display_name } : null;
  const people = usePeople([assignee, ...seen]);
  const locked = busy || item.status === "done";
  return (
    <div className="grid grid-cols-2 gap-2">
      <Field id="ts-status" label={t("board.detail.status")}>
        <NativeSelect
          id="ts-status"
          value={item.status}
          disabled={busy}
          onChange={(e) => onChange({ status: e.target.value as WorkStatus })}
        >
          {STATUSES.map((s) => (
            <option key={s} value={s}>
              {t(STATUS_KEY[s])}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Field id="ts-priority" label={t("board.filter.priority")}>
        <NativeSelect
          id="ts-priority"
          value={item.priority}
          disabled={locked}
          onChange={(e) => onChange({ priority: e.target.value as Priority })}
        >
          {PRIORITIES.map((p) => (
            <option key={p} value={p}>
              {t(PRIORITY[p].key)}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Field id="ts-assignee" label={t("board.detail.assignee")}>
        <AssigneeSelect
          id="ts-assignee"
          value={assignee?.id ?? ""}
          people={people}
          meId={me.user_id}
          disabled={locked}
          onChange={(v) => onChange({ assignee_id: v || null })}
        />
      </Field>
      <Field id="ts-due" label={t("board.detail.due")}>
        <input
          id="ts-due"
          type="date"
          className={FIELD}
          value={item.due_on ?? ""}
          disabled={locked}
          onChange={(e) => onChange({ due_on: e.target.value || null })}
        />
      </Field>
      <div className="col-span-2">
        <AssetField
          id="ts-asset"
          spaceId={spaceId}
          value={item.asset_id ?? ""}
          disabled={locked}
          onChange={(v) => onChange({ asset_id: v || null })}
        />
      </div>
    </div>
  );
}
