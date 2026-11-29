// Redacción de un aviso: plantilla opcional, contenido, vigencia, audiencia con alcance previsto y publicación (FE-28, FE-29, FE-33).
import { useId, useState } from "react";
import { ProblemError } from "../../api/http";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { t, type Key } from "../../i18n";
import { useNow } from "../../routes/panel/hooks/useNow";
import { Dialog } from "../identity/Dialog";
import { Toast } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import type { Notice, NoticeKind } from "./api";
import { AssistantDraft } from "./AssistantDraft";
import { AudienceFields } from "./AudienceFields";
import { TemplateFields, TextFields } from "./ContentFields";
import { useRendered, useSaveNotice, useTemplates } from "./hooks";
import { draftFrom, KIND_LABEL, KINDS, toNotice, validateNotice, type Draft, type Errors } from "./model";
import { Box, ONE_LINE } from "./parts";

type Action = "draft" | "publish" | "save" | "archive";
const DONE: Record<Action, Key> = {
  draft: "comms.done.draft",
  publish: "comms.done.published",
  save: "comms.done.saved",
  archive: "comms.done.archived",
};

/** Errores por campo que devuelve el servidor al renderizar la plantilla. */
const serverErrors = (e: unknown): Errors =>
  e instanceof ProblemError
    ? Object.fromEntries((e.problem.errors ?? []).map((c) => [c.field, "comms.err.variableInvalid" as const]))
    : {};
const failure = (e: unknown): Key => {
  if (e instanceof ProblemError && e.problem.code === "notice_already_sent") return "comms.err.alreadySent";
  return e instanceof ProblemError && e.status === 403 ? "comms.err.denied" : "comms.err.save";
};

export function NoticeForm({
  spaceId,
  notice,
  onClose,
  onDone,
}: {
  spaceId: string;
  notice: Notice | null;
  onClose: () => void;
  onDone: (text: string) => void;
}) {
  const ids = useId();
  const [d, setD] = useState<Draft>(() => draftFrom(notice));
  const [errors, setErrors] = useState<Errors>({});
  const [confirm, setConfirm] = useState<"publish" | "archive" | null>(null);
  const ahora = useNow();
  const plantillas = useTemplates(spaceId).data?.items ?? [];
  const guardar = useSaveNotice(spaceId);
  const locked = notice !== null && notice.status !== "draft";
  const waiting = notice?.status === "pending_approval";
  const plantilla = locked ? undefined : plantillas.find((p) => p.template_id === d.templateId);
  const pedidas = plantilla?.variables ?? [];
  const completas = Boolean(plantilla) && pedidas.every((v) => d.variables[v]?.trim());
  const vista = useRendered(spaceId, d.templateId, d.variables, completas);
  const set = (cambio: Partial<Draft>) => setD((x) => ({ ...x, ...cambio }));

  const revisar = () => {
    const e = validateNotice(d, pedidas, ahora, locked);
    setErrors(e);
    return Object.keys(e).length === 0;
  };
  const enviar = (accion: Action) => {
    setConfirm(null);
    const status = accion === "publish" ? "published" : accion === "archive" ? "archived" : (notice?.status ?? "draft");
    // Con plantilla, el texto vigente es el que renderiza el servidor; archivar no arrastra cambios sin guardar.
    const base = accion === "archive" ? draftFrom(notice) : { ...d, ...(plantilla ? vista.data : undefined) };
    guardar.mutate(
      { noticeId: notice?.notice_id, body: toNotice(base, status, notice) },
      {
        // Con más de 200 destinatarios el servidor lo deja en espera de aprobación (FE-34).
        onSuccess: (r) => onDone(t(r.status === "pending_approval" ? "news.notice.waiting" : DONE[accion])),
        onError: (e) => setErrors(serverErrors(e)),
      },
    );
  };
  const ocupado = guardar.isPending || (Boolean(plantilla) && completas && vista.isPending && !vista.isError);

  return (
    <Box title={t(notice ? "comms.form.edit" : "comms.form.new")}>
      {notice === null ? <AssistantDraft spaceId={spaceId} kind={d.kind} onDone={onDone} /> : null}
      <form
        noValidate
        className="grid gap-3"
        onSubmit={(e) => {
          e.preventDefault();
          if (!waiting && revisar()) enviar(locked ? "save" : "draft");
        }}
      >
        <div className="grid gap-3 sm:grid-cols-2">
          <Field id={`${ids}-kind`} label={t("comms.form.kind")}>
            <NativeSelect
              id={`${ids}-kind`}
              value={d.kind}
              onChange={(e) => set({ kind: e.target.value as NoticeKind })}
            >
              {KINDS.map((k) => (
                <option key={k} value={k}>
                  {t(KIND_LABEL[k])}
                </option>
              ))}
            </NativeSelect>
          </Field>
          {!locked && plantillas.length > 0 ? (
            <Field id={`${ids}-tpl`} label={t("comms.form.template")}>
              <NativeSelect
                id={`${ids}-tpl`}
                value={d.templateId}
                onChange={(e) => {
                  const p = plantillas.find((x) => x.template_id === e.target.value);
                  set({ templateId: e.target.value, variables: {}, ...(p ? { kind: p.kind } : {}) });
                  setErrors({});
                }}
              >
                <option value="">{t("comms.form.noTemplate")}</option>
                {plantillas.map((p) => (
                  <option key={p.template_id} value={p.template_id}>
                    {p.name}
                  </option>
                ))}
              </NativeSelect>
            </Field>
          ) : null}
        </div>
        {plantilla ? (
          <TemplateFields
            names={pedidas}
            values={d.variables}
            errors={{ ...serverErrors(vista.error), ...errors }}
            preview={completas ? vista.data : undefined}
            onChange={(variables) => set({ variables })}
          />
        ) : (
          <TextFields title={d.title} body={d.body} errors={errors} onChange={set} />
        )}
        <Field
          id={`${ids}-exp`}
          label={t("comms.form.expires")}
          hint={t("comms.form.expiresHint")}
          error={errors.expires && t(errors.expires)}
        >
          <input
            id={`${ids}-exp`}
            type="datetime-local"
            className={ONE_LINE}
            value={d.expires}
            aria-invalid={Boolean(errors.expires)}
            aria-describedby={`${ids}-exp-hint ${ids}-exp-err`}
            onChange={(e) => set({ expires: e.target.value })}
          />
        </Field>
        <AudienceFields spaceId={spaceId} draft={d} errors={errors} locked={locked} onChange={set} />
        {waiting ? (
          <p className="rounded-control bg-accent-soft px-2 py-1.5 text-sm text-fg">{t("news.notice.pending")}</p>
        ) : null}
        <Toast text={guardar.error ? t(failure(guardar.error)) : null} error collapse />
        <div className="flex flex-wrap justify-end gap-2">
          <Button type="button" variant="ghost" onClick={onClose}>
            {t("comms.form.cancel")}
          </Button>
          {notice && notice.status !== "archived" ? (
            <Button type="button" variant="outline" disabled={guardar.isPending} onClick={() => setConfirm("archive")}>
              {t("comms.form.archive")}
            </Button>
          ) : null}
          {waiting ? null : (
            <Button type="submit" variant={locked ? "default" : "outline"} disabled={ocupado}>
              {t(locked ? "comms.form.save" : "comms.form.saveDraft")}
            </Button>
          )}
          {locked ? null : (
            <Button type="button" disabled={ocupado} onClick={() => revisar() && setConfirm("publish")}>
              {t("comms.form.publish")}
            </Button>
          )}
        </div>
      </form>
      <Dialog
        open={confirm !== null}
        title={t(confirm === "archive" ? "comms.confirm.archive" : "comms.confirm.publish")}
        description={t(confirm === "archive" ? "comms.confirm.archiveHint" : "comms.confirm.publishHint")}
        onClose={() => setConfirm(null)}
        footer={
          <>
            <Button variant="ghost" onClick={() => setConfirm(null)}>
              {t("comms.confirm.back")}
            </Button>
            <Button onClick={() => enviar(confirm ?? "publish")}>
              {t(confirm === "archive" ? "comms.form.archive" : "comms.form.publish")}
            </Button>
          </>
        }
      />
    </Box>
  );
}
