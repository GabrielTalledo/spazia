// Selector «Partir de una plantilla» del alta de espacio (FE-81, SPEC-030 R6): rellena tipo, aforo, zona horaria y
// horario, y el servidor copia variables, alertas y reservas con `template_id`. Solo se ofrecen plantillas activas.
import { Field } from "../../components/ui/Field";
import { registerMessages, t } from "../../i18n";
import { assetsMessages } from "../../i18n/es/assets";
import { NativeSelect } from "./NativeSelect";
import { useTemplates, type SpaceTemplate } from "./TemplateApi";

registerMessages(assetsMessages);

export function TemplatePicker({
  value,
  archived,
  onPick,
}: {
  value: string;
  archived: boolean;
  onPick: (tpl: SpaceTemplate | null) => void;
}) {
  const list = useTemplates("active");
  const items = list.data ?? [];
  const chosen = items.find((x) => x.template_id === value);
  const hint = list.isPending
    ? t("templates.pick.loading")
    : list.isError
      ? t("templates.pick.error")
      : chosen
        ? t("templates.pick.applied", {
            name: chosen.name,
            variables: chosen.profile.variables.length,
            rules: chosen.profile.alert_rules.length,
          })
        : t("templates.pick.hint");
  return (
    <Field
      id="f-template"
      label={t("templates.pick.label")}
      hint={archived ? undefined : hint}
      error={archived ? t("templates.pick.archived") : undefined}
    >
      <NativeSelect
        id="f-template"
        value={value}
        disabled={list.isPending || list.isError}
        aria-invalid={archived || undefined}
        aria-describedby={archived ? "f-template-err" : "f-template-hint"}
        onChange={(e) => onPick(items.find((x) => x.template_id === e.target.value) ?? null)}
      >
        <option value="">{t("templates.pick.none")}</option>
        {items.map((x) => (
          <option key={x.template_id} value={x.template_id}>
            {x.name}
          </option>
        ))}
      </NativeSelect>
    </Field>
  );
}
