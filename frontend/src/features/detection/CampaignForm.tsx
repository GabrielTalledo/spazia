// Formulario de nueva campaña de validación (FE-69, SPEC-024 R11).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Plus, X } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Toast } from "../notifications/parts";
import { createCampaign, DetectionError, type Campaign } from "./api";
import { campaignForm, conflictKey } from "./model";
import { tx } from "./text";
import { INPUT } from "./validationShared";

export function CampaignForm({
  spaceId,
  nodeId,
  onCreated,
}: {
  spaceId: string;
  nodeId: string;
  onCreated: (c: Campaign) => void;
}) {
  const cliente = useQueryClient();
  const [nombre, setNombre] = useState("");
  const [cada, setCada] = useState("15");
  const [sesiones, setSesiones] = useState([{ start: "", min: "10" }]);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const crear = useMutation({
    mutationFn: (body: NonNullable<ReturnType<typeof campaignForm>>) => createCampaign(spaceId, body),
    onSuccess: (c) => {
      void cliente.invalidateQueries({ queryKey: ["detection", "campaigns", spaceId] });
      setAviso({ text: tx("detection.val.created") });
      onCreated(c);
    },
    onError: (e) =>
      setAviso({
        text: tx(
          e instanceof DetectionError && e.status === 409
            ? conflictKey(e, "detection.val.open")
            : "detection.err.generic",
        ),
        error: true,
      }),
  });
  return (
    <form
      className="flex flex-col gap-3"
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        const body = campaignForm({ nodeId, name: nombre, every: cada, sessions: sesiones }, Date.now());
        if (!body) setAviso({ text: tx("detection.val.formErr"), error: true });
        else crear.mutate(body);
      }}
    >
      <div className="grid gap-(--gap) sm:grid-cols-2">
        <Field id="vc-name" label={tx("detection.val.name")}>
          <input
            id="vc-name"
            maxLength={80}
            value={nombre}
            onChange={(e) => setNombre(e.target.value)}
            className={INPUT}
          />
        </Field>
        <Field id="vc-every" label={tx("detection.val.every")} hint={tx("detection.params.range", { min: 5, max: 60 })}>
          <input
            id="vc-every"
            inputMode="numeric"
            value={cada}
            onChange={(e) => setCada(e.target.value)}
            className={INPUT}
          />
        </Field>
      </div>
      <fieldset className="flex flex-col gap-2">
        <legend className="mb-1 text-sm font-medium text-fg">{tx("detection.val.sessions")}</legend>
        {sesiones.map((s, i) => (
          <div key={i} className="flex flex-wrap items-end gap-2">
            <Field id={`vc-s${i}`} label={tx("detection.val.start")}>
              <input
                id={`vc-s${i}`}
                type="datetime-local"
                value={s.start}
                onChange={(e) => setSesiones(sesiones.map((x, k) => (k === i ? { ...x, start: e.target.value } : x)))}
                className={INPUT}
              />
            </Field>
            <Field id={`vc-d${i}`} label={tx("detection.val.duration")}>
              <input
                id={`vc-d${i}`}
                inputMode="numeric"
                value={s.min}
                onChange={(e) => setSesiones(sesiones.map((x, k) => (k === i ? { ...x, min: e.target.value } : x)))}
                className={`${INPUT} w-24`}
              />
            </Field>
            {sesiones.length > 1 ? (
              <Button
                variant="ghost"
                size="icon"
                aria-label={tx("detection.val.removeSession", { n: i + 1 })}
                onClick={() => setSesiones(sesiones.filter((_, k) => k !== i))}
              >
                <X size={14} aria-hidden="true" />
              </Button>
            ) : null}
          </div>
        ))}
        <div>
          <Button
            variant="outline"
            disabled={sesiones.length >= 30}
            onClick={() => setSesiones([...sesiones, { start: "", min: "10" }])}
          >
            <Plus size={14} aria-hidden="true" />
            {tx("detection.val.addSession")}
          </Button>
        </div>
      </fieldset>
      <div className="flex items-center gap-3">
        <Button type="submit" disabled={crear.isPending}>
          {tx("detection.val.create")}
        </Button>
        {aviso ? <Toast text={aviso.text} error={aviso.error} /> : null}
      </div>
    </form>
  );
}
