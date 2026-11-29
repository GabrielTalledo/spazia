// Audiencia y correo de un aviso, con el alcance previsto antes de publicar (FE-29, FE-35, D-17).
import { ShieldCheck, TriangleAlert, Users } from "lucide-react";
import { useId } from "react";
import { Field } from "../../components/ui/Field";
import { t } from "../../i18n";
import { OptionGroup } from "../identity/OptionGroup";
import { Switch } from "../notifications/parts";
import { useAudiencePreview } from "./hooks";
import { audienceOf, type AudienceChoice, type Draft, type Errors } from "./model";
import { APPROVAL_THRESHOLD } from "./newsletterModel";
import { ONE_LINE } from "./parts";

type AudienceDraft = Pick<Draft, "audience" | "from" | "to" | "email">;

function Reach({ spaceId, draft }: { spaceId: string; draft: AudienceDraft }) {
  const audiencia = audienceOf(draft as Draft);
  const alcance = useAudiencePreview(spaceId, audiencia);
  if (!audiencia) return null;
  const a = alcance.data;
  const texto = alcance.isError
    ? t("comms.reach.failed")
    : !a
      ? t("comms.reach.calculating")
      : a.recipient_count === 0
        ? t("comms.reach.previewEmpty")
        : t(draft.email ? "comms.reach.preview" : "comms.reach.previewNoEmail", {
            recipients: a.recipient_count,
            email: a.email_count,
          });
  return (
    <div role="status" className="grid gap-1 rounded-control bg-accent-soft px-2 py-1.5 text-sm text-fg">
      <p className="num flex items-center gap-1.5">
        <Users size={14} aria-hidden="true" className="shrink-0 text-accent" />
        {texto}
      </p>
      {a && a.recipient_count > APPROVAL_THRESHOLD ? (
        <p className="flex items-start gap-1.5 text-xs text-fg-2">
          <ShieldCheck size={14} aria-hidden="true" className="shrink-0" />
          {t("news.largeAudience")}
        </p>
      ) : null}
      {draft.email && a?.over_budget ? (
        <p className="flex items-start gap-1.5 text-xs text-fg-2">
          <TriangleAlert size={14} aria-hidden="true" className="shrink-0" />
          {t("comms.reach.overBudget")}
        </p>
      ) : null}
    </div>
  );
}

export function AudienceFields({
  spaceId,
  draft,
  errors,
  locked,
  onChange,
  mode = "notice",
}: {
  spaceId: string;
  draft: AudienceDraft;
  errors: Errors;
  locked: boolean;
  onChange: (change: Partial<Draft>) => void;
  /** Un boletín siempre va a personas y por correo: sin la opción de solo tablero ni el interruptor. */
  mode?: "notice" | "newsletter";
}) {
  const id = useId();
  const notice = mode === "notice";
  const board = {
    value: "board" as const,
    label: t("comms.form.audience.board"),
    hint: t("comms.form.audience.boardHint"),
  };
  if (locked)
    return <p className="rounded-control bg-sunken px-2 py-1.5 text-sm text-fg-2">{t("comms.form.locked")}</p>;
  return (
    <div className="grid gap-2">
      <OptionGroup<AudienceChoice>
        label={t("comms.form.audience")}
        value={draft.audience}
        onChange={(audience) => onChange({ audience, ...(audience === "board" ? { email: false } : {}) })}
        columns={notice ? 3 : 2}
        options={[
          ...(notice ? [board] : []),
          { value: "space_users", label: t("comms.form.audience.users"), hint: t("comms.form.audience.usersHint") },
          {
            value: "reservation_range",
            label: t("comms.form.audience.range"),
            hint: t("comms.form.audience.rangeHint"),
          },
        ]}
      />
      {draft.audience === "reservation_range" ? (
        <div className="grid gap-1">
          <div className="grid gap-3 sm:grid-cols-2">
            {(["from", "to"] as const).map((campo) => (
              <Field key={campo} id={`${id}-${campo}`} label={t(`comms.form.${campo}`)}>
                <input
                  id={`${id}-${campo}`}
                  type="datetime-local"
                  className={ONE_LINE}
                  value={draft[campo]}
                  aria-invalid={Boolean(errors.range)}
                  aria-describedby={errors.range ? `${id}-range` : undefined}
                  onChange={(e) => onChange({ [campo]: e.target.value })}
                />
              </Field>
            ))}
          </div>
          {errors.range ? (
            <p id={`${id}-range`} className="text-xs text-critical-fg">
              {t(errors.range)}
            </p>
          ) : null}
        </div>
      ) : null}
      {notice ? (
        <div className="flex items-start justify-between gap-3">
          <div className="min-w-0">
            <p className="text-sm font-medium text-fg">{t("comms.form.email")}</p>
            <p id={`${id}-email`} className="text-xs text-fg-2">
              {t(errors.email ?? "comms.form.emailHint")}
            </p>
          </div>
          <Switch
            checked={draft.email}
            onChange={(email) => onChange({ email })}
            label={t("comms.form.email")}
            describedBy={`${id}-email`}
            disabled={draft.audience === "board"}
          />
        </div>
      ) : null}
      <Reach spaceId={spaceId} draft={draft} />
    </div>
  );
}
