// Vista instantánea censurada (FE-103, SPEC-024 R3–R9): motivo de la lista cerrada, cuota restante y una imagen que vive
// 60 s en memoria, sin descarga, arrastre ni menú contextual. Base: tarjeta de estado del nodo (NodeStatusCard) del MVP.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Camera, EyeOff, Loader2, ShieldCheck, X } from "lucide-react";
import { useId, useState } from "react";
import { Button } from "../../components/ui/Button";
import { Field } from "../../components/ui/Field";
import { Module, Toast } from "../notifications/parts";
import { captureSnapshot, getSnapshotQuota, type SnapshotQuota } from "./api";
import { quotaExhausted, quotaLeft, snapshotError, VIEW_REASONS, VIEW_SECONDS } from "./model";
import { tx } from "./text";
import { useEphemeralImage } from "./useEphemeralImage";

const hora = (d: Date | string) => new Date(d).toLocaleTimeString("es-PE", { hour: "2-digit", minute: "2-digit" });

function Quota({ quota }: { quota: SnapshotQuota | undefined }) {
  if (!quota) return null;
  const r = quotaLeft(quota);
  const celdas = [
    ["detection.quota.hour", r.hour, quota.hour_limit],
    ["detection.quota.day", r.day, quota.day_limit],
  ] as const;
  return (
    <div className="flex flex-col gap-1.5" aria-live="polite">
      <h3 className="text-sm font-medium text-fg">{tx("detection.quota.title")}</h3>
      <dl className="grid grid-cols-2 gap-(--gap)">
        {celdas.map(([clave, quedan, limite]) => (
          <div key={clave} className="rounded-control border border-border bg-sunken px-2 py-1.5">
            <dt className="text-xs text-fg-2">{tx(clave)}</dt>
            <dd key={quedan} className="datum-flash num text-base font-semibold text-fg">
              {tx("detection.quota.left", { left: quedan, limit: limite })}
            </dd>
          </div>
        ))}
      </dl>
      <p className="text-xs text-fg-2">
        {quotaExhausted(quota) ? tx("detection.quota.none") + " " : ""}
        {tx("detection.quota.resets", { time: hora(quota.resets_at) })}
      </p>
    </div>
  );
}

export function SnapshotViewer({ spaceId, nodeId, nodeName }: { spaceId: string; nodeId: string; nodeName: string }) {
  const cliente = useQueryClient();
  const motivoId = useId();
  const [motivo, setMotivo] = useState<(typeof VIEW_REASONS)[number]["value"]>("verify_occupancy");
  const [aviso, setAviso] = useState<{ text: string; error?: boolean } | null>(null);
  const { image, left, show, discard } = useEphemeralImage(VIEW_SECONDS);
  const cuota = useQuery({
    queryKey: ["detection", "quota", spaceId],
    queryFn: ({ signal }) => getSnapshotQuota(spaceId, { signal }),
    staleTime: 10_000,
  });

  const pedir = useMutation({
    mutationFn: () => captureSnapshot(spaceId, nodeId, { purpose: "view", reason: motivo, max_width_px: 320 }),
    onMutate: () => setAviso(null),
    onSuccess: (blob) => show(blob),
    onError: (e) => {
      const { key, min } = snapshotError(e);
      setAviso({ text: tx(key, min ? { min } : undefined), error: true });
    },
    onSettled: () => void cliente.invalidateQueries({ queryKey: ["detection", "quota", spaceId] }),
  });

  const cerrar = () => {
    discard();
    setAviso({ text: tx("detection.view.closed") });
  };
  const agotada = cuota.data ? quotaExhausted(cuota.data) : false;

  return (
    <Module title={tx("detection.view.title")} hint={tx("detection.view.hint")} icon={Camera}>
      <div className="grid gap-(--gap) lg:grid-cols-[minmax(0,1.6fr)_minmax(0,1fr)]">
        <div
          className="relative grid aspect-[4/3] w-full place-items-center overflow-hidden rounded-card border border-border bg-sunken select-none"
          onContextMenu={(e) => e.preventDefault()}
          data-testid="snapshot-frame"
        >
          {image ? (
            <>
              <img
                src={image.url}
                alt={tx("detection.view.alt", { node: nodeName, time: hora(image.takenAt) })}
                draggable={false}
                className="motion-fade pointer-events-none size-full object-contain"
              />
              <span className="absolute top-2 left-2 inline-flex items-center gap-1 rounded-full bg-surface/90 px-2 py-0.5 text-xs text-fg-2 shadow-card">
                <ShieldCheck size={12} aria-hidden="true" />
                {tx("detection.view.privacy")}
              </span>
              <div className="absolute inset-x-0 bottom-0 h-1 bg-border" aria-hidden="true">
                <div
                  className="h-full origin-left bg-accent transition-transform duration-1000 ease-linear motion-reduce:transition-none"
                  style={{ transform: `scaleX(${left / VIEW_SECONDS})` }}
                />
              </div>
            </>
          ) : pedir.isPending ? (
            <p role="status" className="flex items-center gap-2 text-sm text-fg-2">
              <Loader2 size={14} aria-hidden="true" className="animate-spin motion-reduce:animate-none" />
              {tx("detection.view.waiting")}
            </p>
          ) : (
            <p className="flex max-w-xs flex-col items-center gap-2 px-4 text-center text-sm text-fg-2">
              <EyeOff size={16} aria-hidden="true" className="text-fg-3" />
              {tx("detection.view.idle")}
            </p>
          )}
        </div>
        <div className="flex flex-col gap-3">
          <Field id={motivoId} label={tx("detection.view.reason")} hint={tx("detection.view.reasonHint")}>
            <select
              id={motivoId}
              aria-describedby={`${motivoId}-hint`}
              value={motivo}
              onChange={(e) => setMotivo(e.target.value as typeof motivo)}
              className="h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
            >
              {VIEW_REASONS.map((r) => (
                <option key={r.value} value={r.value}>
                  {tx(r.key)}
                </option>
              ))}
            </select>
          </Field>
          <Quota quota={cuota.data} />
          {image ? (
            <div className="flex flex-wrap items-center gap-2">
              <p className="num text-sm font-medium text-fg" aria-live="off" role="timer">
                {tx("detection.view.closesIn", { s: left })}
              </p>
              <Button variant="outline" onClick={cerrar}>
                <X size={14} aria-hidden="true" />
                {tx("detection.view.close")}
              </Button>
            </div>
          ) : (
            <Button onClick={() => pedir.mutate()} disabled={pedir.isPending || agotada} aria-busy={pedir.isPending}>
              <Camera size={14} aria-hidden="true" />
              {tx("detection.view.request")}
            </Button>
          )}
          {aviso ? <Toast text={aviso.text} error={aviso.error} /> : null}
        </div>
      </div>
    </Module>
  );
}
