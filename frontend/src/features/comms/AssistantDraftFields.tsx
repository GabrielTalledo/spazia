// Campos del pedido de redacción y su validación: el hecho, la audiencia y, para reservas, el rango en hora de Lima.
import { useId } from "react";
import type { components } from "../../api/schema";
import { Field } from "../../components/ui/Field";
import { Textarea } from "../../components/ui/Textarea";
import { t } from "../../i18n";
import type { DraftProblems } from "./draftProblems";
import { NativeSelect } from "../spaces/NativeSelect";
import { fromLocalInput, validRange } from "./model";
import { ONE_LINE } from "./parts";

type Request = components["schemas"]["AssistantDraftRequest"];
export interface DraftRequest {
  summary: string;
  audience: Request["audience"];
  from: string;
  to: string;
}

export const emptyRequest: DraftRequest = { summary: "", audience: "space_users", from: "", to: "" };

/** Cuerpo del contrato, o `null` si todavía falta algo. */
export function requestOf(kind: Request["kind"], value: DraftRequest): Request | null {
  const summary = value.summary.trim();
  const needsRange = value.audience === "reservation_range" || Boolean(value.from || value.to);
  if (!summary || (needsRange && !validRange(value.from, value.to))) return null;
  const range = needsRange ? { starts_at: fromLocalInput(value.from), ends_at: fromLocalInput(value.to) } : {};
  return { kind, audience: value.audience, fact: { summary, ...range } };
}

interface Props {
  value: DraftRequest;
  checked: boolean;
  /** Motivos que el servidor dio por campo en el último intento. */
  problems?: DraftProblems;
  onChange: (value: DraftRequest) => void;
}

export function DraftFields({ value, checked, problems = {}, onChange }: Props) {
  const ids = useId();
  const set = (change: Partial<DraftRequest>) => onChange({ ...value, ...change });
  const needsRange = value.audience === "reservation_range" || Boolean(value.from || value.to);
  const rangeError =
    checked && needsRange && !validRange(value.from, value.to) ? "assistant.draft.rangeError" : problems.range;
  const summaryError = checked && !value.summary.trim() ? "assistant.draft.summaryError" : problems.summary;
  return (
    <div className="grid gap-3">
      <Field
        id={`${ids}-sum`}
        label={t("assistant.draft.summary")}
        hint={t("assistant.draft.summaryHint")}
        error={summaryError ? t(summaryError) : undefined}
      >
        <Textarea
          id={`${ids}-sum`}
          maxLength={300}
          required
          value={value.summary}
          aria-invalid={Boolean(summaryError)}
          aria-describedby={`${ids}-sum-hint ${ids}-sum-err`}
          onChange={(e) => set({ summary: e.target.value })}
        />
      </Field>
      <Field
        id={`${ids}-aud`}
        label={t("assistant.draft.audience")}
        error={problems.audience ? t(problems.audience) : undefined}
      >
        <NativeSelect
          id={`${ids}-aud`}
          aria-invalid={Boolean(problems.audience)}
          aria-describedby={`${ids}-aud-err`}
          value={value.audience}
          onChange={(e) => set({ audience: e.target.value as Request["audience"] })}
        >
          <option value="space_users">{t("assistant.draft.audienceUsers")}</option>
          <option value="reservation_range">{t("assistant.draft.audienceRange")}</option>
        </NativeSelect>
      </Field>
      <div className="grid gap-3 sm:grid-cols-2">
        {(["from", "to"] as const).map((edge) => (
          <Field
            key={edge}
            id={`${ids}-${edge}`}
            label={t(`assistant.draft.${edge}`)}
            error={edge === "to" && rangeError ? t(rangeError) : undefined}
          >
            <input
              id={`${ids}-${edge}`}
              type="datetime-local"
              className={ONE_LINE}
              value={value[edge]}
              aria-invalid={Boolean(rangeError)}
              aria-describedby={`${ids}-to-err`}
              onChange={(e) => set({ [edge]: e.target.value })}
            />
          </Field>
        ))}
      </div>
    </div>
  );
}
