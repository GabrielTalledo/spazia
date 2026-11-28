// Conteo manual de la ventana de una sesión de validación (FE-69, SPEC-024 R12).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { DetectionError, setManualCount, type Campaign, type Session } from "./api";
import { conflictKey, parseManual } from "./model";
import { tx } from "./text";
import { INPUT, fecha } from "./validationShared";

export function ManualCountForm({
  spaceId,
  campaign,
  session,
  onDone,
}: {
  spaceId: string;
  campaign: Campaign;
  session: Session;
  onDone: (m: string, error?: boolean) => void;
}) {
  const cliente = useQueryClient();
  const zonas = Object.keys(session.auto_mean ?? {});
  const [valores, setValores] = useState<Record<string, string>>(
    Object.fromEntries(zonas.map((z) => [z, String(session.manual_counts?.[z] ?? "")])),
  );
  const [nota, setNota] = useState("");
  const [error, setError] = useState(false);
  const guardar = useMutation({
    mutationFn: (counts: Record<string, number>) =>
      setManualCount(spaceId, campaign.campaign_id, session.session_id, {
        counts,
        observer_note: nota.trim() || undefined,
      }),
    onSuccess: () => {
      void cliente.invalidateQueries({ queryKey: ["detection", "campaigns", spaceId] });
      onDone(tx("detection.val.recorded"));
    },
    onError: (e) =>
      onDone(
        tx(
          e instanceof DetectionError && e.status === 409
            ? conflictKey(e, "detection.val.noZones")
            : "detection.err.generic",
        ),
        true,
      ),
  });
  if (zonas.length === 0) return <p className="text-xs text-fg-2">{tx("detection.val.noZones")}</p>;
  return (
    <form
      className="flex flex-col gap-2 rounded-control border border-border bg-sunken p-2"
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        const counts = parseManual(valores);
        setError(!counts);
        if (counts) guardar.mutate(counts);
      }}
    >
      <h4 className="text-sm font-medium text-fg">
        {tx("detection.val.recordTitle", { date: fecha(session.starts_at) })}
      </h4>
      <p className="text-xs text-fg-2">{tx("detection.val.recordHint")}</p>
      <div className="grid gap-2 sm:grid-cols-2">
        {zonas.map((z) => (
          <Field key={z} id={`mc-${session.session_id}-${z}`} label={tx("detection.val.zone", { zone: z })}>
            <input
              id={`mc-${session.session_id}-${z}`}
              inputMode="numeric"
              value={valores[z] ?? ""}
              onChange={(e) => setValores({ ...valores, [z]: e.target.value })}
              className={INPUT}
            />
          </Field>
        ))}
      </div>
      <Field id={`mn-${session.session_id}`} label={tx("detection.val.note")}>
        <input
          id={`mn-${session.session_id}`}
          maxLength={300}
          value={nota}
          onChange={(e) => setNota(e.target.value)}
          className={INPUT}
        />
      </Field>
      {error ? (
        <p role="alert" className="text-xs text-critical-fg">
          {tx("detection.val.countErr")}
        </p>
      ) : null}
      <div>
        <Button type="submit" disabled={guardar.isPending}>
          {tx("detection.val.saveCount")}
        </Button>
      </div>
    </form>
  );
}
