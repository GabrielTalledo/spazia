// Editor de una plantilla: los datos variables se insertan con botones, sin escribir su nombre interno (FE-33).
import { useId, useRef, useState } from "react";
import { ProblemError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t, type Key } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import { Toast } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { MessageTemplate, NoticeKind, TemplateWrite } from "./api";
import { useTemplateActions } from "./hooks";
import { KIND_LABEL, KINDS, validateTemplate, VARIABLES, variableLabel, type Errors } from "./model";
import { AREA, Box, ONE_LINE } from "./parts";

const failure = (e: unknown): Key => {
  if (e instanceof ProblemError && e.problem.code === "template_name_taken") return "comms.tpl.err.nameTaken";
  if (e instanceof ProblemError && e.problem.code === "unknown_variable") return "comms.tpl.err.unknown";
  return e instanceof ProblemError && e.status === 403 ? "comms.err.denied" : "comms.err.save";
};

export function TemplateForm({
  spaceId,
  template,
  onClose,
  onDone,
}: {
  spaceId: string;
  template: MessageTemplate | null;
  onClose: () => void;
  onDone: (text: string) => void;
}) {
  const id = useId();
  const area = useRef<HTMLTextAreaElement>(null);
  const [v, setV] = useState<TemplateWrite>({
    name: template?.name ?? "",
    kind: template?.kind ?? "closure",
    title_template: template?.title_template ?? "",
    body_template: template?.body_template ?? "",
  });
  const [errors, setErrors] = useState<Errors>({});
  const [borrar, setBorrar] = useState(false);
  const { save, remove } = useTemplateActions(spaceId);
  const set = (cambio: Partial<TemplateWrite>) => setV((x) => ({ ...x, ...cambio }));
  const insertar = (nombre: string) => {
    const campo = area.current;
    if (!campo) return;
    campo.setRangeText(`{{${nombre}}}`, campo.selectionStart, campo.selectionEnd, "end");
    set({ body_template: campo.value });
    campo.focus();
  };
  const guardar = () => {
    const e = validateTemplate(v);
    setErrors(e);
    if (Object.keys(e).length) return;
    save.mutate({ templateId: template?.template_id, body: v }, { onSuccess: () => onDone(t("comms.tpl.saved")) });
  };
  const aria = (campo: string) => ({
    id: `${id}-${campo}`,
    "aria-invalid": Boolean(errors[campo]),
    "aria-describedby": `${id}-${campo}-err`,
  });
  const error = (campo: string) => (errors[campo] ? t(errors[campo]) : undefined);
  const fallo = save.error ?? remove.error;

  return (
    <Box title={t(template ? "comms.tpl.edit" : "comms.tpl.new")}>
      <form
        noValidate
        className="grid gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          guardar();
        }}
      >
        <div className="grid gap-3 sm:grid-cols-[minmax(0,1fr)_12rem]">
          <Field id={`${id}-name`} label={t("comms.tpl.name")} error={error("name")}>
            <input
              {...aria("name")}
              className={ONE_LINE}
              maxLength={80}
              value={v.name}
              onChange={(e) => set({ name: e.target.value })}
            />
          </Field>
          <Field id={`${id}-kind`} label={t("comms.form.kind")}>
            <NativeSelect
              id={`${id}-kind`}
              value={v.kind}
              onChange={(e) => set({ kind: e.target.value as NoticeKind })}
            >
              {KINDS.map((k) => (
                <option key={k} value={k}>
                  {t(KIND_LABEL[k])}
                </option>
              ))}
            </NativeSelect>
          </Field>
        </div>
        <Field id={`${id}-title_template`} label={t("comms.tpl.title")} error={error("title_template")}>
          <input
            {...aria("title_template")}
            className={ONE_LINE}
            maxLength={160}
            value={v.title_template}
            onChange={(e) => set({ title_template: e.target.value })}
          />
        </Field>
        <Field id={`${id}-body_template`} label={t("comms.tpl.body")} error={error("body_template")}>
          <textarea
            {...aria("body_template")}
            ref={area}
            className={AREA}
            maxLength={2400}
            value={v.body_template}
            onChange={(e) => set({ body_template: e.target.value })}
          />
        </Field>
        <div role="group" aria-labelledby={`${id}-ins`} className="grid gap-1">
          <p id={`${id}-ins`} className="text-sm font-medium text-fg">
            {t("comms.tpl.insert")}
          </p>
          <div className="flex flex-wrap gap-1">
            {VARIABLES.map((nombre) => (
              <Button key={nombre} type="button" variant="outline" onClick={() => insertar(nombre)}>
                {t(variableLabel(nombre))}
              </Button>
            ))}
          </div>
          <p className="text-xs text-fg-2">{t("comms.tpl.insertHint")}</p>
        </div>
        <Toast text={fallo ? t(failure(fallo)) : null} error collapse />
        <div className="flex flex-wrap justify-end gap-2">
          <Button type="button" variant="ghost" onClick={onClose}>
            {t("comms.form.cancel")}
          </Button>
          {template ? (
            <Button type="button" variant="outline" onClick={() => setBorrar(true)}>
              {t("comms.tpl.delete")}
            </Button>
          ) : null}
          <Button type="submit" disabled={save.isPending}>
            {t("comms.tpl.save")}
          </Button>
        </div>
      </form>
      <Dialog
        open={borrar}
        title={t("comms.tpl.confirmDelete", { name: template?.name ?? "" })}
        description={t("comms.tpl.confirmDeleteHint")}
        onClose={() => setBorrar(false)}
        footer={
          <>
            <Button variant="ghost" onClick={() => setBorrar(false)}>
              {t("comms.confirm.back")}
            </Button>
            <Button
              onClick={() => {
                setBorrar(false);
                if (template) remove.mutate(template.template_id, { onSuccess: () => onDone(t("comms.tpl.deleted")) });
              }}
            >
              {t("comms.tpl.delete")}
            </Button>
          </>
        }
      />
    </Box>
  );
}
