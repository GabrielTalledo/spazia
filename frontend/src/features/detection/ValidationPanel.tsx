// Campañas de validación (FE-69, SPEC-024 R11–R12, R14): sesiones programadas, conteo manual de la misma ventana y error
// medio con la cobertura real (sin extrapolar). Solo administración crea, cancela y registra. Base: RolloutPanel de modelos.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ClipboardCheck, Plus, X } from "lucide-react";
import { useState } from "react";
import { Badge, type BadgeTone } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Field } from "../../components/ui/Field";
import { Skeleton } from "../../components/ui/Skeleton";
import { Module, Toast } from "../notifications/parts";
import {
  cancelCampaign,
  createCampaign,
  DetectionError,
  listCampaigns,
  setManualCount,
  type Campaign,
  type Session,
} from "./api";
import { campaignForm, conflictKey, parseManual, num } from "./model";
import { tx } from "./text";
import type { DKey } from "./text";

const INPUT =
  "h-(--control-h) w-full rounded-control border border-border-strong bg-surface px-2 text-base text-fg num";
const fecha = (iso: string) =>
  new Date(iso).toLocaleString("es-PE", { day: "2-digit", month: "short", hour: "2-digit", minute: "2-digit" });
const TONO: Record<Campaign["state"], BadgeTone> = {
  planned: "outline",
  running: "accent",
  completed: "ok",
  cancelled: "nodata",
};

function Manual({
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

function Detail({ spaceId, campaign, canWrite }: { spaceId: string; campaign: Campaign; canWrite: boolean }) {
  const cliente = useQueryClient();
  const [abierta, setAbierta] = useState<string | null>(null);
  const [confirmar, setConfirmar] = useState(false);
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const cancelar = useMutation({
    mutationFn: () => cancelCampaign(spaceId, campaign.campaign_id),
    onSuccess: () => {
      setConfirmar(false);
      setAviso({ text: tx("detection.val.cancelled") });
      void cliente.invalidateQueries({ queryKey: ["detection", "campaigns", spaceId] });
    },
    onError: () => setAviso({ text: tx("detection.err.generic"), error: true }),
  });
  const abiertaCampana = campaign.state === "planned" || campaign.state === "running";
  return (
    <div className="flex flex-col gap-3">
      <dl className="grid grid-cols-3 gap-(--gap)">
        {[
          [
            "detection.val.coverage",
            tx("detection.val.coverage", { a: campaign.sessions_with_manual, b: campaign.sessions_planned }),
          ],
          [
            "detection.val.mae",
            campaign.mae === null ? null : tx("detection.val.people", { v: num(campaign.mae, 2) ?? "" }),
          ],
          [
            "detection.val.mape",
            campaign.mape === null ? null : tx("detection.val.percent", { v: num(campaign.mape * 100) ?? "" }),
          ],
        ].map(([clave, valor], i) => (
          <div key={clave} className="rounded-control border border-border bg-sunken px-2 py-1.5">
            <dt className="text-xs text-fg-2">{i === 0 ? tx("detection.val.sessions") : tx(clave as DKey)}</dt>
            <dd className="num text-base font-semibold text-fg">{valor ?? tx("detection.noData")}</dd>
          </div>
        ))}
      </dl>
      <p className="text-xs text-fg-2">{tx("detection.val.coverageNote")}</p>
      <div className="overflow-x-auto" role="region" tabIndex={0} aria-label={tx("detection.val.title")}>
        <table className="w-full text-left text-sm">
          <thead className="text-xs text-fg-2">
            <tr>
              <th className="py-1 pr-2 font-medium">{tx("detection.val.colStart")}</th>
              <th className="py-1 pr-2 font-medium">{tx("detection.val.colState")}</th>
              <th className="py-1 pr-2 font-medium">{tx("detection.val.colError")}</th>
              <th className="py-1 font-medium">
                <span className="sr-only">{tx("detection.val.record")}</span>
              </th>
            </tr>
          </thead>
          <tbody className="divide-y divide-border">
            {campaign.sessions.map((s) => (
              <tr key={s.session_id} className="h-9 align-top">
                <td className="num py-1.5 pr-2">{fecha(s.starts_at)}</td>
                <td className="py-1.5 pr-2">{tx(`detection.sess.${s.state}` as DKey)}</td>
                <td className="num py-1.5 pr-2">
                  {s.mae === null ? tx("detection.noData") : tx("detection.val.people", { v: num(s.mae, 2) ?? "" })}
                </td>
                <td className="py-1">
                  {canWrite && s.state === "captured" ? (
                    <Button
                      variant="outline"
                      aria-expanded={abierta === s.session_id}
                      onClick={() => setAbierta(abierta === s.session_id ? null : s.session_id)}
                    >
                      {tx("detection.val.record")}
                    </Button>
                  ) : null}
                  {abierta === s.session_id ? (
                    <div className="mt-2">
                      <Manual
                        spaceId={spaceId}
                        campaign={campaign}
                        session={s}
                        onDone={(text, error) => {
                          setAbierta(null);
                          setAviso({ text, error });
                        }}
                      />
                    </div>
                  ) : null}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {canWrite && abiertaCampana ? (
        confirmar ? (
          <div
            role="alertdialog"
            aria-label={tx("detection.val.cancel")}
            className="flex flex-col gap-2 rounded-control border border-warn-fg/40 bg-warn-bg p-2"
          >
            <p className="text-sm text-fg">{tx("detection.val.cancelHint")}</p>
            <div className="flex gap-2">
              <Button onClick={() => cancelar.mutate()} disabled={cancelar.isPending}>
                {tx("detection.val.cancel")}
              </Button>
              <Button variant="ghost" onClick={() => setConfirmar(false)}>
                {tx("detection.val.keep")}
              </Button>
            </div>
          </div>
        ) : (
          <div>
            <Button variant="outline" onClick={() => setConfirmar(true)}>
              <X size={14} aria-hidden="true" />
              {tx("detection.val.cancel")}
            </Button>
          </div>
        )
      ) : null}
      {aviso ? <Toast text={aviso.text} error={aviso.error} /> : null}
    </div>
  );
}

function NewCampaign({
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

export function ValidationPanel({ spaceId, nodeId, admin }: { spaceId: string; nodeId: string; admin: boolean }) {
  const lista = useQuery({
    queryKey: ["detection", "campaigns", spaceId],
    queryFn: ({ signal }) => listCampaigns(spaceId, { signal }),
    refetchInterval: 30_000,
  });
  const [elegida, setElegida] = useState<string | null>(null);
  const [creando, setCreando] = useState(false);
  const items = (lista.data?.items ?? []).filter((c) => c.node_id === nodeId);
  const actual = items.find((c) => c.campaign_id === elegida) ?? items[0];

  return (
    <Module
      title={tx("detection.val.title")}
      hint={tx("detection.val.hint")}
      icon={ClipboardCheck}
      action={
        admin ? (
          <Button variant={creando ? "ghost" : "default"} aria-expanded={creando} onClick={() => setCreando(!creando)}>
            <Plus size={14} aria-hidden="true" />
            {tx("detection.val.new")}
          </Button>
        ) : null
      }
    >
      {creando ? (
        <NewCampaign
          spaceId={spaceId}
          nodeId={nodeId}
          onCreated={(c) => {
            setCreando(false);
            setElegida(c.campaign_id);
          }}
        />
      ) : null}
      {lista.isPending ? (
        <Skeleton className="h-32" />
      ) : lista.isError ? (
        <div role="alert" className="flex items-center gap-2 text-sm text-critical-fg">
          {tx("detection.loadError")}
          <Button variant="outline" onClick={() => void lista.refetch()}>
            {tx("detection.retry")}
          </Button>
        </div>
      ) : items.length === 0 ? (
        creando ? null : (
          <EmptyState icon={ClipboardCheck} title={tx("detection.val.empty")} hint={tx("detection.val.emptyHint")} />
        )
      ) : (
        <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1fr)_minmax(0,2fr)]">
          <ul className="flex flex-col gap-1.5" aria-label={tx("detection.val.title")}>
            {items.map((c) => (
              <li key={c.campaign_id}>
                <button
                  type="button"
                  aria-pressed={actual?.campaign_id === c.campaign_id}
                  aria-label={tx("detection.val.select", { name: c.name })}
                  onClick={() => setElegida(c.campaign_id)}
                  className="flex w-full flex-col gap-1 rounded-control border border-border bg-surface p-2 text-left transition-colors duration-(--dur-fast) hover:bg-sunken aria-pressed:border-accent aria-pressed:bg-accent-soft motion-reduce:transition-none"
                >
                  <span className="flex items-center justify-between gap-2">
                    <span className="truncate text-sm font-medium text-fg">{c.name}</span>
                    <Badge tone={TONO[c.state]}>{tx(`detection.camp.${c.state}` as DKey)}</Badge>
                  </span>
                  <span className="num text-xs text-fg-2">
                    {tx("detection.val.coverage", { a: c.sessions_with_manual, b: c.sessions_planned })}
                  </span>
                </button>
              </li>
            ))}
          </ul>
          {actual ? <Detail key={actual.campaign_id} spaceId={spaceId} campaign={actual} canWrite={admin} /> : null}
        </div>
      )}
    </Module>
  );
}
