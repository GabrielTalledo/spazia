// «Redactar con el asistente» en un aviso nuevo (FE-114, RF-17, INV-09): el servidor guarda un borrador, nunca lo envía.
// Al cerrar tras redactar se cierra también el formulario para no crear un aviso duplicado. Sin equivalente en el MVP.
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Sparkles } from "lucide-react";
import { useRef, useState } from "react";
import { sendJson } from "../../api/http";
import type { components } from "../../api/schema";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { registerMessages, t } from "../../i18n";
import { Dialog } from "../identity/Dialog";
import { DraftFields, emptyRequest, requestOf, type DraftRequest } from "./AssistantDraftFields";
import { assistantDraftMessages } from "./AssistantDraftMessages";
import { draftFailure, draftProblems } from "./draftProblems";

registerMessages(assistantDraftMessages);

type Schemas = components["schemas"];
type Kind = Schemas["AssistantDraftRequest"]["kind"];

function Preview({ draft }: { draft: Schemas["NoticeDraft"] }) {
  return (
    <div role="status" className="motion-fade grid gap-2">
      <Badge tone="outline" dot={false} className="justify-self-start">
        {t(draft.assisted ? "assistant.draft.generated" : "assistant.draft.template")}
      </Badge>
      <div className="grid gap-1 rounded-inner border border-border bg-sunken p-2">
        <p className="text-sm font-semibold text-fg">{draft.title}</p>
        <p className="text-sm whitespace-pre-wrap text-fg">{draft.body}</p>
      </div>
      <p className="text-sm text-fg-2">{t("assistant.draft.done")}</p>
    </div>
  );
}

interface Props {
  spaceId: string;
  kind: Kind;
  onDone: (text: string) => void;
}

function DraftDialog({ spaceId, kind, onDone, onClose }: Props & { onClose: () => void }) {
  const client = useQueryClient();
  const [request, setRequest] = useState<DraftRequest>(emptyRequest);
  const [checked, setChecked] = useState(false);
  const write = useMutation({
    mutationFn: (body: Schemas["AssistantDraftRequest"]) =>
      sendJson<Schemas["NoticeDraft"]>("POST", `/api/v1/spaces/${encodeURIComponent(spaceId)}/assistant/drafts`, body),
    onSuccess: () => client.invalidateQueries({ queryKey: ["comms", "notices", spaceId] }),
  });
  const body = requestOf(kind, request);
  const close = () => {
    onClose();
    if (write.data) onDone(t("assistant.draft.done"));
  };
  const submit = () => {
    if (write.data) return close();
    setChecked(true);
    if (body && !write.isPending) write.mutate(body);
  };
  return (
    <Dialog
      open
      size="md"
      title={t("assistant.draft.title")}
      description={t("assistant.draft.hint")}
      onClose={close}
      onSubmit={submit}
      footer={
        write.data ? (
          <Button type="submit">{t("assistant.draft.finish")}</Button>
        ) : (
          <>
            <Button type="button" variant="ghost" onClick={close}>
              {t("assistant.draft.cancel")}
            </Button>
            <Button type="submit" disabled={write.isPending}>
              {t(write.isPending ? "assistant.draft.working" : "assistant.draft.generate")}
            </Button>
          </>
        )
      }
    >
      {write.data ? (
        <Preview draft={write.data} />
      ) : (
        <DraftFields
          value={request}
          checked={checked}
          problems={draftProblems(write.error)}
          onChange={(next) => {
            setRequest(next);
            // Al corregir, el motivo del intento anterior deja de valer.
            if (write.error) write.reset();
          }}
        />
      )}
      {write.error ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t(draftFailure(write.error))}
        </p>
      ) : null}
    </Dialog>
  );
}

export function AssistantDraft(props: Props) {
  const [open, setOpen] = useState(false);
  const opener = useRef<HTMLButtonElement>(null);
  const dismiss = () => {
    setOpen(false);
    // El diálogo sale del documento al cerrarse: el foco vuelve a quien lo abrió cuando ya no hay modal.
    requestAnimationFrame(() => opener.current?.focus());
  };
  return (
    <>
      <Button
        ref={opener}
        type="button"
        variant="outline"
        className="justify-self-start self-start"
        onClick={() => setOpen(true)}
      >
        <Sparkles size={14} aria-hidden="true" />
        {t("assistant.draft.open")}
      </Button>
      {open ? <DraftDialog {...props} onClose={dismiss} /> : null}
    </>
  );
}
