// Qué se publica: contenido y detalle (fijos al crear), espacios con datos públicos y variables (FE-90).
import { Link } from "react-router";
import { useSpaces } from "../../app/useSpaces";
import { t } from "../../i18n";
import type { Errors } from "../comms/model";
import { OptionGroup } from "../identity/OptionGroup";
import { usePublicSpaces, useVariableChoices } from "./api";
import { CheckList } from "./CheckList";
import type { DatasetDraft, DatasetKind, Granularity } from "./model";

export interface DraftProps {
  draft: DatasetDraft;
  errors: Errors;
  onChange: (change: Partial<DatasetDraft>) => void;
}

export function ContentFields({ draft, errors, onChange, isNew }: DraftProps & { isNew: boolean }) {
  const { espacios } = useSpaces();
  const { spaces, loading } = usePublicSpaces(espacios);
  const variables = useVariableChoices(draft.spaces);
  return (
    <>
      {isNew ? (
        <>
          <OptionGroup<DatasetKind>
            label={t("od.form.kind")}
            value={draft.kind}
            columns={2}
            onChange={(kind) => onChange({ kind })}
            options={[
              { value: "environment", label: t("od.kind.environment"), hint: t("od.kind.environmentHint") },
              { value: "occupancy", label: t("od.kind.occupancy"), hint: t("od.kind.occupancyHint") },
            ]}
          />
          <OptionGroup<Granularity>
            label={t("od.granularity")}
            value={draft.granularity}
            columns={2}
            onChange={(granularity) => onChange({ granularity })}
            options={[
              { value: "hour", label: t("od.granularity.hour"), hint: t("od.granularity.hourHint") },
              { value: "day", label: t("od.granularity.day"), hint: t("od.granularity.dayHint") },
            ]}
          />
        </>
      ) : (
        <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-4 gap-y-1 rounded-control bg-sunken px-2 py-1.5 text-sm">
          <dt className="text-fg-2">{t("od.form.kind")}</dt>
          <dd className="text-fg">{t(`od.kind.${draft.kind}`)}</dd>
          <dt className="text-fg-2">{t("od.granularity")}</dt>
          <dd className="text-fg">{t(`od.granularity.${draft.granularity}`)}</dd>
        </dl>
      )}
      <CheckList
        legend={t("od.form.spaces")}
        hint={t("od.form.spacesHint")}
        empty={t("od.form.noSpaces")}
        selected={draft.spaces}
        error={errors.spaces && t(errors.spaces)}
        onChange={(next) => onChange({ spaces: next })}
        items={spaces.map((s) => ({
          value: s.space_id,
          label: s.name,
          blocked: s.open || loading ? undefined : t("od.form.spaceOff"),
        }))}
      />
      {!loading && !spaces.some((s) => s.open) ? (
        <Link className="justify-self-start text-sm font-medium underline" to="/admin/spaces">
          {t("od.form.manageSpaces")}
        </Link>
      ) : null}
      {draft.kind === "environment" ? (
        <CheckList
          legend={t("od.form.variables")}
          empty={t("od.form.noVariables")}
          selected={draft.variables}
          error={errors.variables && t(errors.variables)}
          onChange={(next) => onChange({ variables: next })}
          items={variables.map((v) => ({ value: v.code, label: v.name }))}
        />
      ) : null}
    </>
  );
}
