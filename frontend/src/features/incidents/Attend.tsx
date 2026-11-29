// Cambio de estado de una incidencia con respuesta para quien reportó, según las transiciones permitidas (FE-20).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { Button } from "../../components/ui/Button";
import { Textarea } from "../../components/ui/Textarea";
import { t } from "../../i18n";
import { problemMessage } from "../board/model";
import { Field } from "../bookings/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { updateIncident, type Incident, type IncidentPatch, type IncidentStatus } from "./api";
import type { Feedback } from "./IncidentDetail";
import { nextStatuses, STATUS } from "./model";

export function Attend({
  spaceId,
  incident,
  onResult,
}: {
  spaceId: string;
  incident: Incident;
  onResult: (r: Feedback) => void;
}) {
  const qc = useQueryClient();
  const [status, setStatus] = useState<IncidentStatus | "">("");
  const [note, setNote] = useState("");
  const patch = useMutation({
    mutationFn: (body: IncidentPatch) => updateIncident(spaceId, incident.incident_id, body),
    onMutate: () => onResult(null),
    onSuccess: () => onResult({ kind: "ok", message: { key: "incident.detail.saved" } }),
    onError: (e) => onResult({ kind: "error", message: problemMessage(e) }),
    onSettled: () => void qc.invalidateQueries({ queryKey: ["incidents"] }),
  });
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (status) patch.mutate({ status, resolution_note: note.trim() || null });
  };
  return (
    <form onSubmit={submit} className="flex flex-col gap-2 border-t border-border pt-2">
      <h3 className="text-sm font-semibold text-fg">{t("incident.detail.attend")}</h3>
      <Field id="id-status" label={t("incident.detail.newStatus")}>
        <NativeSelect id="id-status" value={status} onChange={(e) => setStatus(e.target.value as IncidentStatus)}>
          <option value="" disabled>
            {t("incident.detail.choose")}
          </option>
          {nextStatuses(incident.status).map((s) => (
            <option key={s} value={s}>
              {t(STATUS[s].key)}
            </option>
          ))}
        </NativeSelect>
      </Field>
      <Field id="id-note" label={t("incident.detail.note")}>
        <Textarea id="id-note" maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} />
      </Field>
      <Button type="submit" className="self-start" disabled={!status || patch.isPending}>
        {t("incident.detail.apply")}
      </Button>
    </form>
  );
}
